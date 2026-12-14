package com.cosmotune.music.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControllerAccessTest {
    private fun allowed(name: String, uid: Int = 10_345, trusted: Boolean = false, car: Boolean = false, granted: Boolean = false) =
        isControllerAllowed(name, "com.cosmotune.music", uid, trusted, car, granted)

    @Test fun `this app, the system, cars and watches may connect`() {
        assertTrue(allowed("com.cosmotune.music"))
        assertTrue(allowed("com.android.systemui"))
        assertTrue(allowed("vendor.bluetooth", uid = 1_002))
        assertTrue(allowed("com.google.android.projection.gearhead"))
        assertTrue(allowed("vendor.car", car = true))
        assertTrue(allowed("vendor.trusted", trusted = true))
    }

    @Test fun `an app the listener gave notification access may connect`() = assertTrue(allowed("app.edgepanel", granted = true))

    @Test fun `any other app is turned away, for a second user of the phone too`() {
        assertFalse(allowed("com.example.other"))
        assertFalse(allowed("com.example.other", uid = 1_010_345))
    }
}
