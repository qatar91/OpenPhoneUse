package com.phoneuse.agent

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Pure image registration for fixed-zoom translated game scenes. Never invents a position on a poor match. */
internal object GardenRegistration {
    data class Frame(val width: Int, val height: Int, val pixels: IntArray)
    data class Match(val dx: Int, val dy: Int, val score: Double)
    private data class Candidate(val dx: Int, val dy: Int, val error: Double)

    // Skip the outer 12% (usually HUD). Compare hue/chroma edges rather than moving water brightness.
    fun match(previous: Frame, next: Frame): Match? {
        val w = previous.width
        val h = previous.height
        if (w != next.width || h != next.height || w < 30 || h < 30) return null
        val a = features(previous)
        val b = features(next)
        val mx = (w * .12).toInt()
        val my = (h * .12).toInt()
        val rx = (w * .48).toInt()
        val ry = (h * .48).toInt()
        fun score(dx: Int, dy: Int): Candidate? {
            val x0 = max(mx + 1, mx + 1 + dx)
            val x1 = min(w - mx - 1, w - mx - 1 + dx)
            val y0 = max(my + 1, my + 1 + dy)
            val y1 = min(h - my - 1, h - my - 1 + dy)
            if ((x1-x0)*(y1-y0) < w*h*.16) return null
            var sum = 0.0
            var weight = 0.0
            var informative = 0
            for (y in y0 until y1 step 3) for (x in x0 until x1 step 3) {
                val i = y*w+x
                val j = (y-dy)*w+x-dx
                val v = a[i]
                val u = b[j]
                val e = max(v and 255, u and 255)
                if (e < 10) continue
                val wt = min(e, 60).toDouble()
                val diff = abs((v shr 8 and 255)-(u shr 8 and 255)) +
                    abs((v shr 16 and 255)-(u shr 16 and 255)) +
                    2*abs((v and 255)-(u and 255))
                sum += wt * min(diff, 240)
                weight += wt
                informative++
            }
            if (informative < 35 || weight <= 0) return null
            return Candidate(dx, dy, sum/weight)
        }
        val coarse = ArrayList<Candidate>()
        val stride = 4
        for (dy in -(ry/stride)*stride..ry step stride) for (dx in -(rx/stride)*stride..rx step stride) {
            score(dx, dy)?.let(coarse::add)
        }
        score(0,0)?.let(coarse::add)
        val bestCoarse = coarse.minByOrNull { it.error } ?: return null
        val refined = ArrayList<Candidate>()
        for (dy in bestCoarse.dy-3..bestCoarse.dy+3) for (dx in bestCoarse.dx-3..bestCoarse.dx+3) {
            if (abs(dx)<=rx && abs(dy)<=ry) score(dx,dy)?.let(refined::add)
        }
        val best = refined.minByOrNull { it.error } ?: return null
        val alternative = coarse.filter { abs(it.dx-best.dx)>7 || abs(it.dy-best.dy)>7 }.minOfOrNull { it.error }
        if (best.error > 49.0 || alternative == null || alternative-best.error < 3.0) return null
        return Match(best.dx,best.dy,best.error)
    }

    private fun features(f: Frame): IntArray {
        val w=f.width
        val h=f.height
        val p=f.pixels
        val out=IntArray(p.size)
        fun chroma(c:Int):IntArray {
            val r=c shr 16 and 255; val g=c shr 8 and 255; val b=c and 255
            return intArrayOf(((g-r+255)/2),((g-b+255)/2))
        }
        val g1=IntArray(p.size); val g2=IntArray(p.size)
        for (i in p.indices) { val c=chroma(p[i]); g1[i]=c[0]; g2[i]=c[1] }
        for(y in 1 until h-1) for(x in 1 until w-1) {
            val i=y*w+x
            val edge=(abs(g1[i+1]-g1[i-1])+abs(g2[i+1]-g2[i-1])+abs(g1[i+w]-g1[i-w])+abs(g2[i+w]-g2[i-w])).coerceAtMost(255)
            out[i]=(g1[i] shl 16) or (g2[i] shl 8) or edge
        }
        return out
    }
}
