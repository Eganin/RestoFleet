package ru.restofleet.console.core.common

import java.time.Instant
import java.time.ZoneId

actual object TimeZones {
    private val ids: List<String> by lazy { ZoneId.getAvailableZoneIds().sorted() }

    actual fun all(): List<String> = ids

    actual fun isKnown(id: String): Boolean = id in ids

    actual fun offsetMinutes(epochMs: Long): Int =
        ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(epochMs)).totalSeconds / SECONDS_PER_MINUTE

    private const val SECONDS_PER_MINUTE = 60
}
