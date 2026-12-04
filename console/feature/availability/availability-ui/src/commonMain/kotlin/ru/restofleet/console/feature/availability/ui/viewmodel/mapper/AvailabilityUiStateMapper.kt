package ru.restofleet.console.feature.availability.ui.viewmodel.mapper

import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.common.TimeZones
import ru.restofleet.console.feature.availability.domain.AvailabilityAnalysis
import ru.restofleet.console.feature.availability.domain.AvailabilityLevel
import ru.restofleet.console.feature.availability.domain.AvailabilityMap
import ru.restofleet.console.feature.availability.domain.AvailabilityPeriod
import ru.restofleet.console.feature.availability.domain.AvailabilityTarget
import ru.restofleet.console.feature.availability.domain.LocalTime
import ru.restofleet.console.feature.availability.ui.viewmodel.AvailabilitySession
import ru.restofleet.console.feature.availability.ui.viewmodel.AvailabilityUiState
import ru.restofleet.console.feature.availability.ui.viewmodel.CellUi
import ru.restofleet.console.feature.availability.ui.viewmodel.ChipUi
import ru.restofleet.console.feature.availability.ui.viewmodel.HeatRowUi
import ru.restofleet.console.feature.availability.ui.viewmodel.IncidentUi
import ru.restofleet.console.feature.availability.ui.viewmodel.LegendUi
import ru.restofleet.console.feature.availability.ui.viewmodel.TileUi
import kotlin.math.roundToInt

/** [offset] — смещение местного пояса в минутах на момент времени: подписи колонок показываются по местному времени. */
class AvailabilityUiStateMapper(private val offset: (Long) -> Int = TimeZones::offsetMinutes) {
    fun map(s: AvailabilitySession): AvailabilityUiState {
        val map = s.map
        return AvailabilityUiState(
            targets = AvailabilityTarget.entries.map { ChipUi(it.wire, it.title, it == s.target) },
            periods = AvailabilityPeriod.entries.map { ChipUi(it.name, it.title, it == s.period) },
            tiles = map?.let { tiles(it, s) }.orEmpty(),
            rows = map?.rows?.map { row ->
                HeatRowUi(
                    "${row.name} · ${row.code}",
                    row.buckets.map { AvailabilityAnalysis.level(it.upRatio).ordinal },
                    AvailabilityAnalysis.incidentBands(row, map.from, map.to, s.loadedAt),
                )
            }.orEmpty(),
            columnLabels = map?.let(::columnLabels).orEmpty(),
            legend = LEGEND,
            cell = if (map != null) s.cell?.let { cell(map, s, it.row, it.column) } else null,
            selected = s.cell.takeIf { map != null },
            loading = s.loading,
            errorText = s.error?.let(::errorText),
            emptyText = if (map != null && map.rows.isEmpty()) "Нет данных за период" else null,
        )
    }

    private fun tiles(map: AvailabilityMap, s: AvailabilitySession): List<TileUi> {
        val sum = AvailabilityAnalysis.summary(map, s.loadedAt)
        return listOf(
            TileUi("Доступность ${map.target.title}", sum.upRatio?.let { percent(it) } ?: "—", "взвешено по числу проверок"),
            TileUi("p95 ответа", sum.worstP95Ms?.let { "$it мс" } ?: "—", "худшая корзина"),
            TileUi("Инцидентов", sum.incidents.toString(), "за ${s.period.title}"),
            TileUi("Суммарный простой", "${sum.downtimeMin} мин", "по различным инцидентам"),
        )
    }

    private fun columnLabels(map: AvailabilityMap): List<String> {
        val first = map.rows.firstOrNull()?.buckets.orEmpty()
        val daily = map.bucketSec >= SECONDS_PER_DAY
        return first.map { if (daily) LocalTime.dayMonth(it.ts, offset(it.ts)) else LocalTime.hhmm(it.ts, offset(it.ts)) }
    }

    private fun cell(map: AvailabilityMap, s: AvailabilitySession, row: Int, column: Int): CellUi? {
        val r = map.rows.getOrNull(row)
        val b = r?.buckets?.getOrNull(column) ?: return null
        val end = b.ts + map.bucketMs
        val o = offset(b.ts)
        return CellUi(
            title = "${r!!.name} · ${LocalTime.dayMonth(b.ts, o)} ${LocalTime.hhmm(b.ts, o)}–${LocalTime.hhmm(end, offset(end))}",
            ratioText = b.upRatio?.let { "Доступность ${percent(it)}" } ?: "Нет данных (закрыт или нет проб)",
            p95Text = b.p95Ms?.let { "p95 $it мс" } ?: "p95 —",
            samplesText = "Проверок: ${b.samples}",
            incidents = AvailabilityAnalysis.incidentsIn(r, b, map.bucketMs, s.loadedAt).map {
                val until = it.to?.let { t -> " до ${LocalTime.hhmm(t, offset(t))}" } ?: " · идёт"
                IncidentUi(it.id, "${kindText(it.kind)} · с ${LocalTime.hhmm(it.from, offset(it.from))}$until")
            },
        )
    }

    private fun percent(ratio: Double): String {
        val tenths = (ratio * PERCENT * TENTHS).roundToInt()
        return "${tenths / TENTHS}.${tenths % TENTHS} %"
    }

    private fun kindText(kind: String) = when (kind) {
        "degradation" -> "Деградация"
        "outage" -> "Недоступность"
        else -> kind
    }

    private fun errorText(e: ConsoleError) = when (e) {
        ConsoleError.Network -> "Нет связи с сервером"
        ConsoleError.Forbidden -> "Недостаточно прав для просмотра доступности"
        else -> "Не удалось загрузить доступность"
    }

    private companion object {
        const val SECONDS_PER_DAY = 86_400
        const val PERCENT = 100
        const val TENTHS = 10
        val LEGEND = listOf(
            LegendUi(AvailabilityLevel.Excellent.ordinal, "≥ 99"),
            LegendUi(AvailabilityLevel.Good.ordinal, "95–99"),
            LegendUi(AvailabilityLevel.Degraded.ordinal, "80–95"),
            LegendUi(AvailabilityLevel.Bad.ordinal, "< 80"),
            LegendUi(AvailabilityLevel.NoData.ordinal, "нет данных"),
        )
    }
}
