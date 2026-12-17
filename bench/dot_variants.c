/* SPDX-License-Identifier: LGPL-3.0-only */
/* T10: how much does the dot reduction order cost?  Standalone C, not part of the sbt build.
 *   A  simdsn_batch8_dot (ADR-013 compatible: Vec8f tree per chunk, chunk results added in index order)
 *   B  the same trees, four independent accumulators (changes the bits)
 *   C  lane-wise vector fma accumulation, one horizontal tree at the end (changes the tree and the bits)
 * Build and run (pinned like bench/run.sh):
 *   clang -O3 -mavx2 -mfma -ffp-contract=off -DNDEBUG bench/dot_variants.c \
 *         src/main/resources/scala-native/simd/avx2.c -lm -o /tmp/dot_variants && taskset -c 2 /tmp/dot_variants
 * Best of 31 samples per n; the header include path below is relative to the repository root. */
#include <immintrin.h>
#include <stdio.h>
#include <stdlib.h>
#include <time.h>
#include <stdint.h>
#include "../src/main/resources/scala-native/simd/avx2.h"
static inline float tree(__m256 p){ __m256 s1=_mm256_hadd_ps(p,p); __m256 s2=_mm256_hadd_ps(s1,s1);
  return _mm_cvtss_f32(_mm256_castps256_ps128(s2))+_mm_cvtss_f32(_mm256_extractf128_ps(s2,1)); }
/* B: same trees, 4 independent accumulators (bits differ) */
float dotB(const float*a,const float*b,int n){ float c0=0,c1=0,c2=0,c3=0; int i=0;
  for(;i+32<=n;i+=32){ c0+=tree(_mm256_mul_ps(_mm256_load_ps(a+i),_mm256_load_ps(b+i)));
    c1+=tree(_mm256_mul_ps(_mm256_load_ps(a+i+8),_mm256_load_ps(b+i+8)));
    c2+=tree(_mm256_mul_ps(_mm256_load_ps(a+i+16),_mm256_load_ps(b+i+16)));
    c3+=tree(_mm256_mul_ps(_mm256_load_ps(a+i+24),_mm256_load_ps(b+i+24))); }
  return (c0+c1)+(c2+c3); }
/* C: vector accumulate (4 regs, fma), horizontal sum at the end: throughput limit */
float dotC(const float*a,const float*b,int n){ __m256 v0=_mm256_setzero_ps(),v1=v0,v2=v0,v3=v0; int i=0;
  for(;i+32<=n;i+=32){ v0=_mm256_fmadd_ps(_mm256_load_ps(a+i),_mm256_load_ps(b+i),v0);
    v1=_mm256_fmadd_ps(_mm256_load_ps(a+i+8),_mm256_load_ps(b+i+8),v1);
    v2=_mm256_fmadd_ps(_mm256_load_ps(a+i+16),_mm256_load_ps(b+i+16),v2);
    v3=_mm256_fmadd_ps(_mm256_load_ps(a+i+24),_mm256_load_ps(b+i+24),v3); }
  return tree(_mm256_add_ps(_mm256_add_ps(v0,v1),_mm256_add_ps(v2,v3))); }
static double now(){struct timespec t;clock_gettime(CLOCK_MONOTONIC,&t);return t.tv_sec*1e9+t.tv_nsec;}
volatile float sink;
#define BENCH(name,call) do{ double best=1e30; for(int s=0;s<31;s++){ double t0=now(); for(int r=0;r<reps;r++) sink=call; double t=(now()-t0)/reps/n; if(t<best)best=t;} printf("%-22s n=%-8d %.4f ns/elem\n",name,n,best);}while(0)
int main(void){ for(int n=1024;n<=1048576;n*=32){ float*a=aligned_alloc(32,n*4),*b=aligned_alloc(32,n*4);
  for(int i=0;i<n;i++){a[i]=0.5f+(i%100)*0.01f;b[i]=1.0f-(i%37)*0.03f;} int reps=(int)(4e6/n)+2;
  BENCH("A current (compat)",simdsn_batch8_dot(a,b,n)); BENCH("B 4 acc, same trees",dotB(a,b,n)); BENCH("C vector fma acc",dotC(a,b,n)); } }
