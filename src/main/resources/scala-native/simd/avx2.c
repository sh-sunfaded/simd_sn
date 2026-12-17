/* SPDX-License-Identifier: LGPL-3.0-only */
#include "avx2.h"
#include <immintrin.h>
#include <assert.h>
#include <stdint.h>

/* ADR-013 / ADR-018: loadu is the default; load/store assume alignment.
   Alignment contract is checked only in debug builds (NDEBUG absent). */

static inline void check_alignment(const void *p, size_t align) {
    assert(((uintptr_t)p & (align - 1)) == 0);
}

void simdsn_vec8f_fill(float x, float *dst) {
    assert(dst != NULL);
    check_alignment(dst, 32);
    _mm256_store_ps(dst, _mm256_set1_ps(x));
}

void simdsn_vec8f_load(const float *src, float *dst) {
    assert(src != NULL);
    assert(dst != NULL);
    check_alignment(src, 32);
    check_alignment(dst, 32);
    _mm256_store_ps(dst, _mm256_load_ps(src));
}

void simdsn_vec8f_loadu(const float *src, float *dst) {
    assert(src != NULL);
    assert(dst != NULL);
    check_alignment(dst, 32);
    _mm256_store_ps(dst, _mm256_loadu_ps(src));
}

void simdsn_vec8f_store(const float *src, float *dst) {
    assert(src != NULL);
    assert(dst != NULL);
    check_alignment(src, 32);
    check_alignment(dst, 32);
    _mm256_store_ps(dst, _mm256_load_ps(src));
}

void simdsn_vec8f_storeu(const float *src, float *dst) {
    assert(src != NULL);
    assert(dst != NULL);
    check_alignment(src, 32);
    _mm256_storeu_ps(dst, _mm256_load_ps(src));
}

void simdsn_vec8f_add(const float *a, const float *b, float *dst) {
    assert(a != NULL);
    assert(b != NULL);
    assert(dst != NULL);
    check_alignment(a, 32);
    check_alignment(b, 32);
    check_alignment(dst, 32);
    _mm256_store_ps(dst, _mm256_add_ps(_mm256_load_ps(a), _mm256_load_ps(b)));
}

void simdsn_vec8f_sub(const float *a, const float *b, float *dst) {
    assert(a != NULL);
    assert(b != NULL);
    assert(dst != NULL);
    check_alignment(a, 32);
    check_alignment(b, 32);
    check_alignment(dst, 32);
    _mm256_store_ps(dst, _mm256_sub_ps(_mm256_load_ps(a), _mm256_load_ps(b)));
}

void simdsn_vec8f_mul(const float *a, const float *b, float *dst) {
    assert(a != NULL);
    assert(b != NULL);
    assert(dst != NULL);
    check_alignment(a, 32);
    check_alignment(b, 32);
    check_alignment(dst, 32);
    _mm256_store_ps(dst, _mm256_mul_ps(_mm256_load_ps(a), _mm256_load_ps(b)));
}

/* ADR-015: fma is single-rounding and must not be contracted from
   separate mul+add by the compiler.  build.sbt passes
   -ffp-contract=off; this file must not override that. */
void simdsn_vec8f_fma(const float *a, const float *b, const float *c, float *dst) {
    assert(a != NULL);
    assert(b != NULL);
    assert(c != NULL);
    assert(dst != NULL);
    check_alignment(a, 32);
    check_alignment(b, 32);
    check_alignment(c, 32);
    check_alignment(dst, 32);
    _mm256_store_ps(dst,
        _mm256_fmadd_ps(_mm256_load_ps(a), _mm256_load_ps(b), _mm256_load_ps(c)));
}

/* Fixed reduction tree for Vec8f dot (width=8, n=8).
   Tree (using hadd for deterministic lane pairing):
     p = a * b
     s1_01   = p0+p1 , s1_23   = p2+p3  (hadd low 128)
     s1_45   = p4+p5 , s1_67   = p6+p7  (hadd high 128)
     s2_0123 = s1_01+s1_23                (hadd low 128)
     s2_4567 = s1_45+s1_67                (hadd high 128)
     result  = s2_0123 + s2_4567
   This order depends only on width (8) and n (8). */
float simdsn_vec8f_dot(const float *a, const float *b) {
    assert(a != NULL);
    assert(b != NULL);
    check_alignment(a, 32);
    check_alignment(b, 32);
    __m256 p = _mm256_mul_ps(_mm256_load_ps(a), _mm256_load_ps(b));
    __m256 s1 = _mm256_hadd_ps(p, p);
    __m256 s2 = _mm256_hadd_ps(s1, s1);
    float tmp[8];
    _mm256_storeu_ps(tmp, s2);
    return tmp[0] + tmp[4];
}
