package io.github.bencorb.shieldos.airplay

/**
 * Where the time goes between a sender connecting and its picture on the TV, logged once per
 * session as one line (`adb logcat -s ShieldAirPlay`). Thread-safe; times are elapsedRealtime ms.
 */
internal class StartTiming {
    private val marks = LongArray(STEPS.size) { -1 }

    @Synchronized
    fun start(nowMs: Long) {
        marks.fill(-1)
        marks[CONNECT] = nowMs
    }

    /** Records a step once per session; returns the summary line when [ON_SCREEN] completes it. */
    @Synchronized
    fun mark(step: Int, nowMs: Long): String? {
        if (marks[step] >= 0) return null
        marks[step] = nowMs
        return if (step == ON_SCREEN) summary() else null
    }

    @Synchronized
    fun summary(): String {
        val origin = marks.firstOrNull { it >= 0 } ?: return "picture: no timing"
        val total = marks[ON_SCREEN].takeIf { it >= 0 }?.let { it - origin }
        val parts = STEPS.indices.drop(1).joinToString(", ") { i ->
            val prev = (i - 1 downTo 0).map { marks[it] }.firstOrNull { it >= 0 }
            if (marks[i] < 0 || prev == null) "${STEPS[i]} ?" else "${STEPS[i]} +${marks[i] - prev} ms"
        }
        return "picture after ${total ?: "?"} ms: $parts"
    }

    companion object {
        const val CONNECT = 0
        const val MIRROR = 1
        const val FIRST_DATA = 2
        const val FIRST_FRAME = 3
        const val ON_SCREEN = 4
        private val STEPS = arrayOf("connect", "mirroring", "first data", "first frame", "on screen")
    }
}
