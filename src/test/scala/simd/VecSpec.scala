/* SPDX-License-Identifier: LGPL-3.0-only */
package simd

import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*

/** T4 verification: DSL (Vec8f opaque type + inline extensions)
  * exercises the same contracts as BindingsSpec, but through the
  * user-facing layer.
  */
class VecSpec extends munit.FunSuite {

  import simd.Vec8f
  import simd.VecOps.*
  import simd.gen.common.aliases.size_t

  test("alloc returns 32-byte aligned pointer") {
    Zone {
      val v = Vec8f.alloc
      assertEquals(v.ptr.toLong % 32L, 0L)
    }
  }

  test("fill produces expected values") {
    Zone {
      val v = Vec8f.fill(3.5f)
      for i <- 0 until 8 do assertEquals(v.lane(i), 3.5f, clue = s"lane $i")
    }
  }

  test("construct from scalars") {
    Zone {
      val v = Vec8f(1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f)
      for i <- 0 until 8 do assertEquals(v.lane(i), (i + 1).toFloat, clue = s"lane $i")
    }
  }

  test("add is bit-exact against scalar reference") {
    Zone {
      val a = Vec8f(1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f)
      val b = Vec8f(8.0f, 7.0f, 6.0f, 5.0f, 4.0f, 3.0f, 2.0f, 1.0f)
      val out = a + b
      for i <- 0 until 8 do
        assertEquals(out.lane(i), ((i + 1) + (8 - i)).toFloat, clue = s"lane $i")
    }
  }

  test("sub and mul are bit-exact against scalar reference") {
    Zone {
      val a = Vec8f(1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f)
      val b = Vec8f(8.0f, 7.0f, 6.0f, 5.0f, 4.0f, 3.0f, 2.0f, 1.0f)
      val s = a - b
      val m = a * b
      for i <- 0 until 8 do {
        assertEquals(s.lane(i), ((i + 1) - (8 - i)).toFloat, clue = s"sub lane $i")
        assertEquals(m.lane(i), ((i + 1) * (8 - i)).toFloat, clue = s"mul lane $i")
      }
    }
  }

  test("fma is bit-exact against fmaf scalar reference") {
    Zone {
      val a = Vec8f(1.5f, -2.0f, 3.25f, -4.0f, 0.5f, -0.25f, 1.0f, -1.0f)
      val b = Vec8f(2.0f, 3.0f, -1.5f, 2.5f, 4.0f, 8.0f, 0.125f, 0.5f)
      val c = Vec8f(0.5f, -1.0f, 2.0f, -3.0f, 1.5f, -2.5f, 3.0f, -4.0f)
      val r = a.fma(b, c)
      for i <- 0 until 8 do {
        val ref = Math.fma(a.lane(i).toDouble, b.lane(i).toDouble, c.lane(i).toDouble).toFloat
        assertEquals(r.lane(i), ref, clue = s"fma lane $i")
      }
    }
  }

  test("dot matches fixed reduction tree with cancellation-prone inputs") {
    Zone {
      val a = Vec8f(1.0f, -2.0f, 3.0f, -4.0f, 5.0f, -6.0f, 7.0f, -8.0f)
      val b = Vec8f(-8.0f, 7.0f, -6.0f, 5.0f, -4.0f, 3.0f, -2.0f, 1.0f)
      val r = a.dot(b)

      val p = (0 until 8).map(i => a.lane(i) * b.lane(i)).toArray
      val s1_01 = p(0) + p(1)
      val s1_23 = p(2) + p(3)
      val s1_45 = p(4) + p(5)
      val s1_67 = p(6) + p(7)
      val s2_0123 = s1_01 + s1_23
      val s2_4567 = s1_45 + s1_67
      val ref = s2_0123 + s2_4567

      assertEquals(r, ref)
    }
  }

  test("dot with large cancellation-prone inputs") {
    Zone {
      val a = Vec8f(1e12f, -1e12f, 1e12f, -1e12f, 1.0f, -1.0f, 2.0f, -2.0f)
      val b = Vec8f(1.0f, 1.0f, -1.0f, -1.0f, 1e12f, -1e12f, 1e12f, -1e12f)
      val r = a.dot(b)

      val p = (0 until 8).map(i => a.lane(i) * b.lane(i)).toArray
      val t1_01 = p(0) + p(1)
      val t1_23 = p(2) + p(3)
      val t1_45 = p(4) + p(5)
      val t1_67 = p(6) + p(7)
      val t2_0123 = t1_01 + t1_23
      val t2_4567 = t1_45 + t1_67
      val ref = t2_0123 + t2_4567

      assertEquals(r, ref)
    }
  }

  test("loadu / storeu roundtrip on unaligned memory") {
    Zone {
      val raw = simd.gen.common.functions.simdsn_alloc_aligned(
        64.toUSize.asInstanceOf[size_t],
        32.toUSize.asInstanceOf[size_t]
      )
      val unaligned = (raw.asInstanceOf[Ptr[Float]] + 1) // offset by 4 bytes

      val src = Vec8f(1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f)
      src.store(unaligned)

      val dst = Vec8f.load(unaligned)
      for i <- 0 until 8 do assertEquals(dst.lane(i), src.lane(i), clue = s"lane $i")

      simd.gen.common.functions.simdsn_free_aligned(raw)
    }
  }

  test("loadAligned / storeAligned roundtrip on aligned memory") {
    Zone {
      val buf = Vec8f.alloc
      val src = Vec8f(1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f)
      src.storeAligned(buf.ptr)

      val dst = Vec8f.loadAligned(buf.ptr)
      for i <- 0 until 8 do assertEquals(dst.lane(i), src.lane(i), clue = s"lane $i")
    }
  }
}
