package ru.restofleet.server.domain.report

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import ru.restofleet.server.domain.availability.Window
import ru.restofleet.server.domain.fake.World
import ru.restofleet.server.domain.incident.IncidentKind
import ru.restofleet.server.domain.restaurant.Restaurant
import ru.restofleet.server.domain.restaurant.RestaurantId

/** Отчёты в CSV (реш. 622): столбцы, окно в зоне ресторана, защита от формул в названиях. */
class ReportTablesTest {
    private val restaurant = Restaurant(
        RestaurantId("r-1"), "MSK-001", "=HYPERLINK(\"x\")", "Москва", "ул. 1", "Europe/Moscow", 1, 1,
    )
    private val window = Window(1_800_000_000_000L, 1_800_003_600_000L)

    @Test
    fun `restaurants report has one line per restaurant with the window in its zone`() {
        val csv = CsvWriter.write(
            ReportTables.restaurants(Report(window, listOf(RestaurantAvailabilityRow(restaurant, 3, 0.5, null)))),
        )

        assertThat(csv.split("\r\n")[0]).isEqualTo(
            "\uFEFFКод ресторана;Ресторан;Начало;Конец;Устройств;Доля online устройств;Доступность бэкенда (api)",
        )
        assertThat(csv.split("\r\n")[1]).isEqualTo(
            "MSK-001;\"'=HYPERLINK(\"\"x\"\")\";2027-01-15T11:00:00+03:00;2027-01-15T12:00:00+03:00;3;0,5000;",
        )
    }

    @Test
    fun `problem devices and backend reports keep their columns`() {
        val device = ProblemDeviceRow(World.deviceId("d-1"), null, restaurant, 2, 30)
        val backendRow = BackendRow(restaurant, 0.99, 450, mapOf(IncidentKind.BACKEND_LOCAL to 2))

        val devices = ReportTables.problemDevices(Report(window, listOf(device)))
        val backend = ReportTables.backend(Report(window, listOf(backendRow)))

        assertThat(devices.header).containsExactly(
            "Устройство", "Имя", "Код ресторана", "Ресторан", "Начало", "Конец", "Тревог", "Минут offline",
        ).inOrder()
        assertThat(devices.rows.single().map(CsvWriter::cell).takeLast(2)).containsExactly("2", "30").inOrder()
        assertThat(backend.header).hasSize(6 + IncidentKind.entries.size)
        assertThat(backend.rows.single().map(CsvWriter::cell).drop(4)).containsExactly(
            "0,9900", "450", *IncidentKind.entries.map { if (it == IncidentKind.BACKEND_LOCAL) "2" else "0" }
                .toTypedArray(),
        ).inOrder()
    }
}
