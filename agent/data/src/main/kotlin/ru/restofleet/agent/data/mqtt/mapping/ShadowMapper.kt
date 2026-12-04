package ru.restofleet.agent.data.mqtt.mapping

import kotlinx.serialization.SerializationException
import ru.restofleet.agent.domain.model.DesiredShadow
import ru.restofleet.agent.domain.model.KioskSpec
import ru.restofleet.agent.domain.model.ProbeKind
import ru.restofleet.agent.domain.model.ProbeTarget
import ru.restofleet.agent.domain.model.Thresholds
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.protocol.RfJson
import ru.restofleet.shared.protocol.dto.KioskDto
import ru.restofleet.shared.protocol.dto.ProbeTargetDto
import ru.restofleet.shared.protocol.dto.ShadowDesiredDto

internal object ShadowMapper {
    /** Агент проверяет HTTPS-цели и шлюз (AG-36); цели другого типа (`tcp`) пропускаются. */
    fun fromDto(dto: ShadowDesiredDto): DesiredShadow = DesiredShadow(
        version = dto.version,
        telemetryIntervalSec = dto.telemetry.intervalSec,
        watchedApps = dto.watchedApps,
        probes = dto.probes.mapNotNull { probe -> kindOf(probe.type)?.let { probe.toDomain(it) } },
        thresholds = Thresholds(dto.thresholds.batteryLowPct, dto.thresholds.tempHighC, dto.thresholds.fgAbsentMin),
        workHours = dto.workHours?.toSchedule(),
        timezone = dto.timezone,
        kiosk = dto.kiosk?.let { KioskSpec(it.enabled, it.pkg, it.url) },
        allowedApps = dto.allowedApps,
    )

    /** Обратно в протокол (эхо `reported`): поля Д как пришли. */
    fun kioskDto(kiosk: KioskSpec?): KioskDto? = kiosk?.let { KioskDto(it.enabled, it.pkg, it.url) }

    /** Битый JSON и отсутствие обязательных полей — [InvalidPayload], исключение наружу не выходит. */
    fun parse(payload: ByteArray): Outcome<DesiredShadow, InvalidPayload> = try {
        Outcome.Success(fromDto(RfJson.decodeFromString(ShadowDesiredDto.serializer(), payload.decodeToString())))
    } catch (e: SerializationException) {
        Outcome.Failure(InvalidPayload("shadow/desired: ${e.message}"))
    }

    private fun kindOf(type: String): ProbeKind? = ProbeKind.entries.firstOrNull { it.code == type }

    private fun ProbeTargetDto.toDomain(kind: ProbeKind) = ProbeTarget(
        id = id,
        url = url,
        timeoutMs = timeoutMs,
        intervalSec = intervalSec,
        failThreshold = failThreshold,
        reference = reference,
        expectedStatus = expectedStatus,
        kind = kind,
    )
}
