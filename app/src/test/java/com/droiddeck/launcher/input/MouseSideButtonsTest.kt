package com.droiddeck.launcher.input

import android.view.InputDevice
import android.view.KeyEvent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class MouseSideButtonsTest {
    private val sends = mutableListOf<Pair<Int, Boolean>>()
    private val input = MouseSideInput { code, down -> sends.add(code to down) }

    private fun key(action: Int, code: Int = KeyEvent.KEYCODE_BACK, device: Int = 7, repeat: Int = 0,
                    source: Int = InputDevice.SOURCE_MOUSE) =
        KeyEvent(0L, 0L, action, code, repeat, 0, device, 0, 0, source)

    private fun back(action: Int, device: Int = 7, repeat: Int = 0, source: Int = InputDevice.SOURCE_MOUSE) =
        key(action, KeyEvent.KEYCODE_BACK, device, repeat, source)

    private fun forward(action: Int, device: Int = 7, repeat: Int = 0, source: Int = InputDevice.SOURCE_MOUSE) =
        key(action, KeyEvent.KEYCODE_FORWARD, device, repeat, source)

    @Test fun mouseForwardBecomesTheExtraButton() {
        assertTrue(input.onKeyEvent(forward(KeyEvent.ACTION_DOWN), toGuest = true))
        assertTrue(input.onKeyEvent(forward(KeyEvent.ACTION_UP), toGuest = true))
        assertEquals(listOf(MouseSideButtons.BTN_EXTRA to true, MouseSideButtons.BTN_EXTRA to false), sends)
    }

    @Test fun mouseBackBecomesTheSideButton() {
        assertTrue(input.onKeyEvent(back(KeyEvent.ACTION_DOWN), toGuest = true))
        assertTrue(input.onKeyEvent(back(KeyEvent.ACTION_UP), toGuest = true))
        assertEquals(listOf(MouseSideButtons.BTN_SIDE to true, MouseSideButtons.BTN_SIDE to false), sends)
    }

    @Test fun relativeMouseSideButtonsAlsoBecomeMouseButtons() {
        assertTrue(input.onKeyEvent(forward(KeyEvent.ACTION_DOWN, source = InputDevice.SOURCE_MOUSE_RELATIVE), toGuest = true))
        assertEquals(listOf(MouseSideButtons.BTN_EXTRA to true), sends)
    }

    @Test fun holdingTheButtonSwallowsRepeatsWithoutPressingAgain() {
        input.onKeyEvent(forward(KeyEvent.ACTION_DOWN), toGuest = true)
        repeat(3) { assertTrue(input.onKeyEvent(forward(KeyEvent.ACTION_DOWN, repeat = it + 1), toGuest = true)) }
        input.onKeyEvent(forward(KeyEvent.ACTION_UP), toGuest = true)
        assertEquals(listOf(MouseSideButtons.BTN_EXTRA to true, MouseSideButtons.BTN_EXTRA to false), sends)
    }

    @Test fun backAndForwardTrackIndependently() {
        input.onKeyEvent(back(KeyEvent.ACTION_DOWN), toGuest = true)
        input.onKeyEvent(forward(KeyEvent.ACTION_DOWN), toGuest = true)
        assertEquals(listOf(MouseSideButtons.BTN_SIDE to true, MouseSideButtons.BTN_EXTRA to true), sends)
        input.onKeyEvent(back(KeyEvent.ACTION_UP), toGuest = true)
        assertEquals(listOf(MouseSideButtons.BTN_SIDE to true, MouseSideButtons.BTN_EXTRA to true,
            MouseSideButtons.BTN_SIDE to false), sends)
        input.onKeyEvent(forward(KeyEvent.ACTION_UP), toGuest = true)
        assertEquals(listOf(MouseSideButtons.BTN_SIDE to true, MouseSideButtons.BTN_EXTRA to true,
            MouseSideButtons.BTN_SIDE to false, MouseSideButtons.BTN_EXTRA to false), sends)
    }

    @Test fun twoMiceHoldTheButtonUntilBothRelease() {
        input.onKeyEvent(back(KeyEvent.ACTION_DOWN, device = 7), toGuest = true)
        input.onKeyEvent(back(KeyEvent.ACTION_DOWN, device = 8), toGuest = true)
        input.onKeyEvent(back(KeyEvent.ACTION_UP, device = 7), toGuest = true)
        assertEquals(listOf(MouseSideButtons.BTN_SIDE to true), sends)
        input.onKeyEvent(back(KeyEvent.ACTION_UP, device = 8), toGuest = true)
        assertEquals(listOf(MouseSideButtons.BTN_SIDE to true, MouseSideButtons.BTN_SIDE to false), sends)
    }

    @Test fun controllerSideKeysStayTheirs() {
        val source = InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_KEYBOARD
        assertFalse(input.onKeyEvent(back(KeyEvent.ACTION_DOWN, source = source), toGuest = true))
        assertFalse(input.onKeyEvent(forward(KeyEvent.ACTION_DOWN, source = source), toGuest = true))
        assertTrue(sends.isEmpty())
    }

    @Test fun otherMouseKeysAreLeftAlone() {
        assertFalse(input.onKeyEvent(key(KeyEvent.ACTION_DOWN, code = KeyEvent.KEYCODE_A), toGuest = true))
        assertTrue(sends.isEmpty())
    }

    @Test fun aMenuOpeningMidPressStillReleasesTheButton() {
        input.onKeyEvent(forward(KeyEvent.ACTION_DOWN), toGuest = true)
        assertTrue(input.onKeyEvent(forward(KeyEvent.ACTION_UP), toGuest = false))
        assertEquals(listOf(MouseSideButtons.BTN_EXTRA to true, MouseSideButtons.BTN_EXTRA to false), sends)
    }

    @Test fun aNewPressIsLeftAloneWhileAMenuIsOpen() {
        assertFalse(input.onKeyEvent(forward(KeyEvent.ACTION_DOWN), toGuest = false))
        assertFalse(input.onKeyEvent(forward(KeyEvent.ACTION_UP), toGuest = false))
        assertTrue(sends.isEmpty())
    }

    @Test fun theMouseDisconnectingReleasesItsPress() {
        input.onKeyEvent(back(KeyEvent.ACTION_DOWN), toGuest = true)
        input.onDeviceRemoved(7)
        assertEquals(listOf(MouseSideButtons.BTN_SIDE to true, MouseSideButtons.BTN_SIDE to false), sends)
    }

    @Test fun anUnrelatedDeviceDisconnectingKeepsThePress() {
        input.onKeyEvent(back(KeyEvent.ACTION_DOWN), toGuest = true)
        input.onDeviceRemoved(9)
        assertEquals(listOf(MouseSideButtons.BTN_SIDE to true), sends)
    }

    @Test fun cancelReleasesAHeldPressOnce() {
        input.onKeyEvent(back(KeyEvent.ACTION_DOWN), toGuest = true)
        input.cancel()
        assertEquals(listOf(MouseSideButtons.BTN_SIDE to true, MouseSideButtons.BTN_SIDE to false), sends)
        input.cancel()
        assertEquals(listOf(MouseSideButtons.BTN_SIDE to true, MouseSideButtons.BTN_SIDE to false), sends)
    }

    @Test fun theRelayPathTakesMouseSideKeysWhileTheSessionOwnsInput() {
        MouseSideButtons.attach(this, enabled = { true }, send = { code, down -> sends.add(code to down) })
        try {
            assertTrue(MouseSideButtons.onKeyEvent(forward(KeyEvent.ACTION_DOWN)))
            assertTrue(MouseSideButtons.onKeyEvent(forward(KeyEvent.ACTION_UP)))
            assertEquals(listOf(MouseSideButtons.BTN_EXTRA to true, MouseSideButtons.BTN_EXTRA to false), sends)
        } finally {
            MouseSideButtons.detach(this)
        }
    }

    @Test fun theRelayPathLetsKeysThroughWhenTheSessionIsAway() {
        MouseSideButtons.attach(this, enabled = { false }, send = { code, down -> sends.add(code to down) })
        try {
            assertFalse(MouseSideButtons.onKeyEvent(back(KeyEvent.ACTION_DOWN)))
            assertFalse(MouseSideButtons.onKeyEvent(back(KeyEvent.ACTION_UP)))
            assertTrue(sends.isEmpty())
        } finally {
            MouseSideButtons.detach(this)
        }
    }

    @Test fun detachingReleasesAHeldPress() {
        MouseSideButtons.attach(this, enabled = { true }, send = { code, down -> sends.add(code to down) })
        assertTrue(MouseSideButtons.onKeyEvent(forward(KeyEvent.ACTION_DOWN)))
        MouseSideButtons.detach(this)
        assertEquals(listOf(MouseSideButtons.BTN_EXTRA to true, MouseSideButtons.BTN_EXTRA to false), sends)
    }

    @Test fun theLocalPathTakesForwardButLeavesBackToTheRightButtonWorkaround() {
        MouseSideButtons.attach(this, enabled = { true }, send = { code, down -> sends.add(code to down) })
        try {
            assertTrue(MouseSideButtons.onLocalKeyEvent(forward(KeyEvent.ACTION_DOWN), toGuest = true))
            assertFalse(MouseSideButtons.onLocalKeyEvent(back(KeyEvent.ACTION_DOWN), toGuest = true))
            assertTrue(MouseSideButtons.onLocalKeyEvent(forward(KeyEvent.ACTION_UP), toGuest = true))
            assertEquals(listOf(MouseSideButtons.BTN_EXTRA to true, MouseSideButtons.BTN_EXTRA to false), sends)
        } finally {
            MouseSideButtons.detach(this)
        }
    }

    @Test fun theLocalPathIgnoresNonMouseForward() {
        MouseSideButtons.attach(this, enabled = { true }, send = { code, down -> sends.add(code to down) })
        try {
            val source = InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_KEYBOARD
            assertFalse(MouseSideButtons.onLocalKeyEvent(forward(KeyEvent.ACTION_DOWN, source = source), toGuest = true))
            assertTrue(sends.isEmpty())
        } finally {
            MouseSideButtons.detach(this)
        }
    }
}