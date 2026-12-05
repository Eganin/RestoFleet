package ru.restofleet.agent.domain.port

/**
 * Свёртка нескольких закодированных телеметрий одного часа в одну (AG-77): числовые поля — средние, строковые и
 * списки — последнего снимка, признак `aggregated` и число образцов. `null` — свернуть нельзя (битая запись).
 */
fun interface TelemetryAggregator {
    fun aggregate(payloads: List<ByteArray>): ByteArray?
}
