package ru.restofleet.console.core.common

/** Каталог часовых поясов платформы (IANA, `java.time` на jvm и android; реш. 623). */
expect object TimeZones {
    /** Все идентификаторы в алфавитном порядке. */
    fun all(): List<String>

    fun isKnown(id: String): Boolean
}
