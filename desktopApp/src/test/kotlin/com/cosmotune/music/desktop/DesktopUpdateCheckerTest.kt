package com.cosmotune.music.desktop

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopUpdateCheckerTest {
    private val withoutIntel = listOf("Cosmotune-macos-arm64.zip", "Cosmotune-windows-x64.msi", "Cosmotune-linux-x86_64.AppImage")

    @Test
    fun anIntelMacIsNotOfferedAReleaseThatHasNoBuildForIt() {
        assertFalse(DesktopUpdateChecker.releaseHasBuildFor(withoutIntel, isMac = true, osArch = "x86_64"))
        assertTrue(DesktopUpdateChecker.releaseHasBuildFor(withoutIntel + "Cosmotune-macos-x64.zip", isMac = true, osArch = "x86_64"))
    }

    @Test
    fun otherMachinesAreOfferedEveryRelease() {
        assertTrue(DesktopUpdateChecker.releaseHasBuildFor(withoutIntel, isMac = true, osArch = "aarch64"))
        assertTrue(DesktopUpdateChecker.releaseHasBuildFor(withoutIntel, isMac = false, osArch = "amd64"))
    }
}
