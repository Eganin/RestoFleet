package ru.restofleet.agent.data.probes

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.agent.domain.model.ProbeError
import ru.restofleet.agent.domain.model.ProbeKind
import ru.restofleet.agent.domain.model.ProbePhases
import ru.restofleet.agent.domain.model.ProbeResult
import ru.restofleet.agent.domain.model.ProbeTarget
import ru.restofleet.agent.domain.port.ProbeExecutor

/** AG-36: цель `gateway` идёт в пробу шлюза с её таймаутом и id, `http` — в HTTPS-исполнитель. */
class RoutingProbeExecutorTest {
    private fun result(id: String, error: ProbeError? = null) =
        ProbeResult(id, error == null, null, error, 5, ProbePhases(null, 5, null, null), 9)

    private val httpCalls = mutableListOf<String>()
    private val gatewayTimeouts = mutableListOf<Int>()
    private val sut = RoutingProbeExecutor(
        ProbeExecutor { httpCalls += it.id; result(it.id) },
    ) { timeout ->
        gatewayTimeouts += timeout
        result("gateway", ProbeError.LOCAL_NETWORK_DENIED)
    }

    @Test
    fun gatewayTargetUsesTheGatewayProbeWithItsIdAndTimeout() = runTest {
        val outcome = sut.probe(ProbeTarget("gw", "", 2_000, kind = ProbeKind.GATEWAY))

        assertThat(outcome.targetId).isEqualTo("gw")
        assertThat(outcome.error).isEqualTo(ProbeError.LOCAL_NETWORK_DENIED)
        assertThat(gatewayTimeouts).containsExactly(2_000)
        assertThat(httpCalls).isEmpty()
    }

    @Test
    fun httpTargetUsesTheHttpExecutor() = runTest {
        sut.probe(ProbeTarget("api", "https://api.example/", 5_000))

        assertThat(httpCalls).containsExactly("api")
        assertThat(gatewayTimeouts).isEmpty()
    }

    @Test
    fun hugeTimeoutIsClamped() = runTest {
        sut.probe(ProbeTarget("gw", "", Long.MAX_VALUE, kind = ProbeKind.GATEWAY))

        assertThat(gatewayTimeouts).containsExactly(Int.MAX_VALUE)
    }
}
