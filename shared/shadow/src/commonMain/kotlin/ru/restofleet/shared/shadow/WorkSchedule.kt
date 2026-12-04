package ru.restofleet.shared.shadow

/** День недели рабочих часов: [code] — ключ в JSON (`mon` … `sun`), порядок — ISO 8601 (понедельник первый). */
enum class WeekDay(val code: String) {
    MON("mon"), TUE("tue"), WED("wed"), THU("thu"), FRI("fri"), SAT("sat"), SUN("sun");

    val next: WeekDay get() = entries[(ordinal + 1) % entries.size]
    val previous: WeekDay get() = entries[(ordinal + entries.size - 1) % entries.size]

    companion object {
        /** `1` — понедельник … `7` — воскресенье (`java.time.DayOfWeek.value`). */
        fun fromIso(number: Int): WeekDay = entries[number - 1]

        fun fromCode(code: String): WeekDay? = entries.firstOrNull { it.code == code }
    }
}

/**
 * Интервал работы `HH:mm`–`HH:mm` в местном времени ресторана, [from] включительно, [to] — нет. `to` меньше `from` —
 * интервал через полночь: хвост `00:00`–[to] относится к следующему дню, но принадлежит дню начала (реш. 620).
 * `to = "24:00"` — до конца дня (реш. 631); `from = "24:00"` недопустимо.
 */
data class WorkInterval(val from: String, val to: String) {
    internal val fromMinute: Int? get() = minuteOf(from)
    internal val toMinute: Int? get() = if (to == END_OF_DAY) MINUTES_PER_DAY else minuteOf(to)

    val crossesMidnight: Boolean
        get() {
            val start = fromMinute
            val end = toMinute
            return start != null && end != null && end < start
        }

    companion object {
        const val END_OF_DAY = "24:00"
        internal const val MINUTES_PER_DAY = 1_440
        private const val MINUTES_PER_HOUR = 60
        private const val HOURS_PER_DAY = 24
        private val FORMAT = Regex("""^(\d{2}):(\d{2})$""")

        /** Минута суток `0..1439` для `HH:mm` или `null` при неверном формате (`24:00` — тоже `null`). */
        fun minuteOf(time: String): Int? {
            val match = FORMAT.matchEntire(time) ?: return null
            val hour = match.groupValues[1].toInt()
            val minute = match.groupValues[2].toInt()
            return if (hour < HOURS_PER_DAY && minute < MINUTES_PER_HOUR) hour * MINUTES_PER_HOUR + minute else null
        }
    }
}

/** Ошибка рабочих часов: [day] — ключ дня как в запросе, [index] — номер интервала (`null` — ошибка дня). */
data class WorkScheduleError(val day: String, val index: Int?, val code: String) {
    /** Поле для `ApiErrorDto.field` и привязки ошибки к полю формы: `workHours.mon[1]`. */
    val field: String get() = "workHours.$day" + (index?.let { "[$it]" } ?: "")

    override fun toString(): String = day + (index?.let { "[$it]" } ?: "") + ":" + code

    companion object {
        const val UNKNOWN_DAY = "unknown_day"
        const val INVALID_TIME = "invalid_time"
        const val EMPTY_INTERVAL = "empty_interval"
        const val OVERLAP = "overlap"
        const val TOO_MANY_INTERVALS = "too_many_intervals"
    }
}

/**
 * Рабочие часы ресторана (FR-CN-15, реш. 620): ключ — код дня ([WeekDay.code]), значение — интервалы. Отсутствующий
 * или пустой день — выходной. Перевод в местное время ресторана — у вызывающего (java.time на сервере и в агенте).
 * Ресторан без рабочих часов (`workHours` не задан) считается открытым всегда — это решает вызывающий (реш. 631).
 */
data class WorkSchedule(val days: Map<String, List<WorkInterval>>) {

    /** Открыт ли ресторан в [day] в минуту [minuteOfDay] (`0..1439`); неверные интервалы игнорируются. */
    fun isOpen(day: WeekDay, minuteOfDay: Int): Boolean =
        (spans(day).map(::sameDay) + tails(day.previous)).any { minuteOfDay in it }

    /**
     * Ошибки в порядке дней запроса: неизвестный день, более [MAX_INTERVALS_PER_DAY] интервалов, неверное время,
     * `from = to`, пересечение с более ранним интервалом того же дня или с хвостом предыдущего дня через полночь.
     */
    fun validate(): List<WorkScheduleError> = buildList {
        days.forEach { (code, intervals) ->
            val day = WeekDay.fromCode(code)
            when {
                day == null -> add(WorkScheduleError(code, null, WorkScheduleError.UNKNOWN_DAY))
                intervals.size > MAX_INTERVALS_PER_DAY ->
                    add(WorkScheduleError(code, null, WorkScheduleError.TOO_MANY_INTERVALS))
                else -> addAll(validateDay(day, intervals))
            }
        }
    }

    private fun validateDay(day: WeekDay, intervals: List<WorkInterval>): List<WorkScheduleError> {
        val occupied = tails(day.previous).toMutableList()
        return intervals.mapIndexedNotNull { index, interval ->
            val span = span(interval)
            val code = when {
                span == null -> WorkScheduleError.INVALID_TIME
                span.isEmpty() -> WorkScheduleError.EMPTY_INTERVAL
                occupied.any { it.overlaps(sameDay(span)) } -> WorkScheduleError.OVERLAP
                else -> null.also { occupied += sameDay(span) }
            }
            code?.let { WorkScheduleError(day.code, index, it) }
        }
    }

    /** Корректные интервалы дня `[начало, конец)` в минутах; конец больше суток — хвост через полночь. */
    private fun spans(day: WeekDay): List<IntRange> =
        days[day.code].orEmpty().take(MAX_INTERVALS_PER_DAY).mapNotNull(::span).filterNot { it.isEmpty() }

    /** Часть интервала до конца дня начала. */
    private fun sameDay(span: IntRange): IntRange = span.first..minOf(span.last, WorkInterval.MINUTES_PER_DAY - 1)

    /** Хвосты интервалов [day] через полночь — минуты следующего дня. */
    private fun tails(day: WeekDay): List<IntRange> = spans(day)
        .filter { it.last >= WorkInterval.MINUTES_PER_DAY }
        .map { 0..it.last - WorkInterval.MINUTES_PER_DAY }

    private fun span(interval: WorkInterval): IntRange? {
        val start = interval.fromMinute
        val end = interval.toMinute
        return when {
            start == null || end == null -> null
            // `22:00`–`00:00` — до полуночи без хвоста; `22:00`–`02:00` — хвост 2 ч на следующий день
            end < start -> start until end + WorkInterval.MINUTES_PER_DAY
            else -> start until end
        }
    }

    private fun IntRange.overlaps(other: IntRange): Boolean = first <= other.last && other.first <= last

    companion object {
        const val MAX_INTERVALS_PER_DAY = 4
        val EMPTY = WorkSchedule(emptyMap())
    }
}
