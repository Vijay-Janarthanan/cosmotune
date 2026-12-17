package com.cosmotune.music.playback.audio.usb

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager

/** One short, bounded control transfer sequence per explicit gesture. Never detach the Android audio driver. */
internal object UsbDacControl {
    fun device(manager: UsbManager): UsbDevice? =
        manager.deviceList.values.singleOrNull { device ->
            (0 until device.interfaceCount).any { i ->
                val iface = device.getInterface(i)
                iface.interfaceClass == 1 && iface.interfaceSubclass == 2 &&
                    (0 until iface.endpointCount).any { e ->
                        val endpoint = iface.getEndpoint(e)
                        endpoint.type == 1 && endpoint.direction == 0
                    }
            }
        }

    fun access(manager: UsbManager, device: UsbDevice, direction: Int = 0): UsbVolume {
        check(UsbDacControl.device(manager)?.deviceId == device.deviceId && manager.hasPermission(device))
        val connection = checkNotNull(manager.openDevice(device))
        try {
            val unit = checkNotNull(UsbVolumeUnit.parse(connection.rawDescriptors))
            val read = if (unit.uac2) 1 else 0x81
            val current = connection.read(unit, read).signed16(0)
            val volume = if (unit.uac2) {
                val range = connection.read(unit, 2, 8)
                check(range.signed16(0) == 1) // Multiple non-contiguous ranges need device-specific handling.
                UsbVolume(current, range.signed16(2), range.signed16(4), range.signed16(6))
            } else {
                UsbVolume(
                    current, connection.read(unit, 0x82).signed16(0),
                    connection.read(unit, 0x83).signed16(0), connection.read(unit, 0x84).signed16(0),
                )
            }
            if (direction == 0) return volume
            val next = volume.next(direction)
            if (next == current) return volume
            val value = byteArrayOf(next.toByte(), (next shr 8).toByte())
            check(connection.controlTransfer(0x21, 1, 0x0200, unit.index, value, 2, 350) == 2)
            return volume.copy(current = connection.read(unit, read).signed16(0))
        } finally {
            connection.close()
        }
    }

    private fun UsbDeviceConnection.read(unit: UsbVolumeUnit, request: Int, size: Int = 2): ByteArray =
        ByteArray(size).also { data ->
            check(controlTransfer(0xa1, request, 0x0200, unit.index, data, size, 350) == size)
        }

    private fun ByteArray.signed16(offset: Int): Int = (this[offset].toInt() and 255) or (this[offset + 1].toInt() shl 8)
}
