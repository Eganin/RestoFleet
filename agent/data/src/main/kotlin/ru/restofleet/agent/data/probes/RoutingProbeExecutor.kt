package ru.restofleet.agent.data.probes

import ru.restofleet.agent.domain.model.ProbeKind
import ru.restofleet.agent.domain.model.ProbeResult
import ru.restofleet.agent.domain.model.ProbeTarget
import ru.restofleet.agent.domain.port.ProbeExecutor

/**
 * Проба по виду цели (AG-36, ДМ12.3): `http` — [http] (OkHttp), `gateway` — TCP к шлюзу сети устройства
 * ([gateway], из Lab P3) с потолком `timeoutMs` цели; отказ доступа к локальной сети — `local_network_denied`.
 */
class RoutingProbeExecutor(
    private val http: ProbeExecutor,
    private val gateway: suspend (timeoutMs: Int) -> ProbeResult,
) : ProbeExecutor {
    override suspend fun probe(target: ProbeTarget): ProbeResult = when (target.kind) {
        ProbeKind.HTTP -> http.probe(target)
        ProbeKind.GATEWAY -> gateway(target.timeoutMs.coerceIn(1, Int.MAX_VALUE.toLong()).toInt())
            .copy(targetId = target.id)
    }
}
