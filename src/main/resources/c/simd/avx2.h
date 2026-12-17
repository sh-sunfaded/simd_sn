/* SPDX-License-Identifier: LGPL-3.0-only */
#ifndef SIMD_SN_AVX2_H
#define SIMD_SN_AVX2_H

#include <stddef.h>

/* Vec8f AVX2 wrapper (pointer ABI).
   All pointers denote 32-byte aligned buffers of 8 floats. */

void simdsn_vec8f_fill(float x, float *dst);
void simdsn_vec8f_load(const float *src, float *dst);
void simdsn_vec8f_loadu(const float *src, float *dst);
void simdsn_vec8f_store(const float *src, float *dst);
void simdsn_vec8f_storeu(const float *src, float *dst);

void simdsn_vec8f_add(const float *a, const float *b, float *dst);
void simdsn_vec8f_sub(const float *a, const float *b, float *dst);
void simdsn_vec8f_mul(const float *a, const float *b, float *dst);
void simdsn_vec8f_fma(const float *a, const float *b, const float *c, float *dst);

/* Dot product with a fixed reduction tree (width=8, n=8).
   The reduction order is deterministic and specified in ADR-013. */
float simdsn_vec8f_dot(const float *a, const float *b);

#endif
