package io.github.bencorb.shieldos.airplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StartTimingTest {

    @Test fun summarisesEachStepOnScreen() {
        val t = StartTiming()
        t.start(1000)
        assertNull(t.mark(StartTiming.MIRROR, 1100))
        assertNull(t.mark(StartTiming.FIRST_DATA, 1150))
        assertNull(t.mark(StartTiming.FIRST_FRAME, 1400))
        assertEquals(
            "picture after 420 ms: mirroring +100 ms, first data +50 ms, first frame +250 ms, on screen +20 ms",
            t.mark(StartTiming.ON_SCREEN, 1420),
        )
    }

    @Test fun eachStepCountsOnce() {
        val t = StartTiming()
        t.start(0)
        t.mark(StartTiming.MIRROR, 10)
        t.mark(StartTiming.MIRROR, 500)
        t.mark(StartTiming.FIRST_DATA, 20)
        t.mark(StartTiming.FIRST_FRAME, 30)
        assertEquals("picture after 40 ms: mirroring +10 ms, first data +10 ms, first frame +10 ms, on screen +10 ms",
            t.mark(StartTiming.ON_SCREEN, 40))
        assertNull(t.mark(StartTiming.ON_SCREEN, 90))
    }

    @Test fun aNewConnectionStartsOver() {
        val t = StartTiming()
        t.start(0); t.mark(StartTiming.MIRROR, 10)
        t.start(1000)
        assertEquals("picture after 5 ms: mirroring ?, first data ?, first frame ?, on screen +5 ms",
            t.mark(StartTiming.ON_SCREEN, 1005))
    }
}
