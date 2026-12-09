
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/** Kapareho ng features sa Colab. Bawat landmark: floatArrayOf(x*width, y*height, z*width). */
object SenyasFeatures {
    const val SEQ_LEN = 30
    const val SIZE = 152

    private fun dist(a: FloatArray, b: FloatArray) = hypot(a[0] - b[0], a[1] - b[1])

    fun frame(hands: List<Array<FloatArray>>, pose: Array<FloatArray>?): FloatArray {
        val f = FloatArray(SIZE)
        if (pose == null) return f
        val c = FloatArray(3) { (pose[11][it] + pose[12][it]) / 2f }
        val w = max(dist(pose[11], pose[12]), 1e-3f)
        var left: Array<FloatArray>? = null
        var right: Array<FloatArray>? = null
        if (hands.size == 1) {
            val h = hands[0]
            if (dist(h[0], pose[15]) <= dist(h[0], pose[16])) left = h else right = h
        } else if (hands.size >= 2) {
            val a = hands[0]
            val b = hands[1]
            if (dist(a[0], pose[15]) + dist(b[0], pose[16]) <= dist(b[0], pose[15]) + dist(a[0], pose[16])) {
                left = a; right = b
            } else {
                left = b; right = a
            }
        }
        listOf(left, right).forEachIndexed { side, hand ->
            if (hand != null) {
                var size = 1e-3f
                for (p in hand) size = max(size, dist(p, hand[0]))
                for (i in 0 until 21) for (k in 0 until 3)
                    f[side * 63 + i * 3 + k] = (hand[i][k] - hand[0][k]) / size
                for (k in 0 until 3) f[126 + side * 3 + k] = (hand[0][k] - c[k]) / w
                f[150 + side] = 1f
            }
        }
        intArrayOf(11, 13, 15, 12, 14, 16).forEachIndexed { n, i ->
            for (k in 0 until 3) f[132 + n * 3 + k] = (pose[i][k] - c[k]) / w
        }
        return f
    }
}

/** Sliding window batay sa ORAS, kaya pareho ang resulta sa 15 o 30 FPS. */
class SenyasWindow(private val windowMs: Long) {
    private val buf = ArrayDeque<Pair<Long, FloatArray>>()
    private var startMs = -1L

    fun clear() { buf.clear(); startMs = -1L }

    fun add(timeMs: Long, features: FloatArray) {
        if (startMs < 0) startMs = timeMs
        buf.addLast(timeMs to features)
        while (buf.isNotEmpty() && timeMs - buf.first().first > windowMs) buf.removeFirst()
    }

    /** Input ng TFLite [1][30][152], o null kung hindi pa puno o walang kamay. */
    fun input(): Array<Array<FloatArray>>? {
        if (buf.isEmpty() || buf.last().first - startMs < windowMs) return null
        val frames = buf.map { it.second }
        val first = frames.indexOfFirst { it[150] + it[151] > 0f }
        val last = frames.indexOfLast { it[150] + it[151] > 0f }
        if (first < 0 || last - first < 3) return null
        val seq = Array(SenyasFeatures.SEQ_LEN) {
            frames[first + (it * (last - first) / (SenyasFeatures.SEQ_LEN - 1.0)).roundToInt()]
        }
        return arrayOf(seq)
    }
}

/** Pagsukat sa totoong phone. Target: 15-30 FPS at delay na mas mababa sa 500 ms. */
class SenyasStats {
    private val frameTimes = ArrayDeque<Long>()

    /** frameStartMs at nowMs: parehong galing sa SystemClock.uptimeMillis(). */
    fun record(frameStartMs: Long, nowMs: Long): String {
        frameTimes.addLast(nowMs)
        while (nowMs - frameTimes.first() > 1000) frameTimes.removeFirst()
        return "FPS: ${frameTimes.size} | delay: ${nowMs - frameStartMs} ms"
    }
}
