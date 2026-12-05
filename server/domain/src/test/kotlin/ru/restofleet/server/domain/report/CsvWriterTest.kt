package ru.restofleet.server.domain.report

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/** CSV отчётов (реш. 622): RFC 4180, `;`, BOM, защита от формул, ISO 8601 в зоне ресторана. */
class CsvWriterTest {

    @Test
    fun `cells are quoted, escaped and protected from formulas`() {
        val cases = listOf(
            CsvCell.Text("Кухня-1") to "Кухня-1",
            CsvCell.Text(null) to "",
            CsvCell.Text("") to "",
            CsvCell.Text("a;b") to "\"a;b\"",
            CsvCell.Text("say \"hi\"") to "\"say \"\"hi\"\"\"",
            CsvCell.Text("line\nbreak") to "\"line\nbreak\"",
            CsvCell.Text("=SUM(A1:A2)") to "'=SUM(A1:A2)",
            CsvCell.Text("+7 900") to "'+7 900",
            CsvCell.Text("-1") to "'-1",
            CsvCell.Text("@cmd") to "'@cmd",
            CsvCell.Text("\tx") to "'\tx",
            CsvCell.Text("\rx") to "\"'\rx\"",
            CsvCell.Text("=a;b") to "\"'=a;b\"",
            CsvCell.Text("a=b") to "a=b",
            CsvCell.Integer(-5) to "-5",
            CsvCell.Integer(null) to "",
            CsvCell.Ratio(0.75) to "0,7500",
            CsvCell.Ratio(1.0 / 3) to "0,3333",
            CsvCell.Ratio(null) to "",
            CsvCell.Time(1_800_000_000_000L, "Europe/Moscow") to "2027-01-15T11:00:00+03:00",
            CsvCell.Time(1_800_000_000_000L, "Asia/Yekaterinburg") to "2027-01-15T13:00:00+05:00",
            CsvCell.Time(1_800_000_000_000L, "Mars/Olympus") to "2027-01-15T08:00:00Z",
        )

        cases.forEach { (cell, expected) ->
            assertWithMessage("$cell").that(CsvWriter.cell(cell)).isEqualTo(expected)
        }
    }

    @Test
    fun `document starts with BOM, separates by semicolon and ends lines with CRLF`() {
        val table = CsvTable(
            header = listOf("Код", "Доля"),
            rows = listOf(
                listOf(CsvCell.Text("MSK-001"), CsvCell.Ratio(0.5)),
                listOf(CsvCell.Text("=1+1"), CsvCell.Ratio(null)),
            ),
        )

        assertThat(CsvWriter.write(table)).isEqualTo("\uFEFFКод;Доля\r\nMSK-001;0,5000\r\n'=1+1;\r\n")
        assertThat(CsvWriter.write(CsvTable(listOf("a"), emptyList()))).isEqualTo("\uFEFFa\r\n")
    }
}
