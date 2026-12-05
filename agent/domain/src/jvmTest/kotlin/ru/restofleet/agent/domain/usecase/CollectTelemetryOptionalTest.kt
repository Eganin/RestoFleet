package ru.restofleet.agent.domain.usecase

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.agent.domain.fake.FakeTelemetrySource
import ru.restofleet.agent.domain.model.HardwareTemps
import ru.restofleet.agent.domain.model.LightLevel
import ru.restofleet.agent.domain.model.Reading
import ru.restofleet.agent.domain.model.UnavailableReason
import ru.restofleet.shared.kernel.Clock

/** ДМ12.5: освещённость и температуры под DO — необязательные поля; нет датчика или роли — поля нет, это не сбой. */
class CollectTelemetryOptionalTest {
    private var light: Reading<LightLevel> = Reading.Available(LightLevel(120f))
    private var temps: Reading<HardwareTemps> = Reading.Available(HardwareTemps(listOf(41f), listOf(35f), emptyList()))
    private val source = object : ru.restofleet.agent.domain.port.TelemetrySource by FakeTelemetrySource() {
        override suspend fun light() = light
        override suspend fun hardwareTemps() = temps
    }
    private val collect = CollectTelemetry(source, Clock { 1 }, { 1 })

    @Test
    fun availableSensorsAreInTheSnapshot() = runTest {
        val snapshot = collect(emptyList())

        assertThat(snapshot.light).isEqualTo(LightLevel(120f))
        assertThat(snapshot.hwTemps!!.cpuC).containsExactly(41f)
    }

    @Test
    fun missingSensorOrRoleIsNotAFailure() = runTest {
        light = Reading.Unavailable(UnavailableReason.NoSensor)
        temps = Reading.Unavailable(UnavailableReason.RequiresDeviceOwner)

        val snapshot = collect(emptyList())

        assertThat(snapshot.light).isNull()
        assertThat(snapshot.hwTemps).isNull()
        assertThat(snapshot.unavailable).doesNotContainKey("light")
        assertThat(snapshot.unavailable).doesNotContainKey("hwTemps")
    }

    @Test
    fun realFailureStaysVisible() = runTest {
        light = Reading.Unavailable(UnavailableReason.Failed("no reading in 3 s"))

        assertThat(collect(emptyList()).unavailable["light"]).isEqualTo(UnavailableReason.Failed("no reading in 3 s"))
    }
}
