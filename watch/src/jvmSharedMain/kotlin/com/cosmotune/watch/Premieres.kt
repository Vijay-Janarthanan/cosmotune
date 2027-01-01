package com.cosmotune.watch

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal actual fun localPremiere(epochMs: Long): String = formatPremiere(epochMs, ZoneId.systemDefault())

internal fun formatPremiere(epochMs: Long, zone: ZoneId): String =
    Instant.ofEpochMilli(epochMs).atZone(zone).format(DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm"))
