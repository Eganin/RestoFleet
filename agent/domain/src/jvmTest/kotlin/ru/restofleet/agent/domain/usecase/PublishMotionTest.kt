package ru.restofleet.agent.domain.usecase

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.agent.domain.fake.CapturingPayloadEncoder
import ru.restofleet.agent.domain.fake.FakeBrokerSession
import ru.restofleet.agent.domain.fake.FakeMessagePublisher
import ru.restofleet.agent.domain.fake.FakeOutbox
import ru.restofleet.agent.domain.model.AgentEvent
import ru.restofleet.agent.domain.model.MotionKind
import ru.restofleet.shared.kernel.Clock

/** Ограничитель частоты `motion` (AG-45): не чаще раза в 5 мин на вид. */
class PublishMotionTest {
    private var now = 1_000_000L
    private val encoder = CapturingPayloadEncoder()
    private val publish = PublishMotion(
        PublishEvent(
            PublishOrBuffer(FakeBrokerSession(), FakeMessagePublisher(), FakeOutbox()),
            encoder,
            Clock { now },
        ),
        Clock { now },
    )

    private data class Row(val atMin: Long, val kind: MotionKind, val sent: Boolean)

    @Test
    fun rateIsLimitedPerKind() = runTest {
        val start = now
        val rows = listOf(
            Row(0, MotionKind.SIGNIFICANT, true),
            Row(0, MotionKind.FREE_FALL, true),
            Row(1, MotionKind.SIGNIFICANT, false),
            Row(4, MotionKind.FREE_FALL, false),
            Row(5, MotionKind.SIGNIFICANT, true),
            Row(9, MotionKind.SIGNIFICANT, false),
            Row(10, MotionKind.FREE_FALL, true),
            Row(10, MotionKind.SIGNIFICANT, true),
        )
        rows.forEach { row ->
            now = start + row.atMin * 60_000
            assertThat(publish(row.kind)).isEqualTo(row.sent)
        }

        assertThat(encoder.events.map { (it as AgentEvent.Motion).kind }).containsExactly(
            MotionKind.SIGNIFICANT, MotionKind.FREE_FALL, MotionKind.SIGNIFICANT, MotionKind.FREE_FALL,
            MotionKind.SIGNIFICANT,
        ).inOrder()
    }
}
