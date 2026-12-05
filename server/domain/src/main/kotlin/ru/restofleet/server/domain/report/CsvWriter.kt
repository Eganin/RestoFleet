package ru.restofleet.server.domain.report

import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Ячейка CSV: текст, целое, доля (4 знака, десятичная запятая) или момент времени в зоне ресторана. */
sealed interface CsvCell {
    data class Text(val value: String?) : CsvCell

    data class Integer(val value: Long?) : CsvCell

    data class Ratio(val value: Double?) : CsvCell

    /** [zone] — IANA-зона ресторана; неизвестная — UTC. */
    data class Time(val epochMs: Long, val zone: String) : CsvCell
}

/** Таблица отчёта: заголовок и строки одинаковой длины. */
data class CsvTable(val header: List<String>, val rows: List<List<CsvCell>>)

/**
 * CSV отчётов (FR-BE-55, реш. 622) — чистая функция: RFC 4180 (кавычки при `;`, `"`, CR, LF; кавычка удваивается;
 * строки — CRLF), разделитель `;` и десятичная запятая (русский Excel), UTF-8 с BOM, защита от формул — текст,
 * начинающийся с `= + - @ \t \r`, получает префикс `'`. Даты — ISO 8601 со смещением зоны ресторана.
 */
object CsvWriter {
    const val BOM = "\uFEFF"
    private const val SEPARATOR = ";"
    private const val LINE_END = "\r\n"
    private const val FORMULA_GUARD = "'"
    private val FORMULA_START = setOf('=', '+', '-', '@', '\t', '\r')
    private val NEEDS_QUOTES = charArrayOf(';', '"', '\r', '\n')
    private val ISO: DateTimeFormatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME

    fun write(table: CsvTable): String = buildString {
        append(BOM)
        append(table.header.joinToString(SEPARATOR) { cell(CsvCell.Text(it)) })
        append(LINE_END)
        table.rows.forEach { row ->
            append(row.joinToString(SEPARATOR) { cell(it) })
            append(LINE_END)
        }
    }

    fun cell(cell: CsvCell): String = when (cell) {
        is CsvCell.Text -> text(cell.value.orEmpty())
        is CsvCell.Integer -> cell.value?.toString().orEmpty()
        is CsvCell.Ratio -> cell.value?.let { String.format(Locale.ROOT, "%.4f", it).replace('.', ',') }.orEmpty()
        is CsvCell.Time -> ISO.format(
            Instant.ofEpochMilli(cell.epochMs).truncatedTo(ChronoUnit.SECONDS).atZone(zone(cell.zone)),
        )
    }

    private fun text(raw: String): String {
        val guarded = if (raw.isNotEmpty() && raw.first() in FORMULA_START) FORMULA_GUARD + raw else raw
        return if (guarded.indexOfAny(NEEDS_QUOTES) >= 0) "\"" + guarded.replace("\"", "\"\"") + "\"" else guarded
    }

    private fun zone(id: String): ZoneId = try {
        ZoneId.of(id)
    } catch (_: DateTimeException) {
        ZoneOffset.UTC
    }
}
