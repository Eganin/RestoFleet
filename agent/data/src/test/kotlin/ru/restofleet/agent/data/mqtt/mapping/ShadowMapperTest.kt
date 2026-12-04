package ru.restofleet.agent.data.mqtt.mapping

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import ru.restofleet.agent.domain.model.KioskSpec
import ru.restofleet.agent.domain.model.ProbeKind
import ru.restofleet.agent.domain.model.ProbeTarget
import ru.restofleet.agent.domain.model.Thresholds
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.kernel.errorOrNull
import ru.restofleet.shared.kernel.getOrNull
import ru.restofleet.shared.protocol.dto.ShadowDesiredDto
import ru.restofleet.shared.shadow.WorkInterval
import ru.restofleet.shared.shadow.WorkSchedule

class ShadowMapperTest {
    private val expectedProbes = listOf(
        ProbeTarget("api", "https://api.company.example/health", 5000, intervalSec = 30, failThreshold = 3),
        ProbeTarget("kds", "https://kitchen.company.example/", 5000, intervalSec = 60, failThreshold = 3),
        ProbeTarget("ref", "https://reference.example/", 5000, intervalSec = 60, failThreshold = 3, reference = true),
    )

    @Test
    fun fixtureMapsToThreeProbesAndVersion12() {
        val shadow = ShadowMapper.fromDto(Fixtures.decode("shadow-desired", ShadowDesiredDto.serializer()))

        assertThat(shadow.version).isEqualTo(12)
        assertThat(shadow.telemetryIntervalSec).isEqualTo(30)
        assertThat(shadow.watchedApps).containsExactly("com.android.chrome")
        assertThat(shadow.probes).containsExactlyElementsIn(expectedProbes).inOrder()
    }

    @Test
    fun expectedStatusIsCarriedToTheDomain() {
        // FR-AG-30, реш. 219: агент обязан вернуть поле в reported, иначе delta тени не опустеет
        val dto = Fixtures.decode("shadow-desired-expected-status", ShadowDesiredDto.serializer())

        val shadow = ShadowMapper.fromDto(dto)

        assertThat(shadow.probes.single().expectedStatus).isEqualTo(204)
    }

    @Test
    fun thresholdsAreKeptForTheReportedEcho() {
        val shadow = ShadowMapper.fromDto(Fixtures.decode("shadow-desired", ShadowDesiredDto.serializer()))

        assertThat(shadow.thresholds).isEqualTo(Thresholds(batteryLowPct = 20, tempHighC = 45.0, fgAbsentMin = 10))
    }

    @Test
    fun payloadIsParsedFromBytes() {
        val shadow = ShadowMapper.parse(Fixtures.text("shadow-desired").toByteArray()).getOrNull()

        assertThat(shadow!!.version).isEqualTo(12)
        assertThat(shadow.probes).hasSize(3)
    }

    @Test
    fun unknownFieldsAreIgnored() {
        val withExtra = Fixtures.text("shadow-desired").replaceFirst("{", """{ "futureField": {"a": 1}, """)

        val shadow = ShadowMapper.parse(withExtra.toByteArray()).getOrNull()

        assertThat(shadow!!.version).isEqualTo(12)
        assertThat(shadow.probes).hasSize(3)
    }

    @Test
    fun nonHttpProbesAreSkippedBecauseAgentOnlyProbesHttps() {
        val http = "\"type\": \"http\", \"url\": \"https://kitchen"
        val tcp = Fixtures.text("shadow-desired").replace(http, http.replace("http\"", "tcp\""))

        val shadow = ShadowMapper.parse(tcp.toByteArray()).getOrNull()

        assertThat(shadow!!.probes.map { it.id }).containsExactly("api", "ref").inOrder()
    }

    @Test
    fun brokenJsonIsFailureNotException() {
        val result = ShadowMapper.parse("{ not json".toByteArray())

        assertThat(result).isInstanceOf(Outcome.Failure::class.java)
        assertThat(result.errorOrNull()!!.code).isEqualTo("invalid_payload")
    }

    @Test
    fun missingRequiredFieldIsFailure() {
        assertThat(ShadowMapper.parse("""{"version": 1}""".toByteArray()).errorOrNull()).isNotNull()
    }

    @Test
    fun diplomaFieldsAreCarriedToTheDomain() {
        val shadow = ShadowMapper.fromDto(Fixtures.decode("shadow-desired-diploma", ShadowDesiredDto.serializer()))

        assertThat(shadow.timezone).isEqualTo("Europe/Moscow")
        assertThat(shadow.kiosk).isEqualTo(KioskSpec(true, "com.android.chrome", "https://kitchen.company.example/"))
        assertThat(shadow.allowedApps).containsExactly("com.android.chrome", "com.android.settings").inOrder()
        assertThat(shadow.workHours).isEqualTo(
            WorkSchedule(
                mapOf(
                    "mon" to listOf(WorkInterval("09:00", "22:00")),
                    "fri" to listOf(WorkInterval("09:00", "02:00")),
                ),
            ),
        )
    }

    @Test
    fun gatewayTargetIsKeptAndTcpIsSkipped() {
        // AG-36: цель gateway без url проходит в домен; tcp агент не проверяет
        val shadow = ShadowMapper.fromDto(Fixtures.decode("shadow-desired-diploma", ShadowDesiredDto.serializer()))

        assertThat(shadow.probes.map { it.id to it.kind })
            .containsExactly("api" to ProbeKind.HTTP, "gw" to ProbeKind.GATEWAY)
        assertThat(shadow.probes.last().url).isEmpty()
    }

    @Test
    fun shadowOfThePracticeStageHasNoDiplomaFields() {
        val shadow = ShadowMapper.fromDto(Fixtures.decode("shadow-desired", ShadowDesiredDto.serializer()))

        assertThat(shadow.kiosk).isNull()
        assertThat(shadow.allowedApps).isNull()
        assertThat(shadow.workHours).isNull()
        assertThat(shadow.timezone).isNull()
    }
}
