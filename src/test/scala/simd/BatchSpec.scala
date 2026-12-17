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
}
