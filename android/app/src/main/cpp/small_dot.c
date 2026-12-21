// Some mixed K models have rows not divisible by 256. The quantizer
// then falls back to Q5_0 and Q8_0 with blocks of 32. Keep the upstream
// accumulation order per ABI (including the scalar tail on ARM).
#include "ggml-cpu/quants.h"
#include "ggml-cpu.h"
#include <string.h>

int studio_init_small(void);
void studio_dot_q5(int, float *, size_t, const void *, size_t, const void *, size_t, int);
void studio_dot_q8(int, float *, size_t, const void *, size_t, const void *, size_t, int);
static int enabled5, enabled8;

#if defined(__aarch64__)
#include <arm_neon.h>
#include <sys/auxv.h>
#include <asm/hwcap.h>

// The baseline NEON kernel groups bytes 0,1,8,9 into the first
// accumulator, then 2,3,10,11, etc. Preserve that order for SDOT.
static inline int8x16_t group(int8x16_t v) {
    int16x8_t a = vreinterpretq_s16_s8(v);
    return vreinterpretq_s8_s16(vzip1q_s16(a,vextq_s16(a,a,4)));
}

__attribute__((target("dotprod"), always_inline))
static inline float32x4_t add_block(float32x4_t sum, int8x16_t lo, int8x16_t hi,
                                   const block_q8_0 *y, float d) {
    int32x4_t p = vdotq_s32(vdupq_n_s32(0),group(lo),group(vld1q_s8(y->qs)));
    p = vdotq_s32(p,group(hi),group(vld1q_s8(y->qs+16)));
    return vmlaq_n_f32(sum,vcvtq_f32_s32(p),d*ggml_fp16_to_fp32(y->d));
}

__attribute__((target("dotprod"), noinline))
static float dot5(int n, const block_q5_0 *x, const block_q8_0 *y) {
    const uint8x16_t bits = {1,2,4,8,16,32,64,128,1,2,4,8,16,32,64,128};
    float32x4_t acc[2] = {vdupq_n_f32(0),vdupq_n_f32(0)};
    for (int i = 0; i < n; i+=2) {
        for (int k = i; k < i+2; ++k) {
            uint8x16_t q = vld1q_u8(x[k].qs);
            const uint8_t *h = x[k].qh;
            uint8x16_t h0 = vcombine_u8(vdup_n_u8(h[0]),vdup_n_u8(h[1]));
            uint8x16_t h1 = vcombine_u8(vdup_n_u8(h[2]),vdup_n_u8(h[3]));
            // Set the upper nibble to 0xf when the extra bit is clear.
            uint8x16_t a = vbicq_u8(vdupq_n_u8(240),vtstq_u8(h0,bits));
            uint8x16_t b = vbicq_u8(vdupq_n_u8(240),vtstq_u8(h1,bits));
            int8x16_t lo = vreinterpretq_s8_u8(vorrq_u8(a,vandq_u8(q,vdupq_n_u8(15))));
            int8x16_t hi = vreinterpretq_s8_u8(vorrq_u8(b,vshrq_n_u8(q,4)));
            acc[k&1] = add_block(acc[k&1],lo,hi,y+k,ggml_fp16_to_fp32(x[k].d));
        }
    }
    return vaddvq_f32(acc[0])+vaddvq_f32(acc[1]);
}

__attribute__((target("dotprod"), noinline))
static float dot8(int n, const block_q8_0 *x, const block_q8_0 *y) {
    float32x4_t acc[2] = {vdupq_n_f32(0),vdupq_n_f32(0)};
    for (int i = 0; i < n; i+=2) {
        for (int k = i; k < i+2; ++k) {
            acc[k&1] = add_block(acc[k&1],vld1q_s8(x[k].qs),vld1q_s8(x[k].qs+16),
                                 y+k,ggml_fp16_to_fp32(x[k].d));
        }
    }
    return vaddvq_f32(acc[0])+vaddvq_f32(acc[1]);
}
#elif defined(__x86_64__) && defined(__SSSE3__)
#include <tmmintrin.h>

static inline int reduce(__m128i sum) {
    sum = _mm_add_epi32(sum,_mm_srli_si128(sum,8));
    return _mm_cvtsi128_si32(_mm_add_epi32(sum,_mm_srli_si128(sum,4)));
}

static float dot5(int n, const block_q5_0 *x, const block_q8_0 *y) {
    const __m128i bits = _mm_setr_epi8(1,2,4,8,16,32,64,-128,1,2,4,8,16,32,64,-128);
    const __m128i mask = _mm_set1_epi8(15), bias = _mm_set1_epi8(16);
    float sum = 0;
    for (int i = 0; i < n; ++i) {
        int32_t h;
        memcpy(&h,x[i].qh,sizeof h);
        __m128i high = _mm_cvtsi32_si128(h);
        __m128i a = _mm_shuffle_epi8(high,_mm_set_epi64x(0x0101010101010101LL,0));
        __m128i b = _mm_shuffle_epi8(high,_mm_set_epi64x(0x0303030303030303LL,0x0202020202020202LL));
        __m128i q = _mm_loadu_si128((const __m128i *)x[i].qs);
        __m128i lo = _mm_or_si128(_mm_and_si128(q,mask),
                     _mm_and_si128(bias,_mm_cmpeq_epi8(_mm_and_si128(a,bits),bits)));
        __m128i hi = _mm_or_si128(_mm_and_si128(_mm_srli_epi16(q,4),mask),
                     _mm_and_si128(bias,_mm_cmpeq_epi8(_mm_and_si128(b,bits),bits)));
        __m128i c = _mm_loadu_si128((const __m128i *)y[i].qs);
        __m128i d = _mm_loadu_si128((const __m128i *)(y[i].qs+16));
        // Unsigned weights in [0,31]. Remove their bias without ever
        // negating an int8 activation (which could be -128).
        __m128i p = _mm_add_epi16(_mm_maddubs_epi16(lo,c),_mm_maddubs_epi16(hi,d));
        __m128i z = _mm_add_epi16(_mm_maddubs_epi16(bias,c),_mm_maddubs_epi16(bias,d));
        int v = reduce(_mm_madd_epi16(_mm_sub_epi16(p,z),_mm_set1_epi16(1)));
        sum += (ggml_fp16_to_fp32(x[i].d)*ggml_fp16_to_fp32(y[i].d))*v;
    }
    return sum;
}

static inline __m128i half8(const int8_t *x, const int8_t *y) {
    __m128i a = _mm_loadu_si128((const __m128i *)x), b = _mm_loadu_si128((const __m128i *)y);
    __m128i sa = _mm_cmpgt_epi8(_mm_setzero_si128(),a), sb = _mm_cmpgt_epi8(_mm_setzero_si128(),b);
    return _mm_add_epi32(_mm_madd_epi16(_mm_unpacklo_epi8(a,sa),_mm_unpacklo_epi8(b,sb)),
                         _mm_madd_epi16(_mm_unpackhi_epi8(a,sa),_mm_unpackhi_epi8(b,sb)));
}

static float dot8(int n, const block_q8_0 *x, const block_q8_0 *y) {
    float sum = 0;
    for (int i = 0; i < n; ++i) {
        int v = reduce(_mm_add_epi32(half8(x[i].qs,y[i].qs),half8(x[i].qs+16,y[i].qs+16)));
        sum += v*(ggml_fp16_to_fp32(x[i].d)*ggml_fp16_to_fp32(y[i].d));
    }
    return sum;
}
#endif

int studio_init_small(void) {
#if defined(__aarch64__) || (defined(__x86_64__) && defined(__SSSE3__))
#if defined(__aarch64__)
    if (!(getauxval(AT_HWCAP) & HWCAP_ASIMDDP)) return 0;
#endif
    block_q5_0 x[32];
    block_q8_0 z[32], y[32];
    int ok5 = ggml_get_type_traits_cpu(GGML_TYPE_Q5_0)->vec_dot == studio_dot_q5;
    int ok8 = ggml_get_type_traits_cpu(GGML_TYPE_Q8_0)->vec_dot == studio_dot_q8;
    uint32_t seed = 975;
    for (int b = 0; b < 32; ++b) {
        x[b].d = z[b].d = ggml_fp32_to_fp16(0.001f*(b+1));
        y[b].d = ggml_fp32_to_fp16(0.0007f*(b+1));
        for (int i = 0; i < 32; ++i) {
            seed = 1664525u*seed + 1013904223u;
            if (i < 16) x[b].qs[i] = (uint8_t)(seed>>16);
            if (i < 4) x[b].qh[i] = (uint8_t)(seed>>8);
            z[b].qs[i] = (int8_t)((int)(seed&255)-128);
            y[b].qs[i] = (int8_t)((int)(seed>>24)-128);
        }
        if (b%2 == 0) continue;
        float expected = 0;
        ggml_vec_dot_q5_0_q8_0((b+1)*32,&expected,0,x,0,y,0,1);
        if (dot5(b+1,x,y) != expected) ok5 = 0;
        ggml_vec_dot_q8_0_q8_0((b+1)*32,&expected,0,z,0,y,0,1);
        if (dot8(b+1,z,y) != expected) ok8 = 0;
    }
    enabled5 = ok5;
    enabled8 = ok8;
#endif
    return enabled5 + 2*enabled8;
}

void studio_dot_q5(int n, float *s, size_t bs, const void *x, size_t bx,
                   const void *y, size_t by, int rows) {
#if defined(__aarch64__) || (defined(__x86_64__) && defined(__SSSE3__))
    if (enabled5 && rows == 1 && n > 0 && n%64 == 0) {
        *s = dot5(n/32,x,y);
        return;
    }
#endif
    ggml_vec_dot_q5_0_q8_0(n,s,bs,x,bx,y,by,rows);
}

void studio_dot_q8(int n, float *s, size_t bs, const void *x, size_t bx,
                   const void *y, size_t by, int rows) {
#if defined(__aarch64__) || (defined(__x86_64__) && defined(__SSSE3__))
    if (enabled8 && rows == 1 && n > 0 && n%64 == 0) {
        *s = dot8(n/32,x,y);
        return;
    }
#endif
    ggml_vec_dot_q8_0_q8_0(n,s,bs,x,bx,y,by,rows);
}
