package ru.restofleet.agent.data.outbox

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import ru.restofleet.shared.protocol.RfJson
import ru.restofleet.shared.protocol.dto.BatteryDto
import ru.restofleet.shared.protocol.dto.LightDto
import ru.restofleet.shared.protocol.dto.MemoryDto
import ru.restofleet.shared.protocol.dto.NetDto
import ru.restofleet.shared.protocol.dto.StorageDto
import ru.restofleet.shared.protocol.dto.TelemetryDto
import ru.restofleet.shared.protocol.dto.ThermalDto

/** AG-77: часовая свёртка — средние числовых полей, остальное последнего образца, признак `aggregated`. */
class JsonTelemetryAggregatorTest {
    private val aggregator = JsonTelemetryAggregator()

    private fun sample(
        seq: Long,
        level: Int,
        rssi: Int?,
        temp: Double?,
        lux: Double?,
        charging: Boolean,
    ) = TelemetryDto(
        ts = 1_000 * seq,
        seq = seq,
        battery = BatteryDto(level, charging, "ac", temp),
        thermal = ThermalDto("NONE", 0.1 * seq),
        net = NetDto("wifi", rssi, true, "Kitchen"),
        storage = StorageDto(100 * seq),
        memory = MemoryDto(10 * seq),
        foregroundApp = "app$seq",
        light = lux?.let(::LightDto),
    )

    private fun encode(dto: TelemetryDto) = RfJson.encodeToString(TelemetryDto.serializer(), dto).encodeToByteArray()

    @Test
    fun numbersAreAveragedAndTheRestIsTakenFromTheLastSample() {
        val payloads = listOf(
            sample(1, 80, -50, 30.0, 100.0, false),
            sample(2, 70, null, null, null, false),
            sample(3, 60, -70, 40.0, 300.0, true),
        ).map(::encode)

        val bytes = aggregator.aggregate(payloads)!!
        val json = RfJson.parseToJsonElement(bytes.decodeToString()).jsonObject
        val dto = RfJson.decodeFromString(TelemetryDto.serializer(), bytes.decodeToString())

        assertThat(json["aggregated"]).isEqualTo(JsonPrimitive(true))
        assertThat(json["samples"]).isEqualTo(JsonPrimitive(3))
        assertThat(dto.aggregated).isTrue()
        assertThat(dto.samples).isEqualTo(3)
        assertThat(dto.seq).isEqualTo(3)
        assertThat(dto.ts).isEqualTo(3_000)
        assertThat(dto.battery).isEqualTo(BatteryDto(70, true, "ac", 35.0))
        assertThat(dto.net!!.rssi).isEqualTo(-60)
        assertThat(dto.thermal!!.headroom).isWithin(1e-9).of(0.2)
        assertThat(dto.storage!!.freeMb).isEqualTo(200)
        assertThat(dto.memory!!.availMb).isEqualTo(20)
        assertThat(dto.light!!.lux).isEqualTo(200.0)
        assertThat(dto.foregroundApp).isEqualTo("app3")
    }

    @Test
    fun anAlreadyAggregatedRecordCountsWithItsSamples() {
        val earlier = sample(1, 80, -50, 30.0, 100.0, false).copy(aggregated = true, samples = 5)
        val payloads = listOf(earlier, sample(2, 70, -60, 30.0, 100.0, false)).map(::encode)

        val dto = RfJson.decodeFromString(TelemetryDto.serializer(), aggregator.aggregate(payloads)!!.decodeToString())

        assertThat(dto.samples).isEqualTo(6)
    }

    @Test
    fun brokenOrEmptyInputIsNotAggregated() {
        assertThat(aggregator.aggregate(listOf("{ broken".encodeToByteArray()))).isNull()
        assertThat(aggregator.aggregate(listOf("""{"seq":1}""".encodeToByteArray()))).isNull()
        assertThat(aggregator.aggregate(emptyList())).isNull()
    }

    @Test
    fun samplesWithoutOptionalSectionsStayWithout() {
        val bare = TelemetryDto(ts = 1, seq = 1)

        val dto = RfJson.decodeFromString(
            TelemetryDto.serializer(),
            aggregator.aggregate(listOf(encode(bare), encode(bare.copy(seq = 2))))!!.decodeToString(),
        )

        assertThat(dto.battery).isNull()
        assertThat(dto.net).isNull()
        assertThat(dto.seq).isEqualTo(2)
    }
}
