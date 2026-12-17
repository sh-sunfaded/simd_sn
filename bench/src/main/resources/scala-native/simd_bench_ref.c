/* SPDX-License-Identifier: LGPL-3.0-only */
/* T7 benchmark: level-1 scalar reference kernels.
 *
 * Compiled by Scala Native with the same compileOptions (-mavx2 -mfma
 * -ffp-contract=off -DNDEBUG) and LTO mode as the library (ADR-021).
 *
 * simdbench_ref_add / _fma / _dot are plain loops: clang auto-vectorizes
 * add and fma at -O2/-O3; dot is a sequential FP sum, which clang does not
 * vectorize without -ffast-math (it is scalar by construction, and
 * -ffast-math is not allowed here: it would change element-wise results).
 *
 * simdbench_ref_*_novec are the same loops with loop vectorization disabled
 * by pragma. They give a scalar floor for context; they are not level 1.
 */
#include <math.h>

void simdbench_ref_add(const float *a, const float *b, float *dst, int n) {
    for (int i = 0; i < n; ++i) dst[i] = a[i] + b[i];
}

void simdbench_ref_add_novec(const float *a, const float *b, float *dst, int n) {
#pragma clang loop vectorize(disable) interleave(disable)
    for (int i = 0; i < n; ++i) dst[i] = a[i] + b[i];
}

void simdbench_ref_fma(const float *a, const float *b, const float *c, float *dst, int n) {
    for (int i = 0; i < n; ++i) dst[i] = fmaf(a[i], b[i], c[i]);
}

void simdbench_ref_fma_novec(const float *a, const float *b, const float *c, float *dst, int n) {
#pragma clang loop vectorize(disable) interleave(disable)
    for (int i = 0; i < n; ++i) dst[i] = fmaf(a[i], b[i], c[i]);
}

float simdbench_ref_dot(const float *a, const float *b, int n) {
    float s = 0.0f;
    for (int i = 0; i < n; ++i) s += a[i] * b[i];
    return s;
}
