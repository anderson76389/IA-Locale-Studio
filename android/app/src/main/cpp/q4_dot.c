// Q4_K x Q8_K, using the block definitions of the pinned ggml version.
// Keep its floating-point accumulation order for each Android ABI.
#include "ggml-cpu/quants.h"
#include "ggml-cpu.h"
#include <string.h>

int studio_init_q4(void);

#if defined(__aarch64__)
#include <arm_neon.h>
#include <sys/auxv.h>
#include <asm/hwcap.h>
#elif defined(__x86_64__) && defined(__SSSE3__)
#include <tmmintrin.h>
#endif

#if defined(__aarch64__) || (defined(__x86_64__) && defined(__SSSE3__))
static inline void unpack(const uint8_t *p, int *sc, int *mn) {
    for (int i = 0; i < 4; ++i) {
        sc[i] = p[i] & 63;
        mn[i] = p[4+i] & 63;
        sc[4+i] = (p[8+i] & 15) | ((p[i] >> 6) << 4);
        mn[4+i] = (p[8+i] >> 4) | ((p[4+i] >> 6) << 4);
    }
}

#if defined(__aarch64__)
// Only this function needs ASIMDDP. The rest of the library remains Armv8-A.
__attribute__((target("dotprod"), noinline))
static float packed_dot(int blocks, const block_q4_K *x, const block_q8_K *y) {
    float sum = 0;
    for (int b = 0; b < blocks; ++b) {
        int sc[8], mn[8], offset = 0, total = 0;
        unpack(x[b].scales, sc, mn);
        for (int i = 0; i < 8; ++i)
            offset += mn[i] * (y[b].bsums[2*i] + y[b].bsums[2*i+1]);
        for (int i = 0; i < 4; ++i) {
            const uint8_t *w = x[b].qs + 32*i;
            const int8_t *a = y[b].qs + 64*i;
            int32x4_t low = vdupq_n_s32(0), high = vdupq_n_s32(0);
            for (int j = 0; j < 32; j += 16) {
                uint8x16_t q = vld1q_u8(w+j);
                int8x16_t lo = vreinterpretq_s8_u8(vandq_u8(q, vdupq_n_u8(15)));
                int8x16_t hi = vreinterpretq_s8_u8(vshrq_n_u8(q, 4));
                low = vdotq_s32(low, lo, vld1q_s8(a+j));
                high = vdotq_s32(high, hi, vld1q_s8(a+32+j));
            }
            total += sc[2*i]*vaddvq_s32(low) + sc[2*i+1]*vaddvq_s32(high);
        }
        sum -= (y[b].d * ggml_fp16_to_fp32(x[b].dmin)) * offset;
        sum += (y[b].d * ggml_fp16_to_fp32(x[b].d)) * total;
    }
    return sum;
}
#else
// The portable x86 kernel sums eight independent lanes. Group four
// products per lane in registers. 4 * 15 * 128 fits in a signed short.
static inline __m128i partial(__m128i a, __m128i b, const int8_t *v) {
    __m128i c = _mm_loadu_si128((const __m128i *)v);
    __m128i d = _mm_loadu_si128((const __m128i *)(v+16));
    return _mm_add_epi16(
        _mm_maddubs_epi16(_mm_unpacklo_epi8(a,b), _mm_unpacklo_epi8(c,d)),
        _mm_maddubs_epi16(_mm_unpackhi_epi8(a,b), _mm_unpackhi_epi8(c,d)));
}
static float packed_dot(int blocks, const block_q4_K *x, const block_q8_K *y) {
    float sum = 0, lanes[8];
    __m128 left = _mm_setzero_ps(), right = _mm_setzero_ps();
    const __m128i mask = _mm_set1_epi8(15);
    for (int b = 0; b < blocks; ++b) {
        int sc[8], mn[8], offset = 0;
        unpack(x[b].scales, sc, mn);
        for (int i = 0; i < 8; ++i)
            offset += mn[i] * (y[b].bsums[2*i] + y[b].bsums[2*i+1]);
        __m128i l = _mm_setzero_si128(), r = _mm_setzero_si128();
        for (int i = 0; i < 4; ++i) {
            const uint8_t *w = x[b].qs + 32*i;
            const int8_t *v = y[b].qs + 64*i;
            __m128i a = _mm_loadu_si128((const __m128i *)w);
            __m128i c = _mm_loadu_si128((const __m128i *)(w+16));
            __m128i lo = partial(_mm_and_si128(a,mask), _mm_and_si128(c,mask), v);
            __m128i hi = partial(_mm_and_si128(_mm_srli_epi16(a,4),mask),
                                 _mm_and_si128(_mm_srli_epi16(c,4),mask), v+32);
            __m128i scale = _mm_set1_epi32(sc[2*i] | (sc[2*i+1]<<16));
            l = _mm_add_epi32(l, _mm_madd_epi16(_mm_unpacklo_epi16(lo,hi),scale));
            r = _mm_add_epi32(r, _mm_madd_epi16(_mm_unpackhi_epi16(lo,hi),scale));
        }
        __m128 d = _mm_set1_ps(y[b].d * ggml_fp16_to_fp32(x[b].d));
        left = _mm_add_ps(left, _mm_mul_ps(d, _mm_cvtepi32_ps(l)));
        right = _mm_add_ps(right, _mm_mul_ps(d, _mm_cvtepi32_ps(r)));
        sum -= (y[b].d * ggml_fp16_to_fp32(x[b].dmin)) * offset;
    }
    _mm_storeu_ps(lanes, left);
    _mm_storeu_ps(lanes+4, right);
    for (int i = 0; i < 8; ++i) sum += lanes[i];
    return sum;
}
#endif

void studio_dot_q4(int, float *, size_t, const void *, size_t, const void *, size_t, int);

// Set once before any inference workers are created. Validate against
// ggml itself, including mixed signs, packed scales and different lengths.
static int enabled;
int studio_init_q4(void) {
#if defined(__aarch64__)
    if (!(getauxval(AT_HWCAP) & HWCAP_ASIMDDP)) return 0;
#endif
    if (ggml_get_type_traits_cpu(GGML_TYPE_Q4_K)->vec_dot != studio_dot_q4) return 0;
    block_q4_K x[8];
    block_q8_K y[8];
    for (int b = 0; b < 8; ++b) {
        x[b].d = ggml_fp32_to_fp16(0.001f*(b+1));
        x[b].dmin = ggml_fp32_to_fp16(0.003f*(b+1));
        y[b].d = 0.0007f*(b+1);
        for (int i = 0; i < 12; ++i) x[b].scales[i] = (uint8_t)(b*43+i*73);
        for (int i = 0; i < 128; ++i) x[b].qs[i] = (uint8_t)(b*37+i*93);
        memset(y[b].bsums, 0, sizeof y[b].bsums);
        for (int i = 0; i < 256; ++i) {
            y[b].qs[i] = (int8_t)((i*131+b*53)%256-128);
            y[b].bsums[i/16] += y[b].qs[i];
        }
        float expected = 0;
        ggml_vec_dot_q4_K_q8_K((b+1)*QK_K,&expected,0,x,0,y,0,1);
        if (packed_dot(b+1,x,y) != expected) return 0;
    }
    enabled = 1;
    return 1;
}
#else
int studio_init_q4(void) { return 0; }
#endif

void studio_dot_q4(int n, float *s, size_t bs, const void *x, size_t bx,
                   const void *y, size_t by, int rows) {
#if defined(__aarch64__) || (defined(__x86_64__) && defined(__SSSE3__))
    if (enabled && rows == 1 && n > 0 && n % QK_K == 0) {
        *s = packed_dot(n/QK_K,x,y);
        return;
    }
#endif
    ggml_vec_dot_q4_K_q8_K(n,s,bs,x,bx,y,by,rows);
}
