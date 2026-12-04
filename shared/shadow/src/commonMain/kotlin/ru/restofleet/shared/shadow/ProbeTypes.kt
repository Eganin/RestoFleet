package ru.restofleet.shared.shadow

/** Типы целей `desired.probes[].type` (ТЗ 7.2, FR-AG-30, AG-36). */
object ProbeTypes {
    const val HTTP = "http"
    const val TCP = "tcp"

    /** Шлюз сети устройства (AG-36, реш. 633): адрес определяет агент, `url` пустой. */
    const val GATEWAY = "gateway"

    val ALL: Set<String> = setOf(HTTP, TCP, GATEWAY)
}
