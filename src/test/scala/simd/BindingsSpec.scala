package simd

import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*

class BindingsSpec extends munit.FunSuite {

  import simd.gen.common.aliases.size_t

  def allocF(n: Int): Ptr[Float] = {
    val bytes = (n * 4).toUSize.asInstanceOf[size_t]
    val align = 32.toUSize.asInstanceOf[size_t]
    simd.gen.common.functions.simdsn_alloc_aligned(bytes, align)
      .asInstanceOf[Ptr[Float]]
  }

  def freeF(p: Ptr[Float]): Unit =
    simd.gen.common.functions.simdsn_free_aligned(p.asInstanceOf[Ptr[Byte]])

  test("alloc_aligned returns 32-byte aligned pointer") {
    val p = allocF(8)
    assert(p != null)
    val addr = p.toLong
    assertEquals(addr % 32L, 0L)
    freeF(p)
  }

  test("fill produces expected values") {
    val p = allocF(8)
    simd.gen.functions.simdsn_vec8f_fill(3.5f, p)
    for (i <- 0 until 8) assertEquals(p(i), 3.5f)
    freeF(p)
  }

  test("add is bit-exact against scalar reference") {
    val a = allocF(8)
    val b = allocF(8)
    val out = allocF(8)
    for (i <- 0 until 8) {
      a(i) = (i + 1).toFloat
      b(i) = (8 - i).toFloat
    }
    simd.gen.functions.simdsn_vec8f_add(a, b, out)
    for (i <- 0 until 8) {
      val expected = ((i + 1) + (8 - i)).toFloat
      assertEquals(out(i), expected, clue = s"lane $i")
    }
    freeF(a); freeF(b); freeF(out)
  }

  test("dot matches fixed reduction tree and cancellation-prone inputs") {
    val a = allocF(8)
    val b = allocF(8)

    // Cancellation-prone set 1 (alternating signs)
    val arrA = Array(1.0f, -2.0f, 3.0f, -4.0f, 5.0f, -6.0f, 7.0f, -8.0f)
    val arrB = Array(-8.0f, 7.0f, -6.0f, 5.0f, -4.0f, 3.0f, -2.0f, 1.0f)
    for (i <- 0 until 8) { a(i) = arrA(i); b(i) = arrB(i) }

    val r = simd.gen.functions.simdsn_vec8f_dot(a, b)

    // Fixed reduction tree reference (same as ADR-013)
    val p = (0 until 8).map(i => arrA(i) * arrB(i)).toArray
    val s1_01 = p(0) + p(1)
    val s1_23 = p(2) + p(3)
    val s1_45 = p(4) + p(5)
    val s1_67 = p(6) + p(7)
    val s2_0123 = s1_01 + s1_23
    val s2_4567 = s1_45 + s1_67
    val ref = s2_0123 + s2_4567

    assertEquals(r, ref)

    // Cancellation-prone set 2 (large alternating values)
    val a2 = allocF(8)
    val b2 = allocF(8)
    val arrA2 = Array(1e12f, -1e12f, 1e12f, -1e12f, 1.0f, -1.0f, 2.0f, -2.0f)
    val arrB2 = Array(1.0f, 1.0f, -1.0f, -1.0f, 1e12f, -1e12f, 1e12f, -1e12f)
    for (i <- 0 until 8) { a2(i) = arrA2(i); b2(i) = arrB2(i) }

    val r2 = simd.gen.functions.simdsn_vec8f_dot(a2, b2)
    val p2 = (0 until 8).map(i => arrA2(i) * arrB2(i)).toArray
    val t1_01 = p2(0) + p2(1)
    val t1_23 = p2(2) + p2(3)
    val t1_45 = p2(4) + p2(5)
    val t1_67 = p2(6) + p2(7)
    val t2_0123 = t1_01 + t1_23
    val t2_4567 = t1_45 + t1_67
    val ref2 = t2_0123 + t2_4567

    assertEquals(r2, ref2)

    freeF(a); freeF(b); freeF(a2); freeF(b2)
  }

  test("loadu / storeu roundtrip on unaligned memory") {
    // Allocate a raw buffer with offset to create unaligned float pointer
    val raw = simd.gen.common.functions.simdsn_alloc_aligned(
      64.toUSize.asInstanceOf[size_t],
      32.toUSize.asInstanceOf[size_t]
    )
    val unaligned = (raw.asInstanceOf[Ptr[Float]] + 1) // offset by 4 bytes (1 float)

    val src = allocF(8)
    val dst = allocF(8)
    for (i <- 0 until 8) src(i) = (i + 1).toFloat

    // storeu: src aligned, dst unaligned
    simd.gen.functions.simdsn_vec8f_storeu(src, unaligned)
    // loadu:  src unaligned, dst aligned
    simd.gen.functions.simdsn_vec8f_loadu(unaligned, dst)

    for (i <- 0 until 8) assertEquals(dst(i), src(i))

    freeF(src); freeF(dst); freeF(raw.asInstanceOf[Ptr[Float]])
  }

}
