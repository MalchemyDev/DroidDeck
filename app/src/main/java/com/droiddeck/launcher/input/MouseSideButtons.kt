package com.droiddeck.launcher.input

import android.view.KeyEvent

/**
 * A mouse's side buttons as the session's mouse buttons 4 and 5, the way Moonlight sends them to a host.
 * Android reports them either as motion button bits, which the session routes directly, or as Back and
 * Forward key events. The key form is hooked here: with the system-keys companion enabled its relay feeds
 * every key event through onKeyEvent, and the session claims Forward itself through onLocalKeyEvent.
 */
object MouseSideButtons {
    const val BTN_SIDE = 0x113
    const val BTN_EXTRA = 0x114

    private var owner: Any? = null
    private var enabled: () -> Boolean = { false }
    private var send: (Int, Boolean) -> Unit = { _, _ -> }
    private val input = MouseSideInput({ code, down -> send(code, down) })

    fun attach(owner: Any, enabled: () -> Boolean, send: (Int, Boolean) -> Unit) {
        input.cancel()
        this.owner = owner
        this.enabled = enabled
        this.send = send
    }

    fun cancel(owner: Any) { if (this.owner === owner) input.cancel() }

    fun detach(owner: Any) {
        if (this.owner !== owner) return
        input.cancel()
        this.owner = null
        enabled = { false }
        send = { _, _ -> }
    }

    /** The companion relay's keys: Back and Forward from a mouse become mouse buttons 4 and 5. */
    fun onKeyEvent(event: KeyEvent): Boolean = input.onKeyEvent(event, enabled())

    /** The session's own dispatch, for keys the companion did not consume: Forward becomes mouse button 5. */
    fun onLocalKeyEvent(event: KeyEvent, toGuest: Boolean): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_FORWARD) return false
        return input.onKeyEvent(event, toGuest)
    }

    fun release() = input.cancel()
    fun onDeviceRemoved(deviceId: Int) = input.onDeviceRemoved(deviceId)

    internal fun sideButtonOf(keyCode: Int): Int? = when (keyCode) {
        KeyEvent.KEYCODE_BACK -> BTN_SIDE
        KeyEvent.KEYCODE_FORWARD -> BTN_EXTRA
        else -> null
    }
}

/**
 * Presses are tracked per device and per key, so two mice, or a press that outlives the screen that took
 * input away, each keep their own press and release like the session's other held inputs.
 */
class MouseSideInput(private val send: (Int, Boolean) -> Unit) {
    private val held = HashSet<Pair<Int, Int>>()
    private var sideSent = false
    private var forwardSent = false

    fun onKeyEvent(event: KeyEvent, toGuest: Boolean): Boolean {
        if (MouseSideButtons.sideButtonOf(event.keyCode) == null || !MouseBackInput.isFromMouse(event)) return false
        val key = event.deviceId to event.keyCode
        if (key in held) {
            if (event.action == KeyEvent.ACTION_UP) {
                held.remove(key)
                update()
            }
            return true
        }
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount > 0 || !toGuest) return false
        held.add(key)
        update()
        return true
    }

    fun cancel() {
        if (held.isEmpty()) return
        held.clear()
        update()
    }

    fun onDeviceRemoved(deviceId: Int) {
        val before = held.size
        held.removeAll { it.first == deviceId }
        if (held.size != before) update()
    }

    private fun update() {
        val side = held.any { it.second == KeyEvent.KEYCODE_BACK }
        val forward = held.any { it.second == KeyEvent.KEYCODE_FORWARD }
        if (side != sideSent) {
            sideSent = side
            send(MouseSideButtons.BTN_SIDE, side)
        }
        if (forward != forwardSent) {
            forwardSent = forward
            send(MouseSideButtons.BTN_EXTRA, forward)
        }
    }
}