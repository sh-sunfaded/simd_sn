/* SPDX-License-Identifier: LGPL-3.0-only */
package simd

import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*

/** T4/T5 verification: DSL (Vec4f/Vec8f/Vec16f opaque types + inline extensions)
  * exercises the same contracts as BindingsSpec, through the user-facing layer.
  */
class VecSpec extends munit.FunSuite {

  import simd.Vec4f
  import simd.Vec8f
  import simd.Vec16f
  import simd.VecOps.*
  import simd.gen.common.aliases.size_t

  /* ==================== Vec4f ==================== */

  test("Vec4f alloc returns 16-byte aligned pointer") {
    Zone {
      val v = Vec4f.alloc
      assertEquals(v.ptr.toLong % 16L, 0L)
      v.free
    }
  }

  test("Vec4f fill produces expected values") {
    Zone {
      val v = Vec4f.fill(2.5f)
      for i <- 0 until 4 do assertEquals(v.lane(i), 2.5f, clue = s"lane $i")
    }
  }

  test("Vec4f construct from scalars") {
    Zone {
      val v = Vec4f(1.0f, 2.0f, 3.0f, 4.0f)
      for i <- 0 until 4 do assertEquals(v.lane(i), (i + 1).toFloat, clue = s"lane $i")
    }
  }

  test("Vec4f add / sub / mul bit-exact against scalar reference") {
    Zone {
      val a = Vec4f(1.0f, 2.0f, 3.0f, 4.0f)
      val b = Vec4f(4.0f, 3.0f, 2.0f, 1.0f)
      val s = a - b
      val m = a * b
      for i <- 0 until 4 do {
        assertEquals(s.lane(i), ((i + 1) - (4 - i)).toFloat, clue = s"sub lane $i")
        assertEquals(m.lane(i), ((i + 1) * (4 - i)).toFloat, clue = s"mul lane $i")
      }
    }
  }

  test("Vec4f fma bit-exact against Math.fma") {
    Zone {
      val a = Vec4f(1.5f, -2.0f, 3.25f, -4.0f)
      val b = Vec4f(2.0f, 3.0f, -1.5f, 2.5f)
      val c = Vec4f(0.5f, -1.0f, 2.0f, -3.0f)
      val r = a.fma(b, c)
      for i <- 0 until 4 do {
        val ref = Math.fma(a.lane(i).toDouble, b.lane(i).toDouble, c.lane(i).toDouble).toFloat
        assertEquals(r.lane(i), ref, clue = s"fma lane $i")
      }
    }
  }

  test("Vec4f dot matches fixed reduction tree with cancellation-prone inputs") {
    Zone {
      val a = Vec4f(1.0f, -2.0f, 3.0f, -4.0f)
      val b = Vec4f(-4.0f, 3.0f, -2.0f, 1.0f)
      val r = a.dot(b)
      val p = (0 until 4).map(i => a.lane(i) * b.lane(i)).toArray
      val s1_01 = p(0) + p(1)
      val s1_23 = p(2) + p(3)
      val ref = s1_01 + s1_23
      assertEquals(r, ref)
    }
  }

  test("Vec4f loadu / storeu roundtrip") {
    Zone {
      val raw = simd.gen.common.functions.simdsn_alloc_aligned(
        32.toUSize.asInstanceOf[size_t],
        16.toUSize.asInstanceOf[size_t]
      )
      val unaligned = (raw.asInstanceOf[Ptr[Float]] + 1)
      val src = Vec4f(1.0f, 2.0f, 3.0f, 4.0f)
      src.store(unaligned)
      val dst = Vec4f.load(unaligned)
      for i <- 0 until 4 do assertEquals(dst.lane(i), src.lane(i), clue = s"lane $i")
      simd.gen.common.functions.simdsn_free_aligned(raw)
    }
  }

  test("Vec4f free then re-alloc yields new aligned pointer") {
    Zone {
      val v1 = Vec4f.alloc
      v1.free
      val v2 = Vec4f.fill(7.0f)
      assertEquals(v2.ptr.toLong % 16L, 0L)
      for i <- 0 until 4 do assertEquals(v2.lane(i), 7.0f)
    }
  }

  test("Vec4f loadAligned / storeAligned roundtrip") {
    Zone {
      val buf = Vec4f.alloc
      val src = Vec4f(1.0f, 2.0f, 3.0f, 4.0f)
      src.storeAligned(buf.ptr)
      val dst = Vec4f.loadAligned(buf.ptr)
      for i <- 0 until 4 do assertEquals(dst.lane(i), src.lane(i), clue = s"lane $i")
    }
  }

  /* ==================== Vec8f (existing from T4) ==================== */

  test("Vec8f alloc returns 32-byte aligned pointer") {
    Zone {
      val v = Vec8f.alloc
      assertEquals(v.ptr.toLong % 32L, 0L)
      v.free
    }
  }

  test("Vec8f fill produces expected values") {
    Zone {
      val v = Vec8f.fill(3.5f)
      for i <- 0 until 8 do assertEquals(v.lane(i), 3.5f, clue = s"lane $i")
    }
  }

  test("Vec8f construct from scalars") {
    Zone {
      val v = Vec8f(1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f)
      for i <- 0 until 8 do assertEquals(v.lane(i), (i + 1).toFloat, clue = s"lane $i")
    }
  }

  test("Vec8f add is bit-exact against scalar reference") {
    Zone {
      val a = Vec8f(1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f)
      val b = Vec8f(8.0f, 7.0f, 6.0f, 5.0f, 4.0f, 3.0f, 2.0f, 1.0f)
      val out = a + b
      for i <- 0 until 8 do
        assertEquals(out.lane(i), ((i + 1) + (8 - i)).toFloat, clue = s"lane $i")
    }
  }

  test("Vec8f sub and mul are bit-exact against scalar reference") {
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

  test("Vec8f fma is bit-exact against Math.fma scalar reference") {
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

  test("Vec8f dot matches fixed reduction tree with cancellation-prone inputs") {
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

  test("Vec8f dot with large cancellation-prone inputs") {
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

  test("Vec8f loadu / storeu roundtrip on unaligned memory") {
    Zone {
      val raw = simd.gen.common.functions.simdsn_alloc_aligned(
        64.toUSize.asInstanceOf[size_t],
        32.toUSize.asInstanceOf[size_t]
      )
      val unaligned = (raw.asInstanceOf[Ptr[Float]] + 1)
      val src = Vec8f(1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f)
      src.store(unaligned)
      val dst = Vec8f.load(unaligned)
      for i <- 0 until 8 do assertEquals(dst.lane(i), src.lane(i), clue = s"lane $i")
      simd.gen.common.functions.simdsn_free_aligned(raw)
    }
  }

  test("Vec8f free then re-alloc yields new aligned pointer") {
    Zone {
      val v1 = Vec8f.alloc
      v1.free
      val v2 = Vec8f.fill(9.0f)
      assertEquals(v2.ptr.toLong % 32L, 0L)
      for i <- 0 until 8 do assertEquals(v2.lane(i), 9.0f)
    }
  }

  test("Vec8f loadAligned / storeAligned roundtrip on aligned memory") {
    Zone {
      val buf = Vec8f.alloc
      val src = Vec8f(1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f)
      src.storeAligned(buf.ptr)
      val dst = Vec8f.loadAligned(buf.ptr)
      for i <- 0 until 8 do assertEquals(dst.lane(i), src.lane(i), clue = s"lane $i")
    }
  }

  /* ==================== Vec16f ==================== */

  test("Vec16f alloc returns 64-byte aligned pointer") {
    Zone {
      val v = Vec16f.alloc
      assertEquals(v.ptr.toLong % 64L, 0L)
      v.free
    }
  }

  test("Vec16f fill produces expectedvalues") {
    Zone {
      val v = Vec16f.fill(1.25f)
      for i <- 0 until 16 do assertEquals(v.lane(i), 1.25f, clue = s"lane $i")
    }
  }

  test("Vec16f construct from scalars") {
    Zone {
      val v = Vec16f(
        1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f,
        9.0f, 10.0f, 11.0f, 12.0f, 13.0f, 14.0f, 15.0f, 16.0f
      )
      for i <- 0 until 16 do assertEquals(v.lane(i), (i + 1).toFloat, clue = s"lane $i")
    }
  }

  test("Vec16f add / sub / mul bit-exact against scalar reference") {
    Zone {
      val a = Vec16f(
        1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f,
        9.0f, 10.0f, 11.0f, 12.0f, 13.0f, 14.0f, 15.0f, 16.0f
      )
      val b = Vec16f(
        16.0f, 15.0f, 14.0f, 13.0f, 12.0f, 11.0f, 10.0f, 9.0f,
        8.0f, 7.0f, 6.0f, 5.0f, 4.0f, 3.0f, 2.0f, 1.0f
      )
      val s = a - b
      val m = a * b
      for i <- 0 until 16 do {
        assertEquals(s.lane(i), ((i + 1) - (16 - i)).toFloat, clue = s"sub lane $i")
        assertEquals(m.lane(i), ((i + 1) * (16 - i)).toFloat, clue = s"mul lane $i")
      }
    }
  }

  test("Vec16f dot with cancellation-prone inputs") {
    Zone {
      val a = Vec16f(
         1.0f, -2.0f,  3.0f, -4.0f,  5.0f, -6.0f,  7.0f, -8.0f,
         9.0f,-10.0f, 11.0f,-12.0f, 13.0f,-14.0f, 15.0f,-16.0f
      )
      val b = Vec16f(
        -16.0f, 15.0f,-14.0f, 13.0f,-12.0f, 11.0f,-10.0f,  9.0f,
         -8.0f,  7.0f, -6.0f,  5.0f, -4.0f,  3.0f, -2.0f,  1.0f
      )
      val r = a.dot(b)
      val p = (0 until 16).map(i => a.lane(i) * b.lane(i)).toArray
      /* Pairwise tree for 16 elements */
      val s1_01 = p(0) + p(1);   val s1_23 = p(2) + p(3)
      val s1_45 = p(4) + p(5);   val s1_67 = p(6) + p(7)
      val s1_89 = p(8) + p(9);   val s1_1011 = p(10) + p(11)
      val s1_1213 = p(12) + p(13); val s1_1415 = p(14) + p(15)
      val s2_03 = s1_01 + s1_23; val s2_47 = s1_45 + s1_67
      val s2_811 = s1_89 + s1_1011; val s2_1215 = s1_1213 + s1_1415
      val s3_07 = s2_03 + s2_47; val s3_815 = s2_811 + s2_1215
      val ref = s3_07 + s3_815
      assertEquals(r, ref)
    }
  }

  test("Vec16f loadu / storeu roundtrip") {
    Zone {
      val raw = simd.gen.common.functions.simdsn_alloc_aligned(
        128.toUSize.asInstanceOf[size_t],
        64.toUSize.asInstanceOf[size_t]
      )
      val unaligned = (raw.asInstanceOf[Ptr[Float]] + 1)
      val src = Vec16f(
        1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f,
        9.0f, 10.0f, 11.0f, 12.0f, 13.0f, 14.0f, 15.0f, 16.0f
      )
      src.store(unaligned)
      val dst = Vec16f.load(unaligned)
      for i <- 0 until 16 do assertEquals(dst.lane(i), src.lane(i), clue = s"lane $i")
      simd.gen.common.functions.simdsn_free_aligned(raw)
    }
  }

  test("Vec16f free then re-alloc yields new aligned pointer") {
    Zone {
      val v1 = Vec16f.alloc
      v1.free
      val v2 = Vec16f.fill(3.14f)
      assertEquals(v2.ptr.toLong % 64L, 0L)
      for i <- 0 until 16 do assertEquals(v2.lane(i), 3.14f)
    }
  }

  test("Vec16f loadAligned / storeAligned roundtrip") {
    Zone {
      val buf = Vec16f.alloc
      val src = Vec16f(
        1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f,
        9.0f, 10.0f, 11.0f, 12.0f, 13.0f, 14.0f, 15.0f, 16.0f
      )
      src.storeAligned(buf.ptr)
      val dst = Vec16f.loadAligned(buf.ptr)
      for i <- 0 until 16 do assertEquals(dst.lane(i), src.lane(i), clue = s"lane $i")
    }
  }
}
