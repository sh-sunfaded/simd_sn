/* SPDX-License-Identifier: LGPL-3.0-only */
package simd

import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*

/** Vec8f: opaque type wrapping a 32-byte aligned pointer to 8 floats.
  *
  * The ABI is pointer-based (ADR-012). All operations are inline-expanded
  * at compile time to calls into the sn-bindgen-generated `@extern` C wrapper.
  */
opaque type Vec8f = Ptr[Float]

object Vec8f {

  /** Allocate a 32-byte aligned buffer of 8 floats in the current Zone. */
  inline def alloc(using Zone): Vec8f =
    val bytes = (8 * 4).toUSize.asInstanceOf[gen.common.aliases.size_t]
    val align = 32.toUSize.asInstanceOf[gen.common.aliases.size_t]
    gen.common.functions.simdsn_alloc_aligned(bytes, align).asInstanceOf[Vec8f]

  /** Broadcast a scalar to all 8 lanes. */
  inline def fill(x: Float)(using Zone): Vec8f =
    val v = alloc
    gen.functions.simdsn_vec8f_fill(x, v)
    v

  /** Load 8 floats from an unaligned memory location (default per ADR-018). */
  inline def load(src: Ptr[Float])(using Zone): Vec8f =
    val v = alloc
    gen.functions.simdsn_vec8f_loadu(src, v)
    v

  /** Load 8 floats from a 32-byte aligned memory location. */
  inline def loadAligned(src: Ptr[Float])(using Zone): Vec8f =
    val v = alloc
    gen.functions.simdsn_vec8f_load(src, v)
    v

  /** Create a Vec8f from exactly 8 scalar values. */
  inline def apply(
      f0: Float, f1: Float, f2: Float, f3: Float,
      f4: Float, f5: Float, f6: Float, f7: Float
  )(using Zone): Vec8f =
    val v = alloc
    v(0) = f0; v(1) = f1; v(2) = f2; v(3) = f3
    v(4) = f4; v(5) = f5; v(6) = f6; v(7) = f7
    v

  extension (v: Vec8f) {
    /** Raw pointer access (escape hatch). */
    inline def ptr: Ptr[Float] = v

    /** Write to an unaligned memory location (default per ADR-018). */
    inline def store(dst: Ptr[Float]): Unit =
      gen.functions.simdsn_vec8f_storeu(v, dst)

    /** Write to a 32-byte aligned memory location. */
    inline def storeAligned(dst: Ptr[Float]): Unit =
      gen.functions.simdsn_vec8f_store(v, dst)

    /** Read a single lane (0..7). Useful for testing / assertions. */
    inline def lane(i: Int): Float = v(i)
  }
}
