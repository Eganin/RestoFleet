package ru.restofleet.console.core.common

import java.time.ZoneId

actual object TimeZones {
    private val ids: List<String> by lazy { ZoneId.getAvailableZoneIds().sorted() }

    actual fun all(): List<String> = ids

    actual fun isKnown(id: String): Boolean = id in ids
}
