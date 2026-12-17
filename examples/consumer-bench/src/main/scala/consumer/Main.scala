/* SPDX-License-Identifier: LGPL-3.0-only */
package consumer

import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*
import simd.*
import simd.VecOps.*

/** Consumer-side benchmark of simd_sn (source dependency, ADR-021).
  *
  * Workloads (each implemented twice in this one binary):
  *
  *   dot   sum_i a_i * b_i  (float result)
  *   fma   dst_i = a_i * b_i + c_i  (single rounding)
  *
  * Implementations:
  *
  *   scalar            plain Scala `while` loop over `Ptr[Float]` (no simd_sn); fma uses `Math.fma`
  *                     (single rounding, so it can be compared bit for bit)
  *   scalar_muladd     fma workload only: `a(i) * b(i) + c(i)` (two roundings, ADR-015: not bit-identical to fma)
  *   scalar_arr        the same loops over `Array[Float]` (idiomatic Scala; unaligned, GC-managed copies of the inputs)
  *   scalar_arr_muladd fma workload, `Array[Float]`, two roundings
  *   (whatever vectorization happens is done by LLVM on the Scala Native output)
  *   batch8   `simd.Batch.dot` / `simd.Batch.fma`
  *   dsl8     `Vec8f` DSL: loadAligned, op, storeAligned, free per 8 lanes (public API as documented)
  *   batch16  `simd.Batch.dot16` (AVX-512, dot only). Reported without any performance claim.
  *
  * Before timing, every implementation is checked against the scalar reference:
  *   - fma: bit-identical, tail included (T10: the C kernel uses fmaf for the n mod 8 tail as well)
  *   - dot: |result - exact| <= (n/16 + 5) * u * sum|a_i b_i|  (ADR-020), exact = double accumulation
  *          (a_i * b_i is exact in double). The scalar loop is checked against the classical n*u bound.
  * A failed check aborts the run (exit 1).
  *
  * Output: CSV on stdout, `op,n,impl,ns_per_call,ns_per_elem,iters_per_sample`;
  * verification lines go to stderr. Each (op, n, impl) is warmed up for 50 ms, then
  * the median of 31 samples (each >= 2 ms) is reported.
  */
object Main {
  private val Samples     = 31
  private val WarmupNs    = 50L * 1000 * 1000
  private val MinSampleNs = 2L * 1000 * 1000
  private val Sizes       = Array(8, 64, 1024, 65536, 1048576)
  private val U           = 1.0 / (1 << 24)

  /** Written on every call so that LLVM cannot hoist loop-invariant reads of the inputs out of the repeat loop. */
  private val Sink = new Array[Float](1)

  // ---------------------------------------------------------------- memory

  private def alignedFloats(n: Int, align: Int = 64): Ptr[Float] = {
    val bytes = (n * 4).toUSize.asInstanceOf[simd.gen.common.aliases.size_t]
    val al    = align.toUSize.asInstanceOf[simd.gen.common.aliases.size_t]
    simd.gen.common.functions.simdsn_alloc_aligned(bytes, al).asInstanceOf[Ptr[Float]]
  }

  private def freeFloats(p: Ptr[Float]): Unit =
    simd.gen.common.functions.simdsn_free_aligned(p.asInstanceOf[Ptr[Byte]])

  /** Positive inputs (used for timing). */
  private def fillPositive(a: Ptr[Float], b: Ptr[Float], c: Ptr[Float], n: Int): Unit = {
    var i = 0
    while (i < n) {
      a(i) = 0.5f + (i % 100) * 0.01f
      b(i) = 1.0f - (i % 37) * 0.03f
      c(i) = (i % 13) * 0.1f - 0.6f
      i += 1
    }
  }

  /** Mixed-sign inputs with cancellation (ADR-020 requires them for verification). */
  private def fillMixed(a: Ptr[Float], b: Ptr[Float], c: Ptr[Float], n: Int): Unit = {
    var s = 12345L
    def next(): Float = {
      s = s * 6364136223846793005L + 1442695040888963407L
      ((s >>> 40).toInt / 16777216.0f) * 2.0f - 1.0f // [-1, 1)
    }
    var i = 0
    while (i < n) {
      a(i) = next() * 100.0f
      b(i) = next()
      c(i) = next() * 10.0f
      i += 1
    }
  }

  // ------------------------------------------------------- scalar (plain Scala)

  private def dotScalar(a: Ptr[Float], b: Ptr[Float], n: Int): Float = {
    var s = 0.0f
    var i = 0
    while (i < n) {
      s += a(i) * b(i)
      i += 1
    }
    s
  }

  private def fmaScalar(a: Ptr[Float], b: Ptr[Float], c: Ptr[Float], dst: Ptr[Float], n: Int): Unit = {
    var i = 0
    while (i < n) {
      dst(i) = Math.fma(a(i), b(i), c(i))
      i += 1
    }
  }

  private def fmaMulAddScalar(a: Ptr[Float], b: Ptr[Float], c: Ptr[Float], dst: Ptr[Float], n: Int): Unit = {
    var i = 0
    while (i < n) {
      dst(i) = a(i) * b(i) + c(i)
      i += 1
    }
  }

  private def dotArr(a: Array[Float], b: Array[Float], n: Int): Float = {
    var s = 0.0f
    var i = 0
    while (i < n) {
      s += a(i) * b(i)
      i += 1
    }
    s
  }

  private def fmaArr(a: Array[Float], b: Array[Float], c: Array[Float], dst: Array[Float], n: Int): Unit = {
    var i = 0
    while (i < n) {
      dst(i) = Math.fma(a(i), b(i), c(i))
      i += 1
    }
  }

  private def fmaMulAddArr(a: Array[Float], b: Array[Float], c: Array[Float], dst: Array[Float], n: Int): Unit = {
    var i = 0
    while (i < n) {
      dst(i) = a(i) * b(i) + c(i)
      i += 1
    }
  }

  private def toArray(p: Ptr[Float], n: Int): Array[Float] = {
    val r = new Array[Float](n)
    var i = 0
    while (i < n) { r(i) = p(i); i += 1 }
    r
  }

  // ------------------------------------------------------------- Vec8f DSL

  private def dotDsl8(a: Ptr[Float], b: Ptr[Float], n: Int): Float = {
    var acc = 0.0f
    Zone {
      var i = 0
      while (i + 8 <= n) {
        val va = Vec8f.loadAligned(a + i)
        val vb = Vec8f.loadAligned(b + i)
        acc = acc + va.dot(vb)
        va.free
        vb.free
        i += 8
      }
    }
    acc
  }

  private def fmaDsl8(a: Ptr[Float], b: Ptr[Float], c: Ptr[Float], dst: Ptr[Float], n: Int): Unit =
    Zone {
      var i = 0
      while (i + 8 <= n) {
        val va = Vec8f.loadAligned(a + i)
        val vb = Vec8f.loadAligned(b + i)
        val vc = Vec8f.loadAligned(c + i)
        val vd = va.fma(vb, vc)
        vd.storeAligned(dst + i)
        va.free
        vb.free
        vc.free
        vd.free
        i += 8
      }
    }

  // --------------------------------------------------------------- timing

  private type Kernel = Int => Unit

  private inline def times(it: Int)(inline body: Unit): Unit = {
    var r = 0
    while (r < it) {
      body
      r += 1
    }
  }

  private def timeIters(k: Kernel, it: Int): Long = {
    val t0 = System.nanoTime()
    k(it)
    System.nanoTime() - t0
  }

  /** (median ns per call, iterations per sample) */
  private def measure(k: Kernel): (Double, Int) = {
    val w0 = System.nanoTime()
    k(1)
    while (System.nanoTime() - w0 < WarmupNs) k(1)
    var it = 1
    while (timeIters(k, it) < MinSampleNs) it *= 2
    val per = new Array[Double](Samples)
    var s = 0
    while (s < Samples) {
      per(s) = timeIters(k, it).toDouble / it
      s += 1
    }
    (per.sorted.apply(Samples / 2), it)
  }

  private def emit(op: String, n: Int, impl: String, ns: Double, it: Int): Unit =
    println(f"$op,$n,$impl,$ns%.4f,${ns / n}%.5f,$it")

  // ----------------------------------------------------------- verification

  private def fail(msg: String): Nothing = {
    System.err.println("VERIFY FAILED: " + msg)
    sys.exit(1)
  }

  private def bits(x: Float): Int = java.lang.Float.floatToRawIntBits(x)

  private def verifyDot(n: Int, mixed: Boolean): Unit = {
    val a = alignedFloats(n); val b = alignedFloats(n); val c = alignedFloats(n)
    if (mixed) fillMixed(a, b, c, n) else fillPositive(a, b, c, n)
    var exact = 0.0
    var sumAbs = 0.0
    var i = 0
    while (i < n) {
      val p = a(i).toDouble * b(i).toDouble // exact: 24 + 24 bits < 53
      exact += p
      sumAbs += Math.abs(p)
      i += 1
    }
    val tolAdr = (n / 16.0 + 5.0) * U * sumAbs // ADR-020
    val tolSeq = n * U * sumAbs                // classical bound for sequential summation
    val kind   = if (mixed) "mixed" else "positive"
    def check(name: String, v: Float, tol: Double): Unit = {
      val err = Math.abs(v.toDouble - exact)
      System.err.println(f"verify dot $kind%-8s n=$n%8d $name%-8s err/tol=${if (tol > 0) err / tol else 0.0}%.4f")
      if (err > tol) fail(s"dot $kind n=$n $name err=$err tol=$tol")
    }
    check("scalar", dotScalar(a, b, n), tolSeq)
    check("scalar_arr", dotArr(toArray(a, n), toArray(b, n), n), tolSeq)
    check("batch8", Batch.dot(a, b, n), tolAdr)
    if (n % 8 == 0) check("dsl8", dotDsl8(a, b, n), tolAdr)
    if (n % 16 == 0) check("batch16", Batch.dot16(a, b, n), tolAdr)
    freeFloats(a); freeFloats(b); freeFloats(c)
  }

  private def verifyFma(n: Int, mixed: Boolean): Unit = {
    val a = alignedFloats(n); val b = alignedFloats(n); val c = alignedFloats(n)
    val ref = alignedFloats(n); val out = alignedFloats(n)
    if (mixed) fillMixed(a, b, c, n) else fillPositive(a, b, c, n)
    fmaScalar(a, b, c, ref, n)
    val kind = if (mixed) "mixed" else "positive"
    def compare(name: String, upTo: Int): Int = {
      var bad = 0
      var i = 0
      while (i < upTo) {
        if (bits(out(i)) != bits(ref(i))) bad += 1
        i += 1
      }
      bad
    }
    var i = 0
    while (i < n) { out(i) = 0.0f; i += 1 }
    Batch.fma(a, b, c, out, n)
    val bBad = compare("batch8", n)
    System.err.println(s"verify fma $kind n=$n batch8 mismatches=$bBad")
    if (bBad != 0) fail(s"fma $kind n=$n batch8 mismatches=$bBad")
    if (n % 8 == 0) {
      i = 0
      while (i < n) { out(i) = 0.0f; i += 1 }
      fmaDsl8(a, b, c, out, n)
      val dBad = compare("dsl8", n)
      System.err.println(s"verify fma $kind n=$n dsl8   mismatches=$dBad")
      if (dBad != 0) fail(s"fma $kind n=$n dsl8 mismatches=$dBad")
    }
    // Two-rounding variants: not bit-identical by design (ADR-015). Hard check: error vs the exact value
    // within 2 u (|ab| + |c|). Also report how many elements differ from the fma result.
    def checkMulAdd(name: String, get: Int => Float): Unit = {
      var diff = 0
      var worst = 0.0
      var j = 0
      while (j < n) {
        val exact = a(j).toDouble * b(j).toDouble + c(j).toDouble
        val tol = 2.0 * U * (Math.abs(a(j).toDouble * b(j).toDouble) + Math.abs(c(j).toDouble))
        val err = Math.abs(get(j).toDouble - exact)
        if (tol > 0) worst = Math.max(worst, err / tol)
        if (bits(get(j)) != bits(ref(j))) diff += 1
        j += 1
      }
      System.err.println(f"verify fma $kind%-8s n=$n%8d $name%-17s differs-from-fma=$diff (${100.0 * diff / n}%.2f%%) worst err/tol=$worst%.3f")
      if (worst > 1.0) fail(s"fma $kind n=$n $name worst err/tol=$worst")
    }
    fmaMulAddScalar(a, b, c, out, n)
    checkMulAdd("scalar_muladd", j => out(j))
    val aa = toArray(a, n); val ba = toArray(b, n); val ca = toArray(c, n); val da = new Array[Float](n)
    // Array[Float] with Math.fma must match the Ptr reference bit for bit.
    fmaArr(aa, ba, ca, da, n)
    var arrBad = 0
    var k = 0
    while (k < n) { if (bits(da(k)) != bits(ref(k))) arrBad += 1; k += 1 }
    System.err.println(s"verify fma $kind n=$n scalar_arr mismatches=$arrBad")
    if (arrBad != 0) fail(s"fma $kind n=$n scalar_arr mismatches=$arrBad")
    fmaMulAddArr(aa, ba, ca, da, n)
    checkMulAdd("scalar_arr_muladd", j => da(j))
    freeFloats(a); freeFloats(b); freeFloats(c); freeFloats(ref); freeFloats(out)
  }

  /** The n mod 8 tail of Batch.fma must be bit-identical too (single rounding in the tail, T10). */
  private def verifyFmaTail(): Unit = {
    val n = 8 * 4096 + 7
    val a = alignedFloats(n); val b = alignedFloats(n); val c = alignedFloats(n)
    val ref = alignedFloats(n); val out = alignedFloats(n)
    fillMixed(a, b, c, n)
    fmaScalar(a, b, c, ref, n)
    Batch.fma(a, b, c, out, n)
    var bad = 0
    var i = 0
    while (i < n) { if (bits(out(i)) != bits(ref(i))) bad += 1; i += 1 }
    var badTail = 0
    i = n - 7
    while (i < n) { if (bits(out(i)) != bits(ref(i))) badTail += 1; i += 1 }
    System.err.println(s"verify fma tail n=$n batch8 mismatches=$bad (in the 7-element tail: $badTail)")
    if (bad != 0) fail(s"fma tail n=$n batch8 mismatches=$bad")
    freeFloats(a); freeFloats(b); freeFloats(c); freeFloats(ref); freeFloats(out)
  }

  // ------------------------------------------------------------------ main

  def main(args: Array[String]): Unit = {
    // Verification first. n = 21 and 1003 exercise tails for dot (all must pass).
    val vsizes = Sizes ++ Array(21, 1003)
    for (n <- vsizes; mixed <- Seq(false, true)) verifyDot(n, mixed)
    for (n <- Sizes; mixed <- Seq(false, true)) verifyFma(n, mixed)
    verifyFmaTail()
    System.err.println("verification: OK")

    println("op,n,impl,ns_per_call,ns_per_elem,iters_per_sample")
    for (n <- Sizes) {
      val a = alignedFloats(n); val b = alignedFloats(n); val c = alignedFloats(n)
      val dst = alignedFloats(n)
      fillPositive(a, b, c, n)
      var i = 0
      while (i < n) { dst(i) = 0.0f; i += 1 }

      val aa = toArray(a, n); val ba = toArray(b, n); val ca = toArray(c, n); val da = new Array[Float](n)

      val dotImpls = Seq[(String, Int, Kernel)](
        ("scalar", 1, (it: Int) => times(it) { Sink(0) = dotScalar(a, b, n) }),
        ("scalar_arr", 1, (it: Int) => times(it) { Sink(0) = dotArr(aa, ba, n) }),
        ("batch8", 1, (it: Int) => times(it) { Sink(0) = Batch.dot(a, b, n) }),
        ("dsl8", 8, (it: Int) => times(it) { Sink(0) = dotDsl8(a, b, n) }),
        ("batch16", 16, (it: Int) => times(it) { Sink(0) = Batch.dot16(a, b, n) })
      )
      for ((name, minN, k) <- dotImpls if n >= minN) {
        val (ns, it) = measure(k)
        emit("dot", n, name, ns, it)
      }

      val fmaImpls = Seq[(String, Int, Kernel)](
        ("scalar", 1, (it: Int) => times(it) { fmaScalar(a, b, c, dst, n) }),
        ("scalar_muladd", 1, (it: Int) => times(it) { fmaMulAddScalar(a, b, c, dst, n) }),
        ("scalar_arr", 1, (it: Int) => times(it) { fmaArr(aa, ba, ca, da, n) }),
        ("scalar_arr_muladd", 1, (it: Int) => times(it) { fmaMulAddArr(aa, ba, ca, da, n) }),
        ("batch8", 1, (it: Int) => times(it) { Batch.fma(a, b, c, dst, n) }),
        ("dsl8", 8, (it: Int) => times(it) { fmaDsl8(a, b, c, dst, n) })
      )
      for ((name, minN, k) <- fmaImpls if n >= minN) {
        val (ns, it) = measure(k)
        emit("fma", n, name, ns, it)
      }

      freeFloats(a); freeFloats(b); freeFloats(c); freeFloats(dst)
    }
  }
}
