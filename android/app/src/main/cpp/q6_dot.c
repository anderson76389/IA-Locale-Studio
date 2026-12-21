// Q6_K layers are also present in mixed Q4_K_M models. Keep the original
// dot product available for unsupported CPUs and validate before dispatch.
#include "ggml-cpu/quants.h"
#include "ggml-cpu.h"
#include <string.h>

int studio_init_q6(void);
void studio_dot_q6(int, float *, size_t, const void *, size_t, const void *, size_t, int);
static int enabled;

#if defined(__aarch64__)
#include <arm_neon.h>
#include <sys/auxv.h>
#include <asm/hwcap.h>

__attribute__((target("dotprod"), noinline))
static float dot6(int blocks, const block_q6_K *x, const block_q8_K *y) {
    float sum = 0;
    for (int b = 0; b < blocks; ++b) {
        int32x4_t total = vdupq_n_s32(0);
        const uint8x16_t mask = vdupq_n_u8(15);
        for (int j = 0; j < 256; j += 128) {
            for (int k = 0; k < 32; k += 16) {
                const uint8_t *low = x[b].ql + j/2 + k;
                uint8x16_t a = vld1q_u8(low), c = vld1q_u8(low+32);
                uint8x16_t h = vld1q_u8(x[b].qh + j/4 + k);
                uint8x16_t q[4] = {vandq_u8(a,mask), vandq_u8(c,mask),
                                    vshrq_n_u8(a,4), vshrq_n_u8(c,4)};
                for (int t = 0; t < 4; ++t) {
                    int pos = j + k + t*32;
                    uint8x16_t bits = vorrq_u8(q[t], vandq_u8(vshlq_n_u8(h,4),vdupq_n_u8(48)));
                    int8x16_t weights = vreinterpretq_s8_u8(vsubq_u8(bits,vdupq_n_u8(32)));
                    int32x4_t dot = vdotq_s32(vdupq_n_s32(0),weights,vld1q_s8(y[b].qs+pos));
                    total = vmlaq_n_s32(total,dot,x[b].scales[pos/16]);
                    h = vshrq_n_u8(h,2);
                }
            }
        }
        sum += ggml_fp16_to_fp32(x[b].d) * y[b].d * vaddvq_s32(total);
    }
    return sum;
}
#elif defined(__x86_64__) && defined(__SSSE3__)
#include <tmmintrin.h>

// Interleave both halves before maddubs. Products sharing a lane have
// the same scale. The full range including -128 fits in 16 bits.
static inline __m128i pairs(__m128i bits, const int8_t *v) {
    const __m128i order = _mm_setr_epi8(0,8,1,9,2,10,3,11,4,12,5,13,6,14,7,15);
    __m128i a = _mm_shuffle_epi8(bits,order);
    __m128i b = _mm_shuffle_epi8(_mm_loadu_si128((const __m128i *)v),order);
    return _mm_sub_epi16(_mm_maddubs_epi16(a,b),_mm_maddubs_epi16(_mm_set1_epi8(32),b));
}

static float dot6(int blocks, const block_q6_K *x, const block_q8_K *y) {
    __m128 left = _mm_setzero_ps(), right = _mm_setzero_ps();
    const __m128i mask = _mm_set1_epi8(15);
    for (int b = 0; b < blocks; ++b) {
        __m128i l = _mm_setzero_si128(), r = _mm_setzero_si128();
        for (int j = 0; j < 256; j += 128) {
            __m128i h[2], q[4][2];
            for (int k = 0; k < 2; ++k) {
                const uint8_t *low = x[b].ql + j/2 + 16*k;
                __m128i a = _mm_loadu_si128((const __m128i *)low);
                __m128i c = _mm_loadu_si128((const __m128i *)(low+32));
                h[k] = _mm_loadu_si128((const __m128i *)(x[b].qh + j/4 + 16*k));
                q[0][k] = _mm_and_si128(a,mask);
                q[1][k] = _mm_and_si128(c,mask);
                q[2][k] = _mm_and_si128(_mm_srli_epi16(a,4),mask);
                q[3][k] = _mm_and_si128(_mm_srli_epi16(c,4),mask);
            }
            for (int t = 0; t < 4; ++t) {
                int pos = j + 32*t;
                __m128i p[2];
                for (int k = 0; k < 2; ++k) {
                    __m128i hi = _mm_and_si128(_mm_slli_epi16(h[k],4),_mm_set1_epi8(48));
                    p[k] = pairs(_mm_or_si128(q[t][k],hi),y[b].qs+pos+16*k);
                    h[k] = _mm_srli_epi16(h[k],2);
                }
                int16_t a = x[b].scales[pos/16], c = x[b].scales[pos/16+1];
                __m128i scale = _mm_setr_epi16(a,c,a,c,a,c,a,c);
                l = _mm_add_epi32(l,_mm_madd_epi16(_mm_unpacklo_epi16(p[0],p[1]),scale));
                r = _mm_add_epi32(r,_mm_madd_epi16(_mm_unpackhi_epi16(p[0],p[1]),scale));
            }
        }
        __m128 d = _mm_set1_ps(ggml_fp16_to_fp32(x[b].d)*y[b].d);
        left = _mm_add_ps(left,_mm_mul_ps(d,_mm_cvtepi32_ps(l)));
        right = _mm_add_ps(right,_mm_mul_ps(d,_mm_cvtepi32_ps(r)));
    }
    float lanes[8], sum = 0;
    _mm_storeu_ps(lanes,left);
    _mm_storeu_ps(lanes+4,right);
    for (int i = 0; i < 8; ++i) sum += lanes[i];
    return sum;
}
#endif

int studio_init_q6(void) {
#if defined(__aarch64__) || (defined(__x86_64__) && defined(__SSSE3__))
#if defined(__aarch64__)
    if (!(getauxval(AT_HWCAP) & HWCAP_ASIMDDP)) return 0;
#endif
    if (ggml_get_type_traits_cpu(GGML_TYPE_Q6_K)->vec_dot != studio_dot_q6) return 0;
    block_q6_K x[8];
    block_q8_K y[8];
    uint32_t seed = 631;
    for (int b = 0; b < 8; ++b) {
        x[b].d = ggml_fp32_to_fp16(0.001f*(b+1));
        y[b].d = 0.0007f*(b+1);
        for (int i = 0; i < 16; ++i) x[b].scales[i] = (int8_t)(i*17-128);
        memset(y[b].bsums,0,sizeof y[b].bsums);
        for (int i = 0; i < 256; ++i) {
            seed = 1664525u*seed + 1013904223u;
            if (i < 128) x[b].ql[i] = (uint8_t)(seed>>16);
            if (i < 64) x[b].qh[i] = (uint8_t)(seed>>8);
            y[b].qs[i] = (int8_t)((int)(seed>>24)-128);
            y[b].bsums[i/16] += y[b].qs[i];
        }
        float expected = 0;
        ggml_vec_dot_q6_K_q8_K((b+1)*QK_K,&expected,0,x,0,y,0,1);
        if (dot6(b+1,x,y) != expected) return 0;
    }
    enabled = 1;
#endif
    return enabled;
}

void studio_dot_q6(int n, float *s, size_t bs, const void *x, size_t bx,
                   const void *y, size_t by, int rows) {
#if defined(__aarch64__) || (defined(__x86_64__) && defined(__SSSE3__))
    if (enabled && rows == 1 && n > 0 && n % QK_K == 0) {
        *s = dot6(n/QK_K,x,y);
        return;
    }
#endif
    ggml_vec_dot_q6_K_q8_K(n,s,bs,x,bx,y,by,rows);
}
