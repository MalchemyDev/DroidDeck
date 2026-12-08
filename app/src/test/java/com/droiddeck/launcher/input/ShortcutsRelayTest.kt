package com.droiddeck.launcher.input

import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Rect
import android.os.IBinder
import android.os.Parcel
import android.provider.Settings
import android.view.InputDevice
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import com.droiddeck.launcher.core.SteamIntegration
import com.droiddeck.shortcuts.Relay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBinder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class ShortcutsRelayTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val companionUid = 10_999

    private fun choose(value: String?) =
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, value)

    @Suppress("DEPRECATION")
    private fun installCompanion(version: Int = Relay.VERSION) {
        val app = ApplicationInfo().apply { packageName = Relay.PACKAGE; uid = companionUid }
        shadowOf(context.packageManager).installPackage(PackageInfo().apply { packageName = Relay.PACKAGE; applicationInfo = app; versionCode = version })
        shadowOf(context.packageManager).setPackagesForUid(companionUid, Relay.PACKAGE)
    }

    private fun config(binder: IBinder, uid: Int): Int? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(Relay.DESCRIPTOR)
            ShadowBinder.setCallingUid(uid)
            if (!binder.transact(Relay.CONFIG, data, reply, 0)) return null
            reply.setDataPosition(0)
            return reply.readInt()
        } finally {
            ShadowBinder.reset()
            data.recycle()
            reply.recycle()
        }
    }

    /** The relay answers keys on the main thread, so the transaction runs off it while the looper is idled here. */
    private fun key(binder: IBinder, action: Int, code: Int): Int {
        val event = KeyEvent(0L, 0L, action, code, 0, 0, 7, 0, 0, InputDevice.SOURCE_MOUSE)
        val result = java.util.concurrent.atomic.AtomicInteger(-1)
        val sender = Thread {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(Relay.DESCRIPTOR)
                event.writeToParcel(data, 0)
                ShadowBinder.setCallingUid(companionUid)
                if (binder.transact(Relay.KEY, data, reply, 0)) {
                    reply.setDataPosition(0)
                    result.set(reply.readInt())
                }
            } finally {
                ShadowBinder.reset()
                data.recycle()
                reply.recycle()
            }
        }
        sender.start()
        val deadline = System.currentTimeMillis() + 2_000
        while (result.get() == -1 && System.currentTimeMillis() < deadline) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        sender.join(2_000)
        return result.get()
    }

    @Test fun droidDeckDeclaresNoAccessibilityService() {
        val services = context.packageManager.queryIntentServices(
            Intent("android.accessibilityservice.AccessibilityService").setPackage(context.packageName), 0)
        assertTrue(services.isEmpty())
    }

    @Test fun theCompanionFindsTheRelay() {
        val relays = context.packageManager.queryIntentServices(Intent(Relay.ACTION).setPackage(context.packageName), 0)
        assertEquals(listOf(ShortcutsRelay::class.java.name), relays.map { it.serviceInfo.name })
    }

    @Test fun shortcutsAreOnOnlyWhileTheCompanionServiceIsEnabled() {
        assertFalse(SteamIntegration.shortcutsEnabled(context))
        choose("other.app/.Reader:${Relay.PACKAGE}/${Relay.SERVICE}")
        assertTrue(SteamIntegration.shortcutsEnabled(context))
        choose("${Relay.PACKAGE}/.ShortcutsService")
        assertTrue(SteamIntegration.shortcutsEnabled(context))
        choose("other.app/.Reader")
        assertFalse(SteamIntegration.shortcutsEnabled(context))
    }

    @Test fun theRelayAnswersOnlyTheEnabledCompanion() {
        installCompanion()
        val binder = Robolectric.buildService(ShortcutsRelay::class.java).create().get().onBind(Intent(Relay.ACTION))
        assertNull(config(binder, companionUid))
        choose("${Relay.PACKAGE}/${Relay.SERVICE}")
        assertNull(config(binder, 10_998))
        assertEquals(0, config(binder, companionUid))
    }

    @Test fun anOldCompanionIsOfferedAsAnUpdate() {
        installCompanion(version = 1)
        choose("${Relay.PACKAGE}/${Relay.SERVICE}")
        assertTrue(SteamIntegration.shortcutsEnabled(context))
        assertFalse(SteamIntegration.read(context).shortcuts)
        installCompanion()
        assertTrue(SteamIntegration.read(context).shortcuts)
    }

    @Test fun droidDeckHoldsTheRelayOnlyWhileAScreenIsStarted() {
        installCompanion()
        ShortcutsRelay.Holder.install(context)
        val activity = Robolectric.buildActivity(android.app.Activity::class.java).create()
        activity.start()
        assertEquals(1, shadowOf(context).boundServiceConnections.size)
        activity.stop()
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        assertEquals(0, shadowOf(context).boundServiceConnections.size)
    }

    @Test fun windowSnapshotsSurviveTheTrip() {
        val sent = mapOf(2 to listOf(Relay.Window(7, 1, 3, Rect(0, 0, 1080, 1240), "guest.app"), Relay.Window(8, 2, 1, Rect(1, 2, 3, 4), null)))
        val got = Relay.decode(Relay.encode(sent))
        assertEquals(setOf(2), got.keys)
        val windows = got.getValue(2)
        assertEquals(listOf(7, 8), windows.map { it.id })
        assertEquals(listOf(1, 2), windows.map { it.type })
        assertEquals(listOf(3, 1), windows.map { it.layer })
        assertEquals(listOf(Rect(0, 0, 1080, 1240), Rect(1, 2, 3, 4)), windows.map { it.bounds })
        assertEquals(listOf("guest.app", null), windows.map { it.pkg })
    }

    @Test fun mouseForwardReachesTheSessionAsAMouseButtonThroughTheRelay() {
        installCompanion()
        choose("${Relay.PACKAGE}/${Relay.SERVICE}")
        val binder = Robolectric.buildService(ShortcutsRelay::class.java).create().get().onBind(Intent(Relay.ACTION))
        val sends = mutableListOf<Pair<Int, Boolean>>()
        MouseSideButtons.attach(this, enabled = { true }, send = { code, down -> sends.add(code to down) })
        try {
            assertEquals(1, key(binder, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_FORWARD))
            assertEquals(1, key(binder, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_FORWARD))
            assertEquals(listOf(MouseSideButtons.BTN_EXTRA to true, MouseSideButtons.BTN_EXTRA to false), sends)
        } finally {
            MouseSideButtons.detach(this)
        }
    }

    @Test fun mouseBackReachesTheSessionAsTheSideButtonThroughTheRelay() {
        installCompanion()
        choose("${Relay.PACKAGE}/${Relay.SERVICE}")
        val binder = Robolectric.buildService(ShortcutsRelay::class.java).create().get().onBind(Intent(Relay.ACTION))
        val sends = mutableListOf<Pair<Int, Boolean>>()
        MouseSideButtons.attach(this, enabled = { true }, send = { code, down -> sends.add(code to down) })
        try {
            assertEquals(1, key(binder, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
            assertEquals(1, key(binder, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
            assertEquals(listOf(MouseSideButtons.BTN_SIDE to true, MouseSideButtons.BTN_SIDE to false), sends)
        } finally {
            MouseSideButtons.detach(this)
        }
    }

    @Test fun theRelayLeavesMouseSideKeysToAndroidWhenTheSessionIsAway() {
        installCompanion()
        choose("${Relay.PACKAGE}/${Relay.SERVICE}")
        val binder = Robolectric.buildService(ShortcutsRelay::class.java).create().get().onBind(Intent(Relay.ACTION))
        val sends = mutableListOf<Pair<Int, Boolean>>()
        MouseSideButtons.attach(this, enabled = { false }, send = { code, down -> sends.add(code to down) })
        try {
            assertEquals(0, key(binder, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
            assertTrue(sends.isEmpty())
        } finally {
            MouseSideButtons.detach(this)
        }
    }
}
