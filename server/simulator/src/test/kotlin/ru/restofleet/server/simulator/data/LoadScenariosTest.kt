package ru.restofleet.server.simulator.data

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test
import ru.restofleet.server.simulator.data.scenario.YamlScenarioLoader
import ru.restofleet.server.simulator.domain.model.TransportMode
import ru.restofleet.server.simulator.domain.synthetic.ProbeMode

/**
 * Сценарии нагрузки `tools/load/scenarios` (ДМ13.2): строгий загрузчик, имя = файл, профиль 10 000 — телеметрия 30 с,
 * три цели проб раз в 60 с, удержание 10–15 мин, разгон 200/с, выборка команд для p95 доставки.
 */
class LoadScenariosTest {
    private val dir = File(System.getProperty("loadScenariosDir"))

    @Test
    fun `every load scenario parses and is named after its file`() {
        val files = dir.listFiles { f -> f.extension == "yaml" }!!.sorted()
        assertThat(files).isNotEmpty()
        files.forEach { file ->
            assertWithMessage(file.name).that(YamlScenarioLoader.load(file.toPath()).scenario.name)
                .isEqualTo(file.nameWithoutExtension)
        }
    }

    @Test
    fun `load 10k follows the plan profile`() {
        val scenario = YamlScenarioLoader.load(File(dir, "load-10k.yaml").toPath()).scenario

        assertThat(scenario.mode).isEqualTo(TransportMode.MQTT)
        assertThat(scenario.devices).isEqualTo(10_000)
        assertThat(scenario.telemetryIntervalSec).isEqualTo(30)
        assertThat(scenario.rampPerSec).isEqualTo(200)
        assertThat(scenario.durationSec).isIn(600..900)
        assertThat(scenario.probeMode).isEqualTo(ProbeMode.SYNTHETIC)
        assertThat(scenario.syntheticTargets.map { it.intervalSec }).containsExactly(60, 60, 60)
        assertThat(scenario.extendedTelemetry).isTrue()
        assertThat(scenario.commands!!.perMinute * scenario.durationSec / 60).isAtLeast(100)
    }
}
