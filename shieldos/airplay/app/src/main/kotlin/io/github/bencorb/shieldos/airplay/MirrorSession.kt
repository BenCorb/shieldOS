package io.github.bencorb.shieldos.airplay

/**
 * When the mirroring overlay is on screen. Pure logic, main thread only, unit tested.
 *
 * The overlay appears on the first decoded frame of a mirroring session (never on a bare
 * connection, and never for music), and goes as soon as the sender stops mirroring or
 * disconnects. Back hides it for the rest of that session.
 */
internal class MirrorSession {
    var mirroring = false
        private set
    private var dismissed = false
    var visible = false
        private set

    /** Sender started mirroring: wait for its first frame. */
    fun start() {
        mirroring = true
        dismissed = false
        visible = false
    }

    /** First frame of the session decoded. Returns true when the overlay must appear. */
    fun firstFrame(): Boolean {
        if (!mirroring || dismissed || visible) return false
        visible = true
        return true
    }

    /** Sender stopped mirroring, or its last connection closed. Returns true when the overlay must go. */
    fun stop(): Boolean {
        val wasVisible = visible
        mirroring = false
        dismissed = false
        visible = false
        return wasVisible
    }

    /** Back pressed on the overlay. Returns true when the overlay must go. */
    fun dismiss(): Boolean {
        if (!visible) return false
        visible = false
        dismissed = true
        return true
    }
}
