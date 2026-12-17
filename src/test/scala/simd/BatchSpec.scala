/* SPDX-License-Identifier: LGPL-3.0-only */
package simd

import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*

class BatchSpec extends munit.FunSuite {

  import simd.gen.common.aliases.size_t

  def allocF(n: Int): Ptr[Float] = {
    val bytes = (n * 4).toUSize.asInstanceOf[size_t]
    val align = 32.toUSize.asInstanceOf[size_t]
    simd.gen.common.functions.simdsn_alloc_aligned(bytes, align)
      .asInstanceOf[Ptr[Float]]
  }

  def freeF(p: Ptr[Float]): Unit =
    simd.gen.common.functions.simdsn_free_aligned(p.asInstanceOf[Ptr[Byte]])

  test("Batch.dot exact multiple of 8") {
    val n = 16
    val a = allocF(n)
    val b = allocF(n)
    for i <- 0 until n do { a(i) = (i + 1).toFloat; b(i) = (n - i).toFloat }

    var ref = 0.0f
    for i <- 0 until n do ref += a(i) * b(i)

    val r = Batch.dot(a, b, n)
    assertEquals(r, ref)
    freeF(a); freeF(b)
  }

  test("Batch.dot with tail (n=21)") {
    val n = 21
    val a = allocF(n)
    val b = allocF(n)
    for i <- 0 until n do { a(i) = (i + 1).toFloat; b(i) = (n - i).toFloat }

    var ref = 0.0f
    for i <- 0 until n do ref += a(i) * b(i)

    val r = Batch.dot(a, b, n)
    assertEquals(r, ref)
    freeF(a); freeF(b)
  }

  test("Batch.dot16 exact multiple of 16") {
    val n = 32
    val a = allocF(n)
    val b = allocF(n)
    for i <- 0 until n do { a(i) = (i + 1).toFloat; b(i) = (n - i).toFloat }

    var ref = 0.0f
    for i <- 0 until n do ref += a(i) * b(i)

    val r = Batch.dot16(a, b, n)
    assertEquals(r, ref)
    freeF(a); freeF(b)
  }

  test("Batch.dot16 with tail (n=25)") {
    val n = 25
    val a = allocF(n)
    val b = allocF(n)
    for i <- 0 until n do { a(i) = (i + 1).toFloat; b(i) = (n - i).toFloat }

    var ref = 0.0f
    for i <- 0 until n do ref += a(i) * b(i)

    val r = Batch.dot16(a, b, n)
    assertEquals(r, ref)
    freeF(a); freeF(b)
  }

  test("Batch.add copies element-wise sums") {
    val n = 10
    val a = allocF(n)
    val b = allocF(n)
    val dst = allocF(n)
    for i <- 0 until n do { a(i) = i.toFloat; b(i) = (i * 2).toFloat }

    Batch.add(a, b, dst, n)
    for i <- 0 until n do assertEquals(dst(i), (i + i * 2).toFloat, clue = s"idx $i")
    freeF(a); freeF(b); freeF(dst)
  }

  test("Batch.fma copies element-wise fma with scalar tail") {
    val n = 11
    val a = allocF(n)
    val b = allocF(n)
    val c = allocF(n)
    val dst = allocF(n)
    for i <- 0 until n do {
      a(i) = (i + 1).toFloat
      b(i) = (i + 2).toFloat
      c(i) = (i + 3).toFloat
    }

    Batch.fma(a, b, c, dst, n)
    for i <- 0 until n do {
      val ref = Math.fma(a(i).toDouble, b(i).toDouble, c(i).toDouble).toFloat
      assertEquals(dst(i), ref, clue = s"idx $i")
    }
    freeF(a); freeF(b); freeF(c); freeF(dst)
  }

  // ---- T10: whole-array C kernels (ADR-013 / ADR-015 / ADR-020) ----

  private val Sizes = Seq(0, 1, 7, 8, 9, 15, 16, 31, 32, 33, 63, 64, 65, 100, 1000, 1003, 4096)

  /** Deterministic mixed-sign inputs with cancellation. */
  private def fillMixed(p: Ptr[Float], n: Int, seed: Long, scale: Float): Unit = {
    var s = seed
    var i = 0
    while (i < n) {
      s = s * 6364136223846793005L + 1442695040888963407L
      p(i) = (((s >>> 40).toInt / 16777216.0f) * 2.0f - 1.0f) * scale
      i += 1
    }
  }

  /** The T7 implementation: one Vec8f.dot FFI call per chunk, summed in index order, then the tail. */
  private def dotPerChunkReference(a: Ptr[Float], b: Ptr[Float], n: Int): Float = {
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

  private def bits(x: Float): Int = java.lang.Float.floatToRawIntBits(x)

  test("Batch.dot is bit-identical to the per-chunk Vec8f.dot sum, and within the ADR-020 bound") {
    for n <- Sizes do {
      val a = allocF(n); val b = allocF(n)
      fillMixed(a, n, 1L + n, 100.0f)
      fillMixed(b, n, 7L + n, 1.0f)
      val got = Batch.dot(a, b, n)
      assertEquals(bits(got), bits(dotPerChunkReference(a, b, n)), clue = s"n=$n")
      var exact = 0.0
      var sumAbs = 0.0
      for i <- 0 until n do {
        val p = a(i).toDouble * b(i).toDouble
        exact += p
        sumAbs += Math.abs(p)
      }
      val bound = (n / 16.0 + 5.0) * Math.pow(2.0, -24) * sumAbs
      assert(Math.abs(got.toDouble - exact) <= bound, s"n=$n err=${Math.abs(got.toDouble - exact)} bound=$bound")
      freeF(a); freeF(b)
    }
  }

  test("Batch.dot of n = 0 is 0") {
    val a = allocF(8); val b = allocF(8)
    assertEquals(Batch.dot(a, b, 0), 0.0f)
    freeF(a); freeF(b)
  }

  test("Batch.add is bit-exact with the scalar reference for all tails") {
    for n <- Sizes do {
      val a = allocF(n); val b = allocF(n); val dst = allocF(n)
      fillMixed(a, n, 3L + n, 100.0f)
      fillMixed(b, n, 5L + n, 1.0f)
      Batch.add(a, b, dst, n)
      for i <- 0 until n do assertEquals(bits(dst(i)), bits(a(i) + b(i)), clue = s"n=$n i=$i")
      freeF(a); freeF(b); freeF(dst)
    }
  }

  test("Batch.fma is bit-exact with a single-rounding fma in every element, tail included") {
    for n <- Sizes do {
      val a = allocF(n); val b = allocF(n); val c = allocF(n); val dst = allocF(n)
      fillMixed(a, n, 11L + n, 100.0f)
      fillMixed(b, n, 13L + n, 1.0f)
      fillMixed(c, n, 17L + n, 10.0f)
      Batch.fma(a, b, c, dst, n)
      for i <- 0 until n do
        assertEquals(bits(dst(i)), bits(Math.fma(a(i), b(i), c(i))), clue = s"n=$n i=$i")
      freeF(a); freeF(b); freeF(c); freeF(dst)
    }
  }

  test("Batch.fma tail matches Vec8f.fma lane results (SPEC §4 gap closed)") {
    // The tail used to go through a double fma narrowed to float. Compare the 7-element tail of an
    // n = 8k+7 call with the lanes of a Vec8f.fma over the same data.
    val n = 8 * 512 + 7
    val a = allocF(n + 1); val b = allocF(n + 1); val c = allocF(n + 1)
    val dst = allocF(n + 1); val ref = allocF(n + 1)
    fillMixed(a, n + 1, 21L, 100.0f)
    fillMixed(b, n + 1, 23L, 1.0f)
    fillMixed(c, n + 1, 29L, 10.0f)
    Batch.fma(a, b, c, dst, n)
    var i = 0
    while (i < n + 1) { gen.functions.simdsn_vec8f_fma(a + i, b + i, c + i, ref + i); i += 8 }
    for j <- 0 until n do assertEquals(bits(dst(j)), bits(ref(j)), clue = s"i=$j")
    freeF(a); freeF(b); freeF(c); freeF(dst); freeF(ref)
  }

  test("Batch.fma single-rounding regression: the T8 double-rounding case (SPEC §4)") {
    // a = 0x1.3508aap+0, b = 0x1.2cb1fap+0, c = 0x1.9cdf8cp+8. The exact a*b+c rounds to 0x43cf2545 in
    // one step; going through a double and narrowing gave 0x43cf2544.
    val a = allocF(1); val b = allocF(1); val c = allocF(1); val dst = allocF(1)
    a(0) = java.lang.Float.intBitsToFloat(0x3f9a8455)
    b(0) = java.lang.Float.intBitsToFloat(0x3f9658fd)
    c(0) = java.lang.Float.intBitsToFloat(0x43ce6fc6)
    Batch.fma(a, b, c, dst, 1) // n = 1: the whole call is the scalar tail
    assertEquals(bits(dst(0)), 0x43cf2545)
    freeF(a); freeF(b); freeF(c); freeF(dst)
  }
}
