package ru.restofleet.agent.domain.usecase

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.agent.domain.fake.FakeOutbox
import ru.restofleet.agent.domain.model.MessageKind
import ru.restofleet.agent.domain.model.OutgoingMessage
import ru.restofleet.agent.domain.port.TelemetryAggregator

/** AG-77: при заполнении > 80 % старая телеметрия сворачивается по часам на месте; прочее не трогается. */
class TelemetryCompactorTest {
    private val hour = 3_600_000L
    private val outbox = object : FakeOutboxWithCapacity(10) {}
    private val aggregator = TelemetryAggregator { payloads ->
        val texts = payloads.map { String(it) }
        if ("bad" in texts) null else "agg(${texts.joinToString(",")})".toByteArray()
    }
    private val compactor = TelemetryCompactor(outbox, aggregator)

    private suspend fun add(kind: MessageKind, payload: String, at: Long) =
        outbox.enqueue(OutgoingMessage(kind, payload.toByteArray(), 0, createdAt = at))

    private fun contents() = outbox.peekAllInOrder().map { "${it.kind}:${String(it.payload)}:q${it.qos}" }

    @Test
    fun belowThresholdNothingChanges() = runTest {
        repeat(8) { add(MessageKind.TELEMETRY, "t$it", it * 60_000L) }

        assertThat(compactor()).isEqualTo(0)
        assertThat(outbox.size()).isEqualTo(8)
    }

    @Test
    fun aboveThresholdOldHoursCollapseInPlaceAndOtherKindsStay() = runTest {
        add(MessageKind.TELEMETRY, "a1", 0)
        add(MessageKind.EVENT, "e1", 1)
        add(MessageKind.TELEMETRY, "a2", 2)
        add(MessageKind.TELEMETRY, "a3", 3)
        add(MessageKind.TELEMETRY, "b1", hour)
        add(MessageKind.COMMAND_RESULT, "r1", hour + 1)
        add(MessageKind.TELEMETRY, "b2", hour + 2)
        add(MessageKind.TELEMETRY, "c1", 2 * hour)
        add(MessageKind.TELEMETRY, "c2", 2 * hour + 1)

        assertThat(compactor()).isEqualTo(2)

        assertThat(contents()).containsExactly(
            "TELEMETRY:agg(a1,a2,a3):q1",
            "EVENT:e1:q0",
            "TELEMETRY:agg(b1,b2):q1",
            "COMMAND_RESULT:r1:q0",
            "TELEMETRY:c1:q0",
            "TELEMETRY:c2:q0",
        ).inOrder()
    }

    @Test
    fun singleRecordHoursAndUnaggregatableHoursStay() = runTest {
        add(MessageKind.TELEMETRY, "x1", 0)
        add(MessageKind.TELEMETRY, "bad", hour)
        add(MessageKind.TELEMETRY, "y2", hour + 1)
        repeat(6) { add(MessageKind.TELEMETRY, "now$it", 5 * hour + it) }

        assertThat(compactor()).isEqualTo(0)
        assertThat(outbox.size()).isEqualTo(9)
    }

    @Test
    fun outboxWithoutCapacityIsNeverCompacted() = runTest {
        val unlimited = FakeOutbox()
        repeat(20) { unlimited.enqueue(OutgoingMessage(MessageKind.TELEMETRY, ByteArray(0), 0, createdAt = it * hour)) }

        assertThat(TelemetryCompactor(unlimited, aggregator)()).isEqualTo(0)
    }
}

/** Outbox с вместимостью и заменой на месте (как Room: запись получает id самой старой). */
open class FakeOutboxWithCapacity(override val capacity: Int) : ru.restofleet.agent.domain.port.Outbox {
    private val records = sortedMapOf<Long, OutgoingMessage>()
    private var nextId = 1L

    fun peekAllInOrder(): List<OutgoingMessage> = records.values.toList()

    override suspend fun enqueue(m: OutgoingMessage) {
        records[nextId++] = m
    }

    override suspend fun peek(limit: Int): List<Pair<Long, OutgoingMessage>> =
        records.entries.sortedBy { it.value.kind.priority }.take(limit).map { it.key to it.value }

    override suspend fun peek(limit: Int, kind: MessageKind): List<Pair<Long, OutgoingMessage>> =
        records.entries.filter { it.value.kind == kind }.take(limit).map { it.key to it.value }

    override suspend fun remove(ids: List<Long>) {
        ids.forEach { records.remove(it) }
    }

    override suspend fun size(): Int = records.size

    override suspend fun replace(ids: List<Long>, m: OutgoingMessage) {
        ids.forEach { records.remove(it) }
        records[ids.min()] = m
    }
}
