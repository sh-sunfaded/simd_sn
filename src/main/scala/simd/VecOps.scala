/* SPDX-License-Identifier: LGPL-3.0-only */
package simd

import scala.scalanative.unsafe.*

/** Arithmetic operations on Vec8f.
  *
  * All element-wise operations are bit-exact against scalar references when
  * compiled with `-ffp-contract=off` (ADR-015). The reduction order of `dot`
  * follows the fixed tree defined in ADR-013.
  */
object VecOps {
  import Vec8f.*

  extension (a: Vec8f) {
    /** Element-wise addition. */
    inline def +(b: Vec8f)(using Zone): Vec8f =
      val out = alloc
      gen.functions.simdsn_vec8f_add(a.ptr, b.ptr, out.ptr)
      out

    /** Element-wise subtraction. */
    inline def -(b: Vec8f)(using Zone): Vec8f =
      val out = alloc
      gen.functions.simdsn_vec8f_sub(a.ptr, b.ptr, out.ptr)
      out

    /** Element-wise multiplication. */
    inline def *(b: Vec8f)(using Zone): Vec8f =
      val out = alloc
      gen.functions.simdsn_vec8f_mul(a.ptr, b.ptr, out.ptr)
      out

    /** Fused multiply-add: `a * b + c` with single rounding (ADR-015). */
    inline def fma(b: Vec8f, cvec: Vec8f)(using Zone): Vec8f =
      val out = alloc
      gen.functions.simdsn_vec8f_fma(a.ptr, b.ptr, cvec.ptr, out.ptr)
      out

    /** Dot product using the fixed reduction tree (ADR-013). */
    inline def dot(b: Vec8f): Float =
      gen.functions.simdsn_vec8f_dot(a.ptr, b.ptr)
  }
}
