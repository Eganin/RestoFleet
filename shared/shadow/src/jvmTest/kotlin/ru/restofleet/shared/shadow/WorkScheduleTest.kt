package ru.restofleet.shared.shadow

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/** Рабочие часы ресторана (реш. 620, 631): табличные `isOpen` и `validate`. */
class WorkScheduleTest {

    private fun day(vararg intervals: Pair<String, String>) = intervals.map { (from, to) -> WorkInterval(from, to) }

    /** Будни 09:00–18:00, пятница 22:00–02:00 (через полночь), суббота 10:00–24:00, воскресенье закрыто. */
    private val schedule = WorkSchedule(
        mapOf(
            "mon" to day("09:00" to "18:00"),
            "tue" to day("09:00" to "13:00", "14:00" to "18:00"),
            "wed" to day("09:00" to "18:00"),
            "thu" to day("09:00" to "18:00"),
            "fri" to day("22:00" to "02:00"),
            "sat" to day("10:00" to "24:00"),
            "sun" to emptyList(),
        ),
    )

    private data class OpenCase(val day: WeekDay, val time: String, val open: Boolean)

    @Test
    fun isOpenTable() {
        val cases = listOf(
            OpenCase(WeekDay.MON, "00:00", false),
            OpenCase(WeekDay.MON, "08:59", false),
            OpenCase(WeekDay.MON, "09:00", true),
            OpenCase(WeekDay.MON, "17:59", true),
            OpenCase(WeekDay.MON, "18:00", false),
            OpenCase(WeekDay.MON, "23:59", false),
            OpenCase(WeekDay.TUE, "13:00", false),
            OpenCase(WeekDay.TUE, "13:59", false),
            OpenCase(WeekDay.TUE, "14:00", true),
            OpenCase(WeekDay.FRI, "21:59", false),
            OpenCase(WeekDay.FRI, "22:00", true),
            OpenCase(WeekDay.FRI, "23:59", true),
            OpenCase(WeekDay.SAT, "00:00", true),
            OpenCase(WeekDay.SAT, "01:59", true),
            OpenCase(WeekDay.SAT, "02:00", false),
            OpenCase(WeekDay.SAT, "09:59", false),
            OpenCase(WeekDay.SAT, "10:00", true),
            OpenCase(WeekDay.SAT, "23:59", true),
            OpenCase(WeekDay.SUN, "00:00", false),
            OpenCase(WeekDay.SUN, "12:00", false),
            OpenCase(WeekDay.THU, "09:00", true),
            OpenCase(WeekDay.WED, "23:59", false),
        )
        cases.forEach { (day, time, open) ->
            assertWithMessage("$day $time").that(schedule.isOpen(day, minuteOf(time))).isEqualTo(open)
        }
    }

    @Test
    fun crossingMidnightFromSundayWrapsToMonday() {
        val night = WorkSchedule(mapOf("sun" to day("23:00" to "01:00")))
        assertThat(night.isOpen(WeekDay.SUN, minuteOf("23:30"))).isTrue()
        assertThat(night.isOpen(WeekDay.MON, minuteOf("00:30"))).isTrue()
        assertThat(night.isOpen(WeekDay.MON, minuteOf("01:00"))).isFalse()
        assertThat(night.isOpen(WeekDay.SAT, minuteOf("00:30"))).isFalse()
    }

    @Test
    fun missingAndEmptyDaysAreClosed() {
        val onlyMonday = WorkSchedule(mapOf("mon" to day("00:00" to "24:00")))
        assertThat(onlyMonday.isOpen(WeekDay.MON, 0)).isTrue()
        assertThat(onlyMonday.isOpen(WeekDay.MON, MINUTES_PER_DAY - 1)).isTrue()
        assertThat(onlyMonday.isOpen(WeekDay.TUE, 0)).isFalse()
        assertThat(WorkSchedule.EMPTY.isOpen(WeekDay.WED, 600)).isFalse()
    }

    @Test
    fun toMidnightDoesNotSpillIntoNextDay() {
        val late = WorkSchedule(mapOf("mon" to day("18:00" to "00:00")))
        assertThat(late.isOpen(WeekDay.MON, minuteOf("23:59"))).isTrue()
        assertThat(late.isOpen(WeekDay.TUE, 0)).isFalse()
        assertThat(late.validate()).isEmpty()
    }

    @Test
    fun validScheduleHasNoErrors() {
        assertThat(schedule.validate()).isEmpty()
        assertThat(WorkSchedule.EMPTY.validate()).isEmpty()
    }

    private data class ErrorCase(
        val name: String,
        val days: Map<String, List<WorkInterval>>,
        val expected: List<String>,
    )

    private val errorCases: List<ErrorCase>
        get() = listOf(
            ErrorCase("unknown day", mapOf("monday" to day("09:00" to "18:00")), listOf("monday:unknown_day")),
            ErrorCase("bad from", mapOf("mon" to day("9:00" to "18:00")), listOf("mon[0]:invalid_time")),
            ErrorCase("bad to", mapOf("mon" to day("09:00" to "18:60")), listOf("mon[0]:invalid_time")),
            ErrorCase("hour 25", mapOf("mon" to day("25:00" to "18:00")), listOf("mon[0]:invalid_time")),
            ErrorCase("letters", mapOf("mon" to day("ab:cd" to "18:00")), listOf("mon[0]:invalid_time")),
            ErrorCase("24:00 as from", mapOf("mon" to day("24:00" to "02:00")), listOf("mon[0]:invalid_time")),
            ErrorCase("24:01", mapOf("mon" to day("20:00" to "24:01")), listOf("mon[0]:invalid_time")),
            ErrorCase("from = to", mapOf("mon" to day("09:00" to "09:00")), listOf("mon[0]:empty_interval")),
            ErrorCase("00:00 = 24:00 is full day", mapOf("mon" to day("00:00" to "24:00")), emptyList()),
            ErrorCase(
                "overlap inside day",
                mapOf("mon" to day("09:00" to "13:00", "12:00" to "18:00")),
                listOf("mon[1]:overlap"),
            ),
            ErrorCase(
                "touching intervals are fine",
                mapOf("mon" to day("09:00" to "13:00", "13:00" to "18:00")),
                emptyList(),
            ),
            ErrorCase(
                "overlap with previous day tail",
                mapOf("mon" to day("22:00" to "03:00"), "tue" to day("02:00" to "10:00")),
                listOf("tue[0]:overlap"),
            ),
            ErrorCase(
                "tail ends where next day starts",
                mapOf("mon" to day("22:00" to "03:00"), "tue" to day("03:00" to "10:00")),
                emptyList(),
            ),
            ErrorCase(
                "sunday tail overlaps monday",
                mapOf("sun" to day("23:00" to "02:00"), "mon" to day("01:00" to "05:00")),
                listOf("mon[0]:overlap"),
            ),
            ErrorCase(
                "crossing interval overlaps later one of same day",
                mapOf("mon" to day("22:00" to "02:00", "23:00" to "23:30")),
                listOf("mon[1]:overlap"),
            ),
            ErrorCase(
                "five intervals",
                mapOf(
                    "mon" to day(
                        "01:00" to "02:00", "03:00" to "04:00", "05:00" to "06:00", "07:00" to "08:00",
                        "09:00" to "10:00",
                    ),
                ),
                listOf("mon:too_many_intervals"),
            ),
            ErrorCase(
                "four intervals",
                mapOf("mon" to day("01:00" to "02:00", "03:00" to "04:00", "05:00" to "06:00", "07:00" to "08:00")),
                emptyList(),
            ),
            ErrorCase("empty day", mapOf("mon" to emptyList()), emptyList()),
        )

    @Test
    fun validateTable() {
        errorCases.forEach { case ->
            val actual = WorkSchedule(case.days).validate().map { it.toString() }
            assertWithMessage(case.name).that(actual).containsExactlyElementsIn(case.expected).inOrder()
        }
    }

    @Test
    fun invalidIntervalsAreIgnoredByIsOpen() {
        val broken = WorkSchedule(mapOf("mon" to day("xx" to "18:00", "10:00" to "11:00")))
        assertThat(broken.isOpen(WeekDay.MON, minuteOf("10:30"))).isTrue()
        assertThat(broken.isOpen(WeekDay.MON, minuteOf("09:00"))).isFalse()
    }

    @Test
    fun errorExposesFieldPathAndCode() {
        val error = WorkSchedule(mapOf("tue" to day("09:00" to "09:00"))).validate().single()
        assertThat(error.day).isEqualTo("tue")
        assertThat(error.index).isEqualTo(0)
        assertThat(error.code).isEqualTo(WorkScheduleError.EMPTY_INTERVAL)
        assertThat(error.field).isEqualTo("workHours.tue[0]")
    }

    @Test
    fun weekDaysMapIsoNumbersAndCodes() {
        assertThat(WeekDay.entries.map { it.code }).containsExactly("mon", "tue", "wed", "thu", "fri", "sat", "sun")
            .inOrder()
        assertThat(WeekDay.fromIso(1)).isEqualTo(WeekDay.MON)
        assertThat(WeekDay.fromIso(7)).isEqualTo(WeekDay.SUN)
        assertThat(WeekDay.fromCode("sat")).isEqualTo(WeekDay.SAT)
        assertThat(WeekDay.fromCode("Sat")).isNull()
        assertThat(WeekDay.SUN.next).isEqualTo(WeekDay.MON)
        assertThat(WeekDay.MON.previous).isEqualTo(WeekDay.SUN)
    }

    @Test
    fun parseTimeOfDay() {
        assertThat(WorkInterval.minuteOf("00:00")).isEqualTo(0)
        assertThat(WorkInterval.minuteOf("23:59")).isEqualTo(MINUTES_PER_DAY - 1)
        assertThat(WorkInterval.minuteOf("24:00")).isNull()
        assertThat(WorkInterval.minuteOf("12:5")).isNull()
        assertThat(WorkInterval("10:00", "24:00").crossesMidnight).isFalse()
        assertThat(WorkInterval("22:00", "02:00").crossesMidnight).isTrue()
    }

    private fun minuteOf(time: String): Int = requireNotNull(WorkInterval.minuteOf(time))

    private companion object {
        const val MINUTES_PER_DAY = 1_440
    }
}
