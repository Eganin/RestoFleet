package ru.restofleet.server.domain.availability

import ru.restofleet.server.domain.access.RestaurantScope
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.incident.Incident
import ru.restofleet.server.domain.restaurant.Restaurant
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.server.domain.restaurant.RestaurantRepository
import ru.restofleet.shared.kernel.Outcome

/** Откуда берутся корзины (реш. 621, 657): сырые `probe_results` (хранение 30 сут) или часовой агрегат `probe_1h`. */
enum class AvailabilitySource { RAW, HOURLY }

/** Размер корзины и её источник: 5 мин — сырые, час и сутки — `probe_1h`. Корзины выровнены по UTC от эпохи. */
enum class BucketSize(val seconds: Int, val source: AvailabilitySource) {
    FIVE_MINUTES(FIVE_MINUTES_SEC, AvailabilitySource.RAW),
    HOUR(HOUR_SEC, AvailabilitySource.HOURLY),
    DAY(DAY_SEC, AvailabilitySource.HOURLY),
    ;

    val millis: Long get() = seconds * MILLIS_IN_SECOND

    companion object {
        private const val MILLIS_IN_SECOND = 1_000L

        fun ofSeconds(seconds: Int): BucketSize? = entries.firstOrNull { it.seconds == seconds }
    }
}

/** Полуоткрытое окно `[from, to)`, epoch ms; не длиннее [MAX_SPAN_MS] (хранение агрегатов — год). */
data class Window(val from: Long, val to: Long) {
    val span: Long get() = to - from

    companion object {
        const val MAX_SPAN_MS: Long = 366 * DAY_MS

        /** Нет [to] — до [now]; нет [from] — [defaultSpan] до конца окна. `from ≥ to` и слишком длинное — 400. */
        fun resolve(from: Long?, to: Long?, now: Long, defaultSpan: Long): Outcome<Window, ServerError> {
            val end = to ?: now
            val start = from ?: (end - defaultSpan)
            return when {
                start >= end -> Outcome.Failure(ServerError.Validation("to", "before_from"))
                end - start > MAX_SPAN_MS -> Outcome.Failure(ServerError.Validation("from", "range_too_long"))
                else -> Outcome.Success(Window(start, end))
            }
        }
    }
}

/** Выбранный размер корзины и окно, расширенное до границ корзин. */
data class BucketPlan(val size: BucketSize, val from: Long, val to: Long) {
    val starts: List<Long> get() = (from until to step size.millis).toList()
}

/**
 * Выбор корзины (план 5.2, реш. 657, 774): ≤ 6 ч — 5 мин по сырым данным (если окно внутри хранения сырых 30 сут;
 * дольше — перцентили по миллионам сырых проб, RV-17), ≤ 30 сут — час из `probe_1h`, длиннее — сутки. Запрошенный размер может быть только крупнее выбранного и не больше [MAX_BUCKETS]
 * корзин; неизвестный — 400 `bucket:unsupported`, мельче — `bucket:too_fine`.
 */
object BucketPlanner {
    const val RAW_SPAN_MS: Long = 6 * HOUR_MS
    const val HOURLY_SPAN_MS: Long = 30 * DAY_MS
    const val RAW_RETENTION_MS: Long = 30 * DAY_MS
    const val MAX_BUCKETS = 2_000

    fun plan(window: Window, requestedSec: Int?, now: Long): Outcome<BucketPlan, ServerError> {
        val natural = when {
            window.span <= RAW_SPAN_MS && window.from >= now - RAW_RETENTION_MS -> BucketSize.FIVE_MINUTES
            window.span <= HOURLY_SPAN_MS -> BucketSize.HOUR
            else -> BucketSize.DAY
        }
        val size = if (requestedSec == null) natural else BucketSize.ofSeconds(requestedSec)
        val error = when {
            size == null -> "unsupported"
            size.seconds < natural.seconds || window.span / size.millis >= MAX_BUCKETS -> "too_fine"
            else -> null
        }
        return if (size == null || error != null) {
            Outcome.Failure(ServerError.Validation("bucket", error ?: "unsupported"))
        } else {
            val step = size.millis
            Outcome.Success(BucketPlan(size, Math.floorDiv(window.from, step) * step, ceil(window.to, step)))
        }
    }

    private fun ceil(value: Long, step: Long): Long = -Math.floorDiv(-value, step) * step
}

/**
 * Гистограмма задержек успешных проб (`probe_1h`, реш. 621): [cumulative] — число успешных с `total_ms` ≤ [BOUNDS];
 * [ok] — все успешные, [maxMs] — максимум.
 */
data class LatencyHistogram(val ok: Long, val cumulative: List<Long>, val maxMs: Long?) {
    init {
        require(cumulative.size == BOUNDS.size) { "histogram needs ${BOUNDS.size} buckets" }
    }

    /**
     * p95 сверху: граница первой корзины, где набралось 95 % успешных (не больше максимума); выше 5 000 мс — максимум.
     * Точность — ± корзина (оговорка реш. 621). Нет успешных — `null`.
     */
    fun p95(): Long? {
        if (ok <= 0) return null
        val rank = (ok * PERCENT_95 + PERCENT - 1) / PERCENT
        val index = cumulative.indexOfFirst { it >= rank }
        return if (index < 0) maxMs else minOf(BOUNDS[index], maxMs ?: BOUNDS[index])
    }

    operator fun plus(other: LatencyHistogram): LatencyHistogram = LatencyHistogram(
        ok + other.ok,
        cumulative.zip(other.cumulative) { a, b -> a + b },
        listOfNotNull(maxMs, other.maxMs).maxOrNull(),
    )

    companion object {
        /** Верхние границы корзин, мс (столбцы `le_<N>` агрегата `probe_1h`). */
        val BOUNDS: List<Long> = listOf(100, 250, 500, 1_000, 2_000, 5_000)
        val EMPTY = LatencyHistogram(0, List(BOUNDS.size) { 0L }, null)
        private const val PERCENT = 100
        private const val PERCENT_95 = 95
    }
}

/**
 * Корзина цели ресторана из хранилища: [ts] — начало корзины; [p95Ms] — точный (`percentile_cont` по сырым), иначе
 * оценка по [histogram].
 */
data class TargetSample(
    val restaurantId: RestaurantId,
    val ts: Long,
    val samples: Long,
    val ok: Long,
    val p95Ms: Long? = null,
    val histogram: LatencyHistogram? = null,
) {
    val upRatio: Double? get() = if (samples > 0) ok.toDouble() / samples else null
    val p95: Long? get() = p95Ms ?: histogram?.p95()
}

/** Ряды доступности целей (FR-BE-38). Только в транзакции. */
interface AvailabilityRepository {
    /**
     * Непустые корзины цели [target] плана [plan] по ресторанам: [BucketSize.FIVE_MINUTES] — сырые пробы и
     * `percentile_cont`, час и сутки — сумма часов `probe_1h` с гистограммой. [restaurantIds] — только эти рестораны
     * (фильтр в SQL, RV-17); `null` — все.
     */
    suspend fun buckets(target: String, plan: BucketPlan, restaurantIds: Set<RestaurantId>? = null): List<TargetSample>

    /** Итог по ресторанам за окно из `probe_1h` (часы, начавшиеся в окне); [TargetSample.ts] = `window.from`. */
    suspend fun totals(target: String, window: Window): List<TargetSample>
}

/** Запрос `GET /availability`: окно по умолчанию — последние 24 ч, корзина — по длине окна. */
data class AvailabilityQuery(
    val target: String,
    val from: Long? = null,
    val to: Long? = null,
    val bucketSec: Int? = null,
    val restaurant: RestaurantId? = null,
)

/** Корзина ответа: нет данных — [upRatio] и [p95Ms] `null`, не 0. */
data class AvailabilityBucket(val ts: Long, val upRatio: Double?, val p95Ms: Long?, val samples: Long)

data class RestaurantAvailability(
    val restaurant: Restaurant,
    val buckets: List<AvailabilityBucket>,
    val incidents: List<Incident>,
)

data class Availability(val target: String, val plan: BucketPlan, val restaurants: List<RestaurantAvailability>)

/**
 * Рестораны в области пользователя (реш. 612), по коду; [only] — один ресторан: чужой или неизвестный — 404
 * (как карточка ресторана для наблюдателя).
 */
suspend fun RestaurantRepository.visible(
    scope: RestaurantScope,
    only: RestaurantId?,
): Outcome<List<Restaurant>, ServerError> {
    if (only == null) return Outcome.Success(list().filter { scope.allows(it.id) }.sortedBy { it.code })
    val restaurant = findById(only)?.takeIf { scope.allows(it.id) }
    return if (restaurant == null) {
        Outcome.Failure(ServerError.NotFound("restaurant", only.value))
    } else {
        Outcome.Success(listOf(restaurant))
    }
}

private const val DAY_MS: Long = 86_400_000L
private const val HOUR_MS: Long = 3_600_000L
private const val FIVE_MINUTES_SEC = 300
private const val HOUR_SEC = 3_600
private const val DAY_SEC = 86_400
