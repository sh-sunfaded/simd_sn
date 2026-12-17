/* SPDX-License-Identifier: LGPL-3.0-only */
/* simd_sn devhost pre-T2 measurement: FFI cost, LTO, autovectorization, AVX-512 datapath */
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include <time.h>
#include <math.h>
#include <cpuid.h>
#include <immintrin.h>

static inline double now(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return ts.tv_sec + ts.tv_nsec * 1e-9;
}

/* --- Scalar reference implementations --- */
float scalar_dot(const float *a, const float *b, size_t n) {
    double s = 0.0;
    for (size_t i = 0; i < n; ++i) s += (double)a[i] * (double)b[i];
    return (float)s;
}

float scalar_fma(const float *a, const float *b, const float *c, size_t n) {
    float s = 0.0f;
    for (size_t i = 0; i < n; ++i) s += fmaf(a[i], b[i], c[i]);
    return s;
}

/* --- AVX2 batch kernels --- */
float avx2_dot(const float *a, const float *b, size_t n) {
    __m256 acc0 = _mm256_setzero_ps();
    __m256 acc1 = _mm256_setzero_ps();
    size_t i = 0;
    for (; i + 16 <= n; i += 16) {
        __m256 a0 = _mm256_loadu_ps(a + i);
        __m256 a1 = _mm256_loadu_ps(a + i + 8);
        __m256 b0 = _mm256_loadu_ps(b + i);
        __m256 b1 = _mm256_loadu_ps(b + i + 8);
        acc0 = _mm256_fmadd_ps(a0, b0, acc0);
        acc1 = _mm256_fmadd_ps(a1, b1, acc1);
    }
    for (; i + 8 <= n; i += 8) {
        __m256 a0 = _mm256_loadu_ps(a + i);
        __m256 b0 = _mm256_loadu_ps(b + i);
        acc0 = _mm256_fmadd_ps(a0, b0, acc0);
    }
    __m256 s = _mm256_add_ps(acc0, acc1);
    __m256 h = _mm256_hadd_ps(s, s);
    h = _mm256_hadd_ps(h, h);
    float tmp[8];
    _mm256_storeu_ps(tmp, h);
    float r = tmp[0] + tmp[4];
    for (; i < n; ++i) r += a[i] * b[i];
    return r;
}

float avx2_fma_batch(const float *a, const float *b, const float *c, size_t n) {
    __m256 acc = _mm256_setzero_ps();
    size_t i = 0;
    for (; i + 8 <= n; i += 8) {
        __m256 av = _mm256_loadu_ps(a + i);
        __m256 bv = _mm256_loadu_ps(b + i);
        __m256 cv = _mm256_loadu_ps(c + i);
        acc = _mm256_add_ps(acc, _mm256_fmadd_ps(av, bv, cv));
    }
    float tmp[8];
    _mm256_storeu_ps(tmp, acc);
    float s = tmp[0]+tmp[1]+tmp[2]+tmp[3]+tmp[4]+tmp[5]+tmp[6]+tmp[7];
    for (; i < n; ++i) s += fmaf(a[i], b[i], c[i]);
    return s;
}

/* --- Per-8-lane extern-style wrappers (mimic @extern calls) --- */
void avx2_vec8f_loadu(const float *src, float *dst) {
    _mm256_storeu_ps(dst, _mm256_loadu_ps(src));
}
void avx2_vec8f_storeu(const float *src, float *dst) {
    _mm256_storeu_ps(dst, _mm256_loadu_ps(src));
}
void avx2_vec8f_mul(const float *a, const float *b, float *dst) {
    _mm256_storeu_ps(dst, _mm256_mul_ps(_mm256_loadu_ps(a), _mm256_loadu_ps(b)));
}
void avx2_vec8f_fma(const float *a, float b_lane0, const float *c, float *dst) {
    __m256 bv = _mm256_set1_ps(b_lane0);
    _mm256_storeu_ps(dst, _mm256_fmadd_ps(_mm256_loadu_ps(a), bv, _mm256_loadu_ps(c)));
}

float percall_fma(const float *a, const float *b, const float *c, size_t n) {
    float buf[8] __attribute__((aligned(32))) = {0};
    float s = 0.0f;
    for (size_t i = 0; i + 8 <= n; i += 8) {
        avx2_vec8f_fma(a + i, b[i], c + i, buf);
        for (int k = 0; k < 8; ++k) s += buf[k];
    }
    return s;
}

/* --- AVX-512 datapath width probe --- */
int avx512_available(void) {
    uint32_t eax=0, ebx=0, ecx=0, edx=0;
    __cpuid_count(7, 0, eax, ebx, ecx, edx);
    int avx512f = (ebx >> 16) & 1;
    __cpuid_count(1, 0, eax, ebx, ecx, edx);
    int osxsave = (ecx >> 27) & 1;
    if (!osxsave || !avx512f) return 0;
    uint64_t xcr0;
    __asm__ __volatile__("xgetbv" : "=a"(xcr0) : "c"(0) : "%edx");
    if ((xcr0 & 0xE0) != 0xE0) return 0;
    return 1;
}

float avx512_fma_batch(const float *a, const float *b, const float *c, size_t n) {
    __m512 acc = _mm512_setzero_ps();
    size_t i = 0;
    for (; i + 16 <= n; i += 16) {
        __m512 av = _mm512_loadu_ps(a + i);
        __m512 bv = _mm512_loadu_ps(b + i);
        __m512 cv = _mm512_loadu_ps(c + i);
        acc = _mm512_fmadd_ps(av, bv, acc);
        acc = _mm512_add_ps(acc, cv);
    }
    float s = _mm512_reduce_add_ps(acc);
    for (; i < n; ++i) s += fmaf(a[i], b[i], c[i]);
    return s;
}

float avx512_dot_batch(const float *a, const float *b, size_t n) {
    __m512 acc0 = _mm512_setzero_ps();
    __m512 acc1 = _mm512_setzero_ps();
    size_t i = 0;
    for (; i + 32 <= n; i += 32) {
        acc0 = _mm512_fmadd_ps(_mm512_loadu_ps(a+i), _mm512_loadu_ps(b+i), acc0);
        acc1 = _mm512_fmadd_ps(_mm512_loadu_ps(a+i+16), _mm512_loadu_ps(b+i+16), acc1);
    }
    for (; i + 16 <= n; i += 16) {
        acc0 = _mm512_fmadd_ps(_mm512_loadu_ps(a+i), _mm512_loadu_ps(b+i), acc0);
    }
    acc0 = _mm512_add_ps(acc0, acc1);
    float s = _mm512_reduce_add_ps(acc0);
    for (; i < n; ++i) s += a[i]*b[i];
    return s;
}

int main(int argc, char **argv) {
    (void)argc; (void)argv;
    printf("# simd_sn devhost pre-T2 measurements\n");
    printf("CPU: "); fflush(stdout); system("grep 'model name' /proc/cpuinfo | head -n1");
    printf("compiler: %s\n", __VERSION__);

    const size_t N = 1 << 20;
    float *a = (float*)aligned_alloc(64, N * sizeof(float));
    float *b = (float*)aligned_alloc(64, N * sizeof(float));
    float *c = (float*)aligned_alloc(64, N * sizeof(float));
    for (size_t i = 0; i < N; ++i) {
        a[i] = (float)( (int)(i % 7) - 3 );
        b[i] = (float)( (int)(i % 5) - 2 );
        c[i] = (float)( (int)(i % 11) - 5 );
    }

    int warm = 100, rep = 500;
    double t0, t1;

    /* Autovectorization probe: scalar dot compiled with same flags */
    for (int w = 0; w < warm; ++w) { volatile float s = scalar_dot(a,b,N); (void)s; }
    t0 = now();
    for (int r = 0; r < rep; ++r) { volatile float s = scalar_dot(a,b,N); (void)s; }
    t1 = now();
    double t_scalar_dot = (t1-t0)/rep;

    /* AVX2 batch dot */
    for (int w = 0; w < warm; ++w) { volatile float s = avx2_dot(a,b,N); (void)s; }
    t0 = now();
    for (int r = 0; r < rep; ++r) { volatile float s = avx2_dot(a,b,N); (void)s; }
    t1 = now();
    double t_avx2_dot = (t1-t0)/rep;

    /* per-call (extern-style) fma */
    for (int w = 0; w < warm; ++w) { volatile float s = percall_fma(a,b,c,N); (void)s; }
    t0 = now();
    for (int r = 0; r < rep; ++r) { volatile float s = percall_fma(a,b,c,N); (void)s; }
    t1 = now();
    double t_percall_fma = (t1-t0)/rep;

    /* AVX2 batch fma */
    for (int w = 0; w < warm; ++w) { volatile float s = avx2_fma_batch(a,b,c,N); (void)s; }
    t0 = now();
    for (int r = 0; r < rep; ++r) { volatile float s = avx2_fma_batch(a,b,c,N); (void)s; }
    t1 = now();
    double t_avx2_fma = (t1-t0)/rep;

    printf("\n## Results (N=%zu, ns/element)\n", N);
    printf("- scalar_dot (autovectorization probe): %.4f ns/elem\n", t_scalar_dot / N * 1e9);
    printf("- avx2_dot batch: %.4f ns/elem (speedup vs scalar %.2fx)\n", t_avx2_dot / N * 1e9, t_scalar_dot/t_avx2_dot);
    printf("- percall_fma (extern-style): %.4f ns/elem (vs batch %.2fx)\n", t_percall_fma / N * 1e9, t_percall_fma/t_avx2_fma);
    printf("- avx2_fma batch: %.4f ns/elem\n", t_avx2_fma / N * 1e9);

    /* AVX-512 datapath width probe */
    if (avx512_available()) {
        printf("\nAVX-512: available\n");
        for (int w = 0; w < warm; ++w) { volatile float s = avx512_fma_batch(a,b,c,N); (void)s; }
        t0 = now();
        for (int r = 0; r < rep; ++r) { volatile float s = avx512_fma_batch(a,b,c,N); (void)s; }
        t1 = now();
        double t_avx512_fma = (t1-t0)/rep;
        for (int w = 0; w < warm; ++w) { volatile float s = avx512_dot_batch(a,b,N); (void)s; }
        t0 = now();
        for (int r = 0; r < rep; ++r) { volatile float s = avx512_dot_batch(a,b,N); (void)s; }
        t1 = now();
        double t_avx512_dot = (t1-t0)/rep;
        printf("- avx512_fma batch: %.4f ns/elem (vs avx2 batch %.2fx)\n", t_avx512_fma / N * 1e9, t_avx2_fma/t_avx512_fma);
        printf("- avx512_dot batch: %.4f ns/elem (vs avx2 batch %.2fx)\n", t_avx512_dot / N * 1e9, t_avx2_dot/t_avx512_dot);
        double fma_ratio = t_avx512_fma / t_avx2_fma;
        double dot_ratio = t_avx512_dot / t_avx2_dot;
        if (fma_ratio < 1.35 && dot_ratio < 1.35) {
            printf("Inference: likely 256-bit datapath (AVX-512 on 256-bit units, speedup modest)\n");
        } else if (fma_ratio < 0.75 && dot_ratio < 0.75) {
            printf("Inference: likely 512-bit datapath (strong AVX-512 speedup)\n");
        } else {
            printf("Inference: mixed / model-dependent behavior\n");
        }
    } else {
        printf("\nAVX-512: NOT available\n");
    }

    free(a); free(b); free(c);
    return 0;
}
