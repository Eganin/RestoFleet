package ru.restofleet.agent.domain.usecase

import ru.restofleet.agent.domain.model.MessageKind
import ru.restofleet.agent.domain.model.OutgoingMessage
import ru.restofleet.agent.domain.port.Outbox
import ru.restofleet.agent.domain.port.TelemetryAggregator
import ru.restofleet.agent.domain.outbox.OutboxLock

/**
 * Агрегация старой телеметрии при заполнении буфера (AG-77, ДМ12.1): если outbox заполнен больше чем на
 * [thresholdShare] вместимости, телеметрия в нём сворачивается в часовые записи (одна на час по `createdAt`, признак
 * `aggregated`) на месте самой старой записи часа — порядок досылки сохраняется. Текущий час не трогается (он ещё
 * пишется), события, `reported` и итоги команд — тоже. Час, который не свернулся (битая запись), остаётся как есть.
 * Возвращает число свёрнутых часов. Проход идёт под [OutboxLock], общим с досылкой (RV-7): свёртка не меняет
 * записи, пока досылка держит их пачку.
 */
class TelemetryCompactor(
    private val outbox: Outbox,
    private val aggregator: TelemetryAggregator,
    private val thresholdShare: Double = DEFAULT_THRESHOLD_SHARE,
    private val lock: OutboxLock = OutboxLock(),
) {
    suspend operator fun invoke(): Int = lock.withLock {
        val capacity = outbox.capacity
        val size = outbox.size()
        val full = capacity != Int.MAX_VALUE && size > capacity * thresholdShare
        if (full) compact(outbox.peek(size, MessageKind.TELEMETRY)) else 0
    }

    private suspend fun compact(telemetry: List<Pair<Long, OutgoingMessage>>): Int {
        val currentHour = telemetry.maxOfOrNull { hourOf(it.second) }
        var compacted = 0
        telemetry.groupBy { hourOf(it.second) }
            .filterKeys { it != currentHour }
            .filterValues { it.size > 1 }
            .forEach { (_, records) ->
                val oldest = records.first().second
                aggregator.aggregate(records.map { it.second.payload })?.let { payload ->
                    outbox.replace(records.map { it.first }, oldest.copy(payload = payload, qos = AGGREGATED_QOS))
                    compacted++
                }
            }
        return compacted
    }

    private fun hourOf(m: OutgoingMessage): Long = m.createdAt / HOUR_MS

    companion object {
        const val DEFAULT_THRESHOLD_SHARE = 0.8
        private const val HOUR_MS = 3_600_000L

        /** Досылка буфера — QoS 1 (ТЗ 7.1). */
        private const val AGGREGATED_QOS = 1
    }
}
