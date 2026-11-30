package io.github.bencorb.shieldos.airplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MirrorSessionTest {

    @Test fun nothingShowsBeforeMirroringStarts() {
        val s = MirrorSession()
        assertFalse(s.firstFrame())
        assertFalse(s.visible)
    }

    @Test fun showsOnFirstFrameOnly() {
        val s = MirrorSession()
        s.start()
        assertFalse(s.visible)
        assertTrue(s.firstFrame())
        assertFalse(s.firstFrame())
        assertTrue(s.visible)
    }

    @Test fun stopHidesAtOnce() {
        val s = MirrorSession()
        s.start(); s.firstFrame()
        assertTrue(s.stop())
        assertFalse(s.visible)
        assertFalse(s.stop())
    }

    @Test fun backHidesForTheRestOfTheSession() {
        val s = MirrorSession()
        s.start(); s.firstFrame()
        assertTrue(s.dismiss())
        assertFalse(s.firstFrame())
        assertFalse(s.visible)
    }

    @Test fun nextSessionShowsAgainAfterBack() {
        val s = MirrorSession()
        s.start(); s.firstFrame(); s.dismiss()
        s.stop()
        s.start()
        assertTrue(s.firstFrame())
    }

    @Test fun frameAfterStopShowsNothing() {
        val s = MirrorSession()
        s.start(); s.stop()
        assertFalse(s.firstFrame())
    }

    @Test fun letterboxFitsWideAndTallVideo() {
        assertEquals(1920 to 1080, MirrorOverlay.fit(1920, 1080, 16f / 9f))
        assertEquals(Math.round(1080 * (9f / 19.5f)) to 1080, MirrorOverlay.fit(1920, 1080, 9f / 19.5f))
        assertEquals(1920 to 800, MirrorOverlay.fit(1920, 1080, 2.4f))
    }

    @Test fun senderVolume() {
        assertEquals(1f, ReceiverService.gainFromDb(0f), 1e-6f)
        assertEquals(0f, ReceiverService.gainFromDb(-144f), 0f)
        assertEquals(0.5f, ReceiverService.gainFromDb(-6.0206f), 1e-3f)
    }
}
