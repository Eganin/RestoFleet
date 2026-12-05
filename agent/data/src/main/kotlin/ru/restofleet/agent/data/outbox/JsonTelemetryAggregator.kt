package ru.restofleet.agent.data.outbox

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import ru.restofleet.agent.domain.port.TelemetryAggregator
import ru.restofleet.shared.protocol.RfJson
import ru.restofleet.shared.protocol.dto.BatteryDto
import ru.restofleet.shared.protocol.dto.TelemetryDto
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Часовая свёртка телеметрии буфера (AG-77, реш. 710): числовые показатели — средние по образцам, где они были
 * (уровень заряда, температура батареи, запас по нагреву, RSSI, свободная память и место, освещённость); `ts`, `seq`,
 * строковые поля, списки и состояние «заряжается» — последнего образца. К JSON добавляются `aggregated: true` и
 * `samples` (контракт A не знает этих полей — `ignoreUnknownKeys` на сервере; заявка A — реш. 710). Битая запись —
 * `null`, час не сворачивается.
 */
class JsonTelemetryAggregator : TelemetryAggregator {
    override fun aggregate(payloads: List<ByteArray>): ByteArray? =
        decode(payloads)?.takeIf { it.isNotEmpty() }?.let(::merge)

    @Suppress("SwallowedException") // битая запись — отказ свёртки
    private fun decode(payloads: List<ByteArray>): List<TelemetryDto>? = try {
        payloads.map { RfJson.decodeFromString(TelemetryDto.serializer(), it.decodeToString()) }
    } catch (e: SerializationException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    private fun merge(samples: List<TelemetryDto>): ByteArray {
        val last = samples.last()
        val lastLight = last.light
        val merged = last.copy(
            battery = last.battery?.let { battery -> mergeBattery(battery, samples.mapNotNull { it.battery }) },
            thermal = last.thermal?.copy(headroom = mean(samples.mapNotNull { it.thermal?.headroom })),
            net = last.net?.copy(rssi = mean(samples.mapNotNull { it.net?.rssi?.toDouble() })?.roundToInt()),
            storage = last.storage?.copy(freeMb = meanLong(samples.mapNotNull { it.storage?.freeMb }) ?: 0),
            memory = last.memory?.copy(availMb = meanLong(samples.mapNotNull { it.memory?.availMb }) ?: 0),
            light = lastLight?.copy(lux = mean(samples.mapNotNull { it.light?.lux }) ?: lastLight.lux),
        )
        val json = RfJson.encodeToJsonElement(TelemetryDto.serializer(), merged).jsonObject
        return JsonObject(json + (AGGREGATED to JsonPrimitive(true)) + (SAMPLES to JsonPrimitive(samples.size)))
            .toString().encodeToByteArray()
    }

    private fun mergeBattery(last: BatteryDto, all: List<BatteryDto>): BatteryDto = last.copy(
        level = mean(all.map { it.level.toDouble() })?.roundToInt() ?: last.level,
        tempC = mean(all.mapNotNull { it.tempC }),
    )

    private fun mean(values: List<Double>): Double? = values.takeIf { it.isNotEmpty() }?.average()

    private fun meanLong(values: List<Long>): Long? = mean(values.map(Long::toDouble))?.roundToLong()

    companion object {
        const val AGGREGATED = "aggregated"
        const val SAMPLES = "samples"
    }
}
