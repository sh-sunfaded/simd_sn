/* SPDX-License-Identifier: LGPL-3.0-only */
package simd.bench

import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*
import simd.*
import simd.VecOps.*

/** Level 1: scalar reference kernels, implemented in simd_bench_ref.c. */
@extern
object RefKernels {
  def simdbench_ref_add(a: Ptr[Float], b: Ptr[Float], dst: Ptr[Float], n: Int): Unit = extern
  def simdbench_ref_add_novec(a: Ptr[Float], b: Ptr[Float], dst: Ptr[Float], n: Int): Unit = extern
  def simdbench_ref_fma(a: Ptr[Float], b: Ptr[Float], c: Ptr[Float], dst: Ptr[Float], n: Int): Unit = extern
  def simdbench_ref_fma_novec(a: Ptr[Float], b: Ptr[Float], c: Ptr[Float], dst: Ptr[Float], n: Int): Unit = extern
  def simdbench_ref_dot(a: Ptr[Float], b: Ptr[Float], n: Int): Float = extern
}

/** T7 benchmark (ADR-021). One binary, one nativeConfig, three levels:
  *
  *   scalar      level 1: C loop, clang auto-vectorized (simd_bench_ref.c)
  *   scalar_novec        same loop with vectorization disabled (context only)
  *   dsl8 / dsl16        level 2: per-Vec DSL. Each Vec is loaded, operated on
  *                       and freed by its own @extern call (the 2a configuration,
  *                       including the aligned allocation the public API performs)
  *   batch8 / batch16    level 3: simd.Batch (add / fma / dot / dot16)
  *
  * Before timing, every level is checked against the scalar reference:
  * add and fma must match bit for bit; dot must stay within the bound
  * n * u * sum|a_i b_i| (u = 2^-24, the same order as ADR-020). A failed
  * check aborts the run.
  *
  * Output: CSV on stdout (op,n,level,ns_per_call,ns_per_elem,iters_per_sample).
  * Each (op, n, level) is warmed up for 50 ms, then the median of 31 samples
  * is reported. Each sample runs the kernel `iters` times and lasts >= 2 ms.
  */
object Main {
  private type Kernel = Int => Unit

  /** A measured level. `minN` is the smallest n it supports (Vec16 needs n >= 16). */
  private final case class Level(name: String, minN: Int, run: Kernel)

  private val Samples     = 31
  private val WarmupNs    = 50L * 1000 * 1000
  private val MinSampleNs = 2L * 1000 * 1000
  private val Sizes       = Array(8, 64, 256, 1024, 4096, 65536, 1048576)
  private val U           = 1.0 / (1 << 24)

  /** Keeps dot results observable so the optimizer cannot drop the work. */
  private val Sink = new Array[Float](1)

  // ------------------------------------------------------------------
  // Memory and helpers
  // ------------------------------------------------------------------

  private def alloc(n: Int): Ptr[Float] = {
    val bytes = (n * 4).toUSize.asInstanceOf[simd.gen.common.aliases.size_t]
    val align = 64.toUSize.asInstanceOf[simd.gen.common.aliases.size_t]
    simd.gen.common.functions.simdsn_alloc_aligned(bytes, align).asInstanceOf[Ptr[Float]]
  }

  private def free(p: Ptr[Float]): Unit =
    simd.gen.common.functions.simdsn_free_aligned(p.asInstanceOf[Ptr[Byte]])

  private inline def times(it: Int)(inline body: Unit): Unit = {
    var r = 0
    while (r < it) {
      body
      r += 1
    }
  }

  private def fillInputs(a: Ptr[Float], b: Ptr[Float], c: Ptr[Float], n: Int): Unit = {
    var i = 0
    while (i < n) {
      a(i) = 0.5f + (i % 100) * 0.01f
      b(i) = 1.0f - (i % 37) * 0.03f
      c(i) = (i % 13) * 0.1f - 0.6f
      i += 1
    }
  }

  // ------------------------------------------------------------------
  // Timing: warm-up, calibrate iterations per sample, median of Samples
  // ------------------------------------------------------------------

  private def timeIters(kernel: Kernel, it: Int): Long = {
    val t0 = System.nanoTime()
    kernel(it)
    System.nanoTime() - t0
  }

  /** Returns (median ns per call, iterations per sample). */
  private def measure(kernel: Kernel): (Double, Int) = {
    val w0 = System.nanoTime()
    kernel(1)
    while (System.nanoTime() - w0 < WarmupNs) kernel(1)
    var it = 1
    while (timeIters(kernel, it) < MinSampleNs) it *= 2
    val per = new Array[Double](Samples)
    var s = 0
    while (s < Samples) {
      per(s) = timeIters(kernel, it).toDouble / it
      s += 1
    }
    (per.sorted.apply(Samples / 2), it)
  }

  private def emit(op: String, n: Int, level: String, nsPerCall: Double, iters: Int): Unit =
    println(f"$op,$n,$level,$nsPerCall%.4f,${nsPerCall / n}%.5f,$iters")

  // ------------------------------------------------------------------
  // Level 2: per-Vec DSL (each op is an @extern call on one Vec)
  // ------------------------------------------------------------------

  private def dslAdd8(a: Ptr[Float], b: Ptr[Float], out: Ptr[Float], n: Int, it: Int): Unit =
    Zone {
      times(it) {
        var i = 0
        while (i < n) {
          val va = Vec8f.loadAligned(a + i)
          val vb = Vec8f.loadAligned(b + i)
          val vc = va + vb
          vc.storeAligned(out + i)
          va.free
          vb.free
          vc.free
          i += 8
        }
      }
    }

  private def dslFma8(a: Ptr[Float], b: Ptr[Float], c: Ptr[Float], out: Ptr[Float], n: Int, it: Int): Unit =
    Zone {
      times(it) {
        var i = 0
        while (i < n) {
          val va = Vec8f.loadAligned(a + i)
          val vb = Vec8f.loadAligned(b + i)
          val vc = Vec8f.loadAligned(c + i)
          val vd = va.fma(vb, vc)
          vd.storeAligned(out + i)
          va.free
          vb.free
          vc.free
          vd.free
          i += 8
        }
      }
    }

  private def dslDot8(a: Ptr[Float], b: Ptr[Float], n: Int, it: Int): Float = {
    var s = 0.0f
    Zone {
      times(it) {
        var acc = 0.0f
        var i = 0
        while (i < n) {
          val va = Vec8f.loadAligned(a + i)
          val vb = Vec8f.loadAligned(b + i)
          acc = acc + va.dot(vb)
          va.free
          vb.free
          i += 8
        }
        s = acc
      }
    }
    s
  }

  private def dslAdd16(a: Ptr[Float], b: Ptr[Float], out: Ptr[Float], n: Int, it: Int): Unit =
    Zone {
      times(it) {
        var i = 0
        while (i < n) {
          val va = Vec16f.loadAligned(a + i)
          val vb = Vec16f.loadAligned(b + i)
          val vc = va + vb
          vc.storeAligned(out + i)
          va.free
          vb.free
          vc.free
          i += 16
        }
      }
    }

  private def dslFma16(a: Ptr[Float], b: Ptr[Float], c: Ptr[Float], out: Ptr[Float], n: Int, it: Int): Unit =
    Zone {
      times(it) {
        var i = 0
        while (i < n) {
          val va = Vec16f.loadAligned(a + i)
          val vb = Vec16f.loadAligned(b + i)
          val vc = Vec16f.loadAligned(c + i)
          val vd = va.fma(vb, vc)
          vd.storeAligned(out + i)
          va.free
          vb.free
          vc.free
          vd.free
          i += 16
        }
      }
    }

  private def dslDot16(a: Ptr[Float], b: Ptr[Float], n: Int, it: Int): Float = {
    var s = 0.0f
    Zone {
      times(it) {
        var acc = 0.0f
        var i = 0
        while (i < n) {
          val va = Vec16f.loadAligned(a + i)
          val vb = Vec16f.loadAligned(b + i)
          acc = acc + va.dot(vb)
          va.free
          vb.free
          i += 16
        }
        s = acc
      }
    }
    s
  }

  // ------------------------------------------------------------------
  // Level lists per operation
  // ------------------------------------------------------------------

  private def addLevels(a: Ptr[Float], b: Ptr[Float], out: Ptr[Float], n: Int): Seq[Level] = Seq(
    Level("scalar_novec", 1, (it: Int) => times(it) { RefKernels.simdbench_ref_add_novec(a, b, out, n) }),
    Level("scalar", 1, (it: Int) => times(it) { RefKernels.simdbench_ref_add(a, b, out, n) }),
    Level("dsl8", 8, (it: Int) => dslAdd8(a, b, out, n, it)),
    Level("batch8", 8, (it: Int) => times(it) { Batch.add(a, b, out, n) }),
    Level("dsl16", 16, (it: Int) => dslAdd16(a, b, out, n, it))
  )

  private def fmaLevels(a: Ptr[Float], b: Ptr[Float], c: Ptr[Float], out: Ptr[Float], n: Int): Seq[Level] = Seq(
    Level("scalar_novec", 1, (it: Int) => times(it) { RefKernels.simdbench_ref_fma_novec(a, b, c, out, n) }),
    Level("scalar", 1, (it: Int) => times(it) { RefKernels.simdbench_ref_fma(a, b, c, out, n) }),
    Level("dsl8", 8, (it: Int) => dslFma8(a, b, c, out, n, it)),
    Level("batch8", 8, (it: Int) => times(it) { Batch.fma(a, b, c, out, n) }),
    Level("dsl16", 16, (it: Int) => dslFma16(a, b, c, out, n, it))
  )

  private def dotLevels(a: Ptr[Float], b: Ptr[Float], n: Int): Seq[Level] = Seq(
    Level("scalar", 1, (it: Int) => {
      var s = 0.0f
      times(it) { s = RefKernels.simdbench_ref_dot(a, b, n) }
      Sink(0) = s
    }),
    Level("dsl8", 8, (it: Int) => { Sink(0) = dslDot8(a, b, n, it) }),
    Level("batch8", 8, (it: Int) => {
      var s = 0.0f
      times(it) { s = Batch.dot(a, b, n) }
      Sink(0) = s
    }),
    Level("dsl16", 16, (it: Int) => { Sink(0) = dslDot16(a, b, n, it) }),
    Level("batch16", 16, (it: Int) => {
      var s = 0.0f
      times(it) { s = Batch.dot16(a, b, n) }
      Sink(0) = s
    })
  )

  // ------------------------------------------------------------------
  // T10: breakdown of the per-Vec DSL cost (fma, one 8-lane chunk at a time).
  //   dsl8        (in fma levels) alloc + 5 FFI calls + free, as the public API does
  //   noalloc5    the same 5 FFI calls (3 loads, fma, store) on pre-allocated temporaries
  //   ffi1        1 FFI call per chunk (simdsn_vec8f_fma on the arrays directly)
  //   alloc_only  4 aligned allocations + 4 frees per chunk, no arithmetic
  // ------------------------------------------------------------------

  private def breakdownLevels(a: Ptr[Float], b: Ptr[Float], c: Ptr[Float], out: Ptr[Float], n: Int): Seq[Level] = {
    val ta = alloc(8); val tb = alloc(8); val tc = alloc(8); val td = alloc(8)
    Seq(
      Level("noalloc5", 8, (it: Int) => times(it) {
        var i = 0
        while (i < n) {
          simd.gen.functions.simdsn_vec8f_load(a + i, ta)
          simd.gen.functions.simdsn_vec8f_load(b + i, tb)
          simd.gen.functions.simdsn_vec8f_load(c + i, tc)
          simd.gen.functions.simdsn_vec8f_fma(ta, tb, tc, td)
          simd.gen.functions.simdsn_vec8f_store(td, out + i)
          i += 8
        }
      }),
      Level("ffi1", 8, (it: Int) => times(it) {
        var i = 0
        while (i < n) {
          simd.gen.functions.simdsn_vec8f_fma(a + i, b + i, c + i, out + i)
          i += 8
        }
      })
    )
  }

  private def allocOnlyLevel(n: Int): Level =
    Level("alloc_only", 8, (it: Int) => times(it) {
      var i = 0
      while (i < n) {
        val p0 = alloc(8); val p1 = alloc(8); val p2 = alloc(8); val p3 = alloc(8)
        Sink(0) = p0(0) + p1(0) + p2(0) + p3(0) // keep the allocations observable
        free(p0); free(p1); free(p2); free(p3)
        i += 8
      }
    })

  // ------------------------------------------------------------------
  // Verification (before timing)
  // ------------------------------------------------------------------

  private def checkElementwise(name: String, out: Ptr[Float], refOut: Ptr[Float], n: Int): Unit = {
    var i = 0
    while (i < n) {
      if (out(i) != refOut(i))
        throw new RuntimeException(s"verify failed: $name at i=$i: got ${out(i)} want ${refOut(i)}")
      i += 1
    }
  }

  /** Returns err / tol (must be < 1 to pass). */
  private def checkDot(name: String, n: Int, got: Float, ref: Double, sumAbs: Double): Double = {
    val tol = n * U * sumAbs
    val err = Math.abs(got.toDouble - ref)
    if (err > tol)
      throw new RuntimeException(s"verify failed: dot/$name n=$n err=$err tol=$tol")
    err / tol
  }

  private def runElementwise(op: String, n: Int, out: Ptr[Float], refOut: Ptr[Float], levels: Seq[Level]): Unit =
    for (lv <- levels if n >= lv.minN) {
      lv.run(1)
      checkElementwise(s"$op/${lv.name}", out, refOut, n)
      val (ns, it) = measure(lv.run)
      emit(op, n, lv.name, ns, it)
    }

  private def runDot(n: Int, a: Ptr[Float], b: Ptr[Float], levels: Seq[Level]): Unit = {
    var ref = 0.0
    var sumAbs = 0.0
    var i = 0
    while (i < n) {
      val p = a(i).toDouble * b(i).toDouble
      ref += p
      sumAbs += Math.abs(p)
      i += 1
    }
    for (lv <- levels if n >= lv.minN) {
      lv.run(1)
      val ratio = checkDot(lv.name, n, Sink(0), ref, sumAbs)
      System.err.println(f"verified dot/${lv.name} n=$n err/tol=$ratio%.4f")
      val (ns, it) = measure(lv.run)
      emit("dot", n, lv.name, ns, it)
    }
  }

  // ------------------------------------------------------------------
  // Main
  // ------------------------------------------------------------------

  def main(args: Array[String]): Unit = {
    println("op,n,level,ns_per_call,ns_per_elem,iters_per_sample")
    for (n <- Sizes) {
      require(n % 8 == 0, s"n must be a multiple of 8 (got $n)")
      val a = alloc(n)
      val b = alloc(n)
      val c = alloc(n)
      val out = alloc(n)
      val refOut = alloc(n)
      fillInputs(a, b, c, n)

      RefKernels.simdbench_ref_add(a, b, refOut, n)
      runElementwise("add", n, out, refOut, addLevels(a, b, out, n))

      RefKernels.simdbench_ref_fma(a, b, c, refOut, n)
      runElementwise("fma", n, out, refOut, fmaLevels(a, b, c, out, n))

      runElementwise("dslbreak_fma", n, out, refOut, breakdownLevels(a, b, c, out, n))
      if (n >= 8) {
        val lv = allocOnlyLevel(n)
        val (ns, it) = measure(lv.run)
        emit("dslbreak_fma", n, lv.name, ns, it)
      }

      runDot(n, a, b, dotLevels(a, b, n))

      free(a)
      free(b)
      free(c)
      free(out)
      free(refOut)
    }
  }
}
