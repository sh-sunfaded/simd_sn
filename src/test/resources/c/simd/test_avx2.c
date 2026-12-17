/* SPDX-License-Identifier: LGPL-3.0-only */
/* C assert-based test harness for simdsn AVX2 wrapper (T2).
   Compiled with -mavx2 -mfma -ffp-contract=off.
   Run under ASan/UBSan for UB detection. */
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include <assert.h>
#include <math.h>
#include <float.h>
#if defined(__has_feature)
#  if __has_feature(address_sanitizer)
/* Declared here so that no compiler-rt include path is needed. */
void __asan_poison_memory_region(void const volatile *addr, size_t size);
void __asan_unpoison_memory_region(void const volatile *addr, size_t size);
#    define SIMDSN_ASAN 1
#  endif
#endif
#include "../../../../main/resources/scala-native/simd/common.h"
#include "../../../../main/resources/scala-native/simd/avx2.h"

static inline float ref_add(float a, float b) { return a + b; }
static inline float ref_sub(float a, float b) { return a - b; }
static inline float ref_mul(float a, float b) { return a * b; }
static inline float ref_fma(float a, float b, float c) { return fmaf(a, b, c); }

static void assert_bitexact_8(const float *actual, const float *expected, const char *name) {
    for (int i = 0; i < 8; ++i) {
        if (actual[i] != expected[i]) {
            fprintf(stderr, "FAIL %s lane %d: got %.9g expected %.9g "
                            "(0x%08X vs 0x%08X)\n",
                    name, i, actual[i], expected[i],
                    (*(const uint32_t*)&actual[i]),
                    (*(const uint32_t*)&expected[i]));
            abort();
        }
    }
}

/* ADR-013 fixed reduction tree reference for Vec8f dot */
static float ref_dot_fixed(const float *a, const float *b) {
    float p[8];
    for (int i = 0; i < 8; ++i) p[i] = a[i] * b[i];
    /* Same tree as avx2.c */
    float s1_01 = p[0] + p[1];
    float s1_23 = p[2] + p[3];
    float s1_45 = p[4] + p[5];
    float s1_67 = p[6] + p[7];
    float s2_0123 = s1_01 + s1_23;
    float s2_4567 = s1_45 + s1_67;
    return s2_0123 + s2_4567;
}

/* ADR-020 dot bound: (n/16+5)*u*sum|ab| */
static int dot_within_bound(float actual, const float *a, const float *b, size_t n) {
    double sumabs = 0.0;
    for (size_t i = 0; i < n; ++i) sumabs += fabs((double)a[i] * (double)b[i]);
    double u = ldexp(1.0, -24); /* 2^-24 */
    double bound = ((double)n / 16.0 + 5.0) * u * sumabs;
    double err = fabs((double)actual - (double)ref_dot_fixed(a, b));
    if (!(err <= bound)) {
        fprintf(stderr, "dot bound violation: err=%.9g bound=%.9g\n", err, bound);
        return 0;
    }
    return 1;
}

static void test_fill(void) {
    float *v = simdsn_alloc_aligned(8*sizeof(float), 32);
    simdsn_vec8f_fill(3.5f, v);
    for (int i = 0; i < 8; ++i) assert(v[i] == 3.5f);
    simdsn_free_aligned(v);
    printf("test_fill OK\n");
}

static void test_load_store(void) {
    float *src = simdsn_alloc_aligned(8*sizeof(float), 32);
    for (int i = 0; i < 8; ++i) src[i] = (float)i;
    float *dst = simdsn_alloc_aligned(8*sizeof(float), 32);
    simdsn_vec8f_load(src, dst);
    assert_bitexact_8(dst, src, "load");
    float *out = simdsn_alloc_aligned(8*sizeof(float), 32);
    simdsn_vec8f_store(dst, out);
    assert_bitexact_8(out, src, "store");
    simdsn_free_aligned(src);
    simdsn_free_aligned(dst);
    simdsn_free_aligned(out);
    printf("test_load_store OK\n");
}

static void test_loadu_storeu_unaligned(void) {
    /* Use a char buffer and offset by 4 bytes to create unaligned float* */
    char raw[64 + 4];
    memset(raw, 0, sizeof(raw));
    float *unaligned_src = (float*)(raw + 4);
    for (int i = 0; i < 8; ++i) unaligned_src[i] = (float)(i + 1);

    float *aligned_dst = simdsn_alloc_aligned(8*sizeof(float), 32);
    simdsn_vec8f_loadu(unaligned_src, aligned_dst);
    for (int i = 0; i < 8; ++i) assert(aligned_dst[i] == (float)(i + 1));

    float expected[8] = {9,8,7,6,5,4,3,2};
    simdsn_vec8f_fill(0.0f, aligned_dst);
    for (int i = 0; i < 8; ++i) aligned_dst[i] = expected[i];
    simdsn_vec8f_storeu(aligned_dst, unaligned_src);
    for (int i = 0; i < 8; ++i) assert(unaligned_src[i] == expected[i]);

    simdsn_free_aligned(aligned_dst);
    printf("test_loadu_storeu_unaligned OK\n");
}

static void test_add(void) {
    float *a = simdsn_alloc_aligned(8*sizeof(float), 32);
    float *b = simdsn_alloc_aligned(8*sizeof(float), 32);
    float *out = simdsn_alloc_aligned(8*sizeof(float), 32);
    float expected[8];
    for (int i = 0; i < 8; ++i) { a[i] = (float)(i+1); b[i] = (float)(8-i); }
    for (int i = 0; i < 8; ++i) expected[i] = ref_add(a[i], b[i]);
    simdsn_vec8f_add(a, b, out);
    assert_bitexact_8(out, expected, "add");
    simdsn_free_aligned(a); simdsn_free_aligned(b); simdsn_free_aligned(out);
    printf("test_add OK\n");
}

static void test_sub(void) {
    float *a = simdsn_alloc_aligned(8*sizeof(float), 32);
    float *b = simdsn_alloc_aligned(8*sizeof(float), 32);
    float *out = simdsn_alloc_aligned(8*sizeof(float), 32);
    float expected[8];
    for (int i = 0; i < 8; ++i) { a[i] = (float)(i+1); b[i] = (float)(8-i); }
    for (int i = 0; i < 8; ++i) expected[i] = ref_sub(a[i], b[i]);
    simdsn_vec8f_sub(a, b, out);
    assert_bitexact_8(out, expected, "sub");
    simdsn_free_aligned(a); simdsn_free_aligned(b); simdsn_free_aligned(out);
    printf("test_sub OK\n");
}

static void test_mul(void) {
    float *a = simdsn_alloc_aligned(8*sizeof(float), 32);
    float *b = simdsn_alloc_aligned(8*sizeof(float), 32);
    float *out = simdsn_alloc_aligned(8*sizeof(float), 32);
    float expected[8];
    for (int i = 0; i < 8; ++i) { a[i] = (float)(i+1); b[i] = (float)(i+2); }
    for (int i = 0; i < 8; ++i) expected[i] = ref_mul(a[i], b[i]);
    simdsn_vec8f_mul(a, b, out);
    assert_bitexact_8(out, expected, "mul");
    simdsn_free_aligned(a); simdsn_free_aligned(b); simdsn_free_aligned(out);
    printf("test_mul OK\n");
}

static void test_fma(void) {
    float *a = simdsn_alloc_aligned(8*sizeof(float), 32);
    float *b = simdsn_alloc_aligned(8*sizeof(float), 32);
    float *c = simdsn_alloc_aligned(8*sizeof(float), 32);
    float *out = simdsn_alloc_aligned(8*sizeof(float), 32);
    float expected[8];
    a[0]=1.5f; a[1]=-2.0f; a[2]=3.25f; a[3]=-4.0f; a[4]=0.5f; a[5]=-0.25f; a[6]=1.0f; a[7]=-1.0f;
    b[0]=2.0f; b[1]= 3.0f; b[2]=-1.5f; b[3]= 2.5f; b[4]=4.0f; b[5]= 8.0f; b[6]=0.125f; b[7]=0.5f;
    c[0]=0.5f; c[1]=-1.0f; c[2]= 2.0f; c[3]=-3.0f; c[4]=1.5f; c[5]=-2.5f; c[6]=3.0f; c[7]=-4.0f;
    for (int i = 0; i < 8; ++i) expected[i] = ref_fma(a[i], b[i], c[i]);
    simdsn_vec8f_fma(a, b, c, out);
    assert_bitexact_8(out, expected, "fma");
    simdsn_free_aligned(a); simdsn_free_aligned(b); simdsn_free_aligned(c); simdsn_free_aligned(out);
    printf("test_fma OK\n");
}

/* ADR-020: cancellation-prone inputs for dot */
static void test_dot(void) {
    float *a = simdsn_alloc_aligned(8*sizeof(float), 32);
    float *b = simdsn_alloc_aligned(8*sizeof(float), 32);
    a[0]= 1.0f; a[1]=-2.0f; a[2]= 3.0f; a[3]=-4.0f; a[4]= 5.0f; a[5]=-6.0f; a[6]= 7.0f; a[7]=-8.0f;
    b[0]=-8.0f; b[1]= 7.0f; b[2]=-6.0f; b[3]= 5.0f; b[4]=-4.0f; b[5]= 3.0f; b[6]=-2.0f; b[7]= 1.0f;
    float r = simdsn_vec8f_dot(a, b);
    float ref = ref_dot_fixed(a, b);
    assert(r == ref); /* bit-exact with same fixed tree */
    assert(dot_within_bound(r, a, b, 8));

    /* Another cancellation set (alternating small/large) */
    float *a2 = simdsn_alloc_aligned(8*sizeof(float), 32);
    float *b2 = simdsn_alloc_aligned(8*sizeof(float), 32);
    a2[0]=1e12f; a2[1]=-1e12f; a2[2]=1e12f; a2[3]=-1e12f; a2[4]=1.0f; a2[5]=-1.0f; a2[6]=2.0f; a2[7]=-2.0f;
    b2[0]=1.0f;  b2[1]= 1.0f;  b2[2]=-1.0f; b2[3]=-1.0f;  b2[4]=1e12f; b2[5]=-1e12f; b2[6]=1e12f; b2[7]=-1e12f;
    float r2 = simdsn_vec8f_dot(a2, b2);
    float ref2 = ref_dot_fixed(a2, b2);
    assert(r2 == ref2);
    assert(dot_within_bound(r2, a2, b2, 8));
    simdsn_free_aligned(a); simdsn_free_aligned(b);
    simdsn_free_aligned(a2); simdsn_free_aligned(b2);
    printf("test_dot OK\n");
}

/* ---- T10 batch kernels ---- */

/* Buffer of exactly n floats, 32-byte aligned.  The allocator rounds the size
   up, so under ASan the bytes after element n-1 are poisoned by hand to make
   an over-read in the tail visible. */
static float *batch_alloc(size_t n) {
    float *p = simdsn_alloc_aligned(n * sizeof(float), 32);
#ifdef SIMDSN_ASAN
    size_t used = n * sizeof(float);
    size_t cap  = (used + 31) & ~(size_t)31;
    if (cap == 0) cap = 32;
    if (cap > used) __asan_poison_memory_region((char *)p + used, cap - used);
#endif
    return p;
}

static void batch_free(float *p, size_t n) {
#ifdef SIMDSN_ASAN
    size_t used = n * sizeof(float);
    size_t cap  = (used + 31) & ~(size_t)31;
    if (cap == 0) cap = 32;
    if (cap > used) __asan_unpoison_memory_region((char *)p + used, cap - used);
#endif
    (void)n;
    simdsn_free_aligned(p);
}

static void fill_mixed(float *p, size_t n, uint64_t seed, float scale) {
    uint64_t s = seed;
    for (size_t i = 0; i < n; ++i) {
        s = s * 6364136223846793005ULL + 1442695040888963407ULL;
        p[i] = ((float)(int32_t)(s >> 40) / 16777216.0f * 2.0f - 1.0f) * scale;
    }
}

static void test_batch(void) {
    static const int sizes[] = {0, 1, 7, 8, 9, 15, 16, 31, 32, 33, 63, 64, 65, 100, 1000, 1003, 4096};
    for (size_t k = 0; k < sizeof(sizes) / sizeof(sizes[0]); ++k) {
        int n = sizes[k];
        float *a = batch_alloc(n), *b = batch_alloc(n), *c = batch_alloc(n), *d = batch_alloc(n);
        fill_mixed(a, n, 1 + n, 100.0f);
        fill_mixed(b, n, 7 + n, 1.0f);
        fill_mixed(c, n, 17 + n, 10.0f);

        /* add: bit-exact */
        simdsn_batch8_add(a, b, d, n);
        for (int i = 0; i < n; ++i) assert(d[i] == ref_add(a[i], b[i]));

        /* fma: bit-exact against fmaf in every element, tail included */
        simdsn_batch8_fma(a, b, c, d, n);
        for (int i = 0; i < n; ++i) assert(d[i] == ref_fma(a[i], b[i], c[i]));

        /* dot: bit-identical to the per-chunk loop (ADR-013), within the ADR-020 bound */
        float ref = 0.0f;
        int i = 0;
        for (; i + 8 <= n; i += 8) ref += simdsn_vec8f_dot(a + i, b + i);
        for (; i < n; ++i) ref += a[i] * b[i];
        float got = simdsn_batch8_dot(a, b, n);
        assert(memcmp(&got, &ref, sizeof got) == 0);
        double sumabs = 0.0, exact = 0.0;
        for (int j = 0; j < n; ++j) { double p = (double)a[j] * (double)b[j]; exact += p; sumabs += fabs(p); }
        assert(fabs((double)got - exact) <= ((double)n / 16.0 + 5.0) * ldexp(1.0, -24) * sumabs);

        batch_free(a, n); batch_free(b, n); batch_free(c, n); batch_free(d, n);
    }
    printf("test_batch OK\n");
}

int main(void) {
    printf("=== simd_sn C test harness (avx2) ===\n");
    test_fill();
    test_load_store();
    test_loadu_storeu_unaligned();
    test_add();
    test_sub();
    test_mul();
    test_fma();
    test_dot();
    test_batch();
    printf("=== all tests passed ===\n");
    return 0;
}
