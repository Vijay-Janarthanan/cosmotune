package com.cosmotune.music.playback.audio.usb

/**
 * Only accept an unambiguous USB-stream -> volume unit -> output terminal chain.
 * The microphone may also have a feature unit. It must never receive playback writes.
 */
internal data class UsbVolumeUnit(val controlInterface: Int, val unitId: Int, val uac2: Boolean) {
    val index: Int get() = (unitId shl 8) or controlInterface

    companion object {
        fun parse(descriptors: ByteArray): UsbVolumeUnit? {
            var offset = 0
            var iface = -1
            var uac2 = false
            val inputs = mutableSetOf<Pair<Int, Int>>()
            val features = mutableMapOf<UsbVolumeUnit, Int>()
            val outputs = mutableSetOf<Pair<Int, Int>>()
            fun byte(i: Int) = descriptors[offset + i].toInt() and 255
            while (offset < descriptors.size) {
                if (descriptors.size - offset < 2) return null
                val size = byte(0)
                if (size < 2 || size > descriptors.size - offset) return null
                when (byte(1)) {
                    4 -> { // Standard interface descriptor
                        if (size < 9) return null
                        iface = if (byte(5) == 1 && byte(6) == 1 && byte(3) == 0 &&
                            (byte(7) == 0 || byte(7) == 0x20)) byte(2) else -1
                        uac2 = byte(7) == 0x20
                    }
                    0x24 -> if (iface >= 0 && size >= 4) {
                        val id = byte(3)
                        when (byte(2)) {
                            2 -> if (size >= 8 && byte(4) == 1 && byte(5) == 1) inputs.add(iface to id)
                            3 -> if (size >= 9 && byte(5) == 3) outputs.add(iface to byte(7))
                            6 -> {
                                // UAC2 two-bit access mode 11 is read/write. UAC1 uses one bit per selector.
                                val writable = if (uac2) size >= 10 && (byte(5) and 12) == 12
                                else size >= 8 && byte(5) in 1..(size - 7) && (byte(6) and 2) != 0
                                if (writable && id > 0) features[UsbVolumeUnit(iface, id, uac2)] = byte(4)
                            }
                        }
                    }
                }
                offset += size
            }
            return features.filter { (unit, input) ->
                (unit.controlInterface to input) in inputs && (unit.controlInterface to unit.unitId) in outputs
            }.keys.singleOrNull()
        }
    }
}

/** Signed USB class dB units (1/256 dB), with no amplification or unmute commands. */
internal data class UsbVolume(val current: Int, val minimum: Int, val maximum: Int, val resolution: Int) {
    init {
        require(minimum < maximum && current in minimum..maximum && current != Short.MIN_VALUE.toInt())
        require(resolution in 1..256 && (current - minimum) % resolution == 0)
    }

    fun next(direction: Int): Int {
        require(direction == -1 || direction == 1)
        val target = current + direction * resolution
        return target.takeIf {
            it in minimum..maximum && it > Short.MIN_VALUE.toInt() && (direction < 0 || it <= 0)
        } ?: current
    }
}
