package com.cosmotune.music.playback.audio

import com.cosmotune.music.playback.audio.usb.UsbBuffering
import com.cosmotune.music.playback.audio.usb.UsbVolume
import com.cosmotune.music.playback.audio.usb.UsbVolumeUnit
import org.junit.Assert.*
import org.junit.Test

class UsbDacControlTest {
    private val ac2 = byteArrayOf(9, 4, 3, 0, 0, 1, 1, 0x20, 0)
    private val input = byteArrayOf(17, 0x24, 2, 1, 1, 1, 0, 9, 2, 3, 0, 0, 0, 0, 0, 0, 0)
    private val feature = byteArrayOf(18, 0x24, 6, 2, 1, 12, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)
    private val output = byteArrayOf(12, 0x24, 3, 4, 2, 3, 0, 2, 9, 0, 0, 0)

    @Test fun onlyWritableMasterOnThePlaybackPathIsSelected() {
        val chain = ac2 + input + feature + output
        val unit = UsbVolumeUnit.parse(chain)
        assertEquals(UsbVolumeUnit(3, 2, true), unit)
        assertEquals(0x0203, unit?.index)
        assertNull(UsbVolumeUnit.parse(ac2 + input + feature.copyOf().apply { this[5] = 4 } + output))
        assertNull(UsbVolumeUnit.parse(ac2 + input.copyOf().apply { this[5] = 2 } + feature + output))
        assertNull(UsbVolumeUnit.parse(ac2 + input + feature + output.copyOf().apply { this[7] = 7 }))
        assertNull(UsbVolumeUnit.parse(chain.copyOf(chain.size - 1)))
        assertNull(UsbVolumeUnit.parse(byteArrayOf(0, 0) + chain))
    }

    @Test fun versionOneHasASingleVolumeControlBit() {
        val ac1 = ac2.copyOf().apply { this[7] = 0 }
        val legacy = byteArrayOf(10, 0x24, 6, 2, 1, 1, 2, 0, 0, 0)
        assertEquals(UsbVolumeUnit(3, 2, false), UsbVolumeUnit.parse(ac1 + input + legacy + output))
    }

    @Test fun noBoostAndStepsAreBoundedByTheDeviceRange() {
        val base = UsbVolume(-256, -512, 512, 128)
        assertEquals(-128, base.next(1))
        assertEquals(-384, base.next(-1))
        assertEquals(-512, base.copy(current = -512).next(-1))
        assertEquals(0, base.copy(current = 0).next(1))
        assertTrue(runCatching { base.copy(resolution = 0) }.isFailure)
        assertTrue(runCatching { base.copy(resolution = 512) }.isFailure)
    }

    @Test fun pcmBufferRespectsHardwareMinimumFrameAlignmentAndSpeed() {
        assertEquals(8000, UsbBuffering.size(0, 1024, 8000, 8, 48000, 1.0))
        assertEquals(38_400, UsbBuffering.size(100, 1024, 8000, 8, 48000, 1.0))
        assertEquals(76_800, UsbBuffering.size(100, 1024, 8000, 8, 48000, 2.0))
        assertEquals(38_408, UsbBuffering.size(100, 38401, 8000, 8, 48000, 1.0))
        assertEquals(8000, UsbBuffering.size(100, 1024, 8000, 0, 48000, 1.0))
    }
}
