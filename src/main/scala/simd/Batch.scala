/* SPDX-License-Identifier: LGPL-3.0-only */
package simd

import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*

/** Batch kernels operating on raw float arrays.
  *
  * These avoid per-Vec allocation overhead by calling the sn-bindgen-generated
  * `@extern` functions directly on already-aligned slices. Tail elements
  * are handled with scalar fallbacks (SPEC §4 "端数はバッチ内で処理する").
  */
object Batch {

  /** Dot product of two arrays of length `n` using Vec8f internally.
    * `a` and `b` should be 32-byte aligned for full throughput. */
  def dot(a: Ptr[Float], b: Ptr[Float], n: Int): Float = {
    var i = 0
    var sum = 0.0f
    while (i + 8 <= n) {
      sum += gen.functions.simdsn_vec8f_dot(a + i, b + i)
      i += 8
    }
    while (i < n) {
      sum += a(i) * b(i)
      i += 1
    }
    sum
  }

  /** Dot product using Vec16f (AVX-512). Requires 64-byte aligned slices. */
  def dot16(a: Ptr[Float], b: Ptr[Float], n: Int): Float = {
    var i = 0
    var sum = 0.0f
    while (i + 16 <= n) {
      sum += gen.avx512.functions.simdsn_vec16f_dot(a + i, b + i)
      i += 16
    }
    while (i < n) {
      sum += a(i) * b(i)
      i += 1
    }
    sum
  }

  /** Element-wise `dst(i) = a(i) + b(i)` using Vec8f with scalar tail. */
  def add(a: Ptr[Float], b: Ptr[Float], dst: Ptr[Float], n: Int): Unit = {
    var i = 0
    while (i + 8 <= n) {
      gen.functions.simdsn_vec8f_add(a + i, b + i, dst + i)
      i += 8
    }
    while (i < n) {
      dst(i) = a(i) + b(i)
      i += 1
    }
  }

  /** Element-wise `dst(i) = a(i) * b(i) + c(i)` (fma) with scalar tail. */
  def fma(a: Ptr[Float], b: Ptr[Float], c: Ptr[Float], dst: Ptr[Float], n: Int): Unit = {
    var i = 0
    while (i + 8 <= n) {
      gen.functions.simdsn_vec8f_fma(a + i, b + i, c + i, dst + i)
      i += 8
    }
    while (i < n) {
      dst(i) = Math.fma(a(i).toDouble, b(i).toDouble, c(i).toDouble).toFloat
      i += 1
    }
  }
}
