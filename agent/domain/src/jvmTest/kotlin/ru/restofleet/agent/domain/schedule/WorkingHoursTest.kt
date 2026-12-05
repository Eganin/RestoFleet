package ru.restofleet.agent.domain.schedule

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import ru.restofleet.agent.domain.model.DesiredShadow
import ru.restofleet.agent.domain.port.LocalMoment
import ru.restofleet.agent.domain.port.LocalTimeSource
import ru.restofleet.shared.shadow.WeekDay
import ru.restofleet.shared.shadow.WorkInterval
import ru.restofleet.shared.shadow.WorkSchedule

class WorkingHoursTest {
    private var moment: LocalMoment? = LocalMoment(WeekDay.MON, 10 * 60)
    private val zones = mutableListOf<String?>()
    private val hours = WorkingHours(LocalTimeSource { zone -> zones += zone; moment })
    private val schedule = WorkSchedule(mapOf("mon" to listOf(WorkInterval("09:00", "23:00"))))

    private fun shadow(workHours: WorkSchedule? = schedule, timezone: String? = "Europe/Moscow") =
        DesiredShadow(1, 30, emptyList(), emptyList(), workHours = workHours, timezone = timezone)

    @Test
    fun withoutShadowOrHoursTheRestaurantIsAlwaysOpen() {
        assertThat(hours.isOpen(null)).isTrue()
        assertThat(hours.isOpen(shadow(workHours = null))).isTrue()
        assertThat(zones).isEmpty()
    }

    @Test
    fun openAndClosedFollowTheScheduleInTheRestaurantZone() {
        assertThat(hours.isOpen(shadow())).isTrue()
        moment = LocalMoment(WeekDay.MON, 23 * 60)
        assertThat(hours.isOpen(shadow())).isFalse()
        moment = LocalMoment(WeekDay.TUE, 10 * 60)
        assertThat(hours.isOpen(shadow())).isFalse()
        assertThat(zones).containsExactly("Europe/Moscow", "Europe/Moscow", "Europe/Moscow")
    }

    @Test
    fun unknownZoneCountsAsOpenSoAlertsAreNotLost() {
        moment = null

        assertThat(hours.isOpen(shadow(timezone = "Mars/Olympus"))).isTrue()
    }

    @Test
    fun alwaysOpenNeverAsksTheClock() {
        assertThat(WorkingHours.ALWAYS_OPEN.isOpen(shadow())).isTrue()
    }
}
