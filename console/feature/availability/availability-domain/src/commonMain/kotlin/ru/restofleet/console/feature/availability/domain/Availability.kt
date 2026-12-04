package ru.restofleet.console.feature.availability.domain

import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.Outcome

/** Цель проверки доступности (FR-CN-11, FR-BE-38): [wire] — значение `target` в API. */
enum class AvailabilityTarget(val wire: String, val title: String) {
    Api("api", "api"),
    Kds("kds", "kds"),
    Ref("ref", "ref"),
    Gateway("gateway", "шлюз"),
}

/** Период и размер корзины тепловой карты: чтобы по горизонтали было 24–30 ячеек. */
enum class AvailabilityPeriod(val title: String, val spanMs: Long, val bucketSec: Int) {
    Day("24 ч", DAY_MS, SECONDS_PER_HOUR),
    Week("7 сут", DAYS_IN_WEEK * DAY_MS, WEEK_BUCKET_HOURS * SECONDS_PER_HOUR),
    Month("30 сут", DAYS_IN_MONTH * DAY_MS, SECONDS_PER_DAY),
}

private const val DAY_MS = 86_400_000L
private const val DAYS_IN_WEEK = 7L
private const val DAYS_IN_MONTH = 30L
private const val WEEK_BUCKET_HOURS = 6
private const val SECONDS_PER_HOUR = 3_600
private const val SECONDS_PER_DAY = 86_400

/** Доля успешных проверок в корзине; [upRatio] `null` — данных нет (ресторан закрыт, нет устройств, не было проб). */
data class AvailabilityBucket(val ts: Long, val upRatio: Double?, val p95Ms: Long?, val samples: Int)

data class AvailabilityIncident(val id: String, val kind: String, val from: Long, val to: Long?)

data class RestaurantAvailability(
    val restaurantId: String,
    val code: String,
    val name: String,
    val buckets: List<AvailabilityBucket>,
    val incidents: List<AvailabilityIncident>,
)

data class AvailabilityMap(
    val target: AvailabilityTarget,
    val from: Long,
    val to: Long,
    val bucketSec: Int,
    val rows: List<RestaurantAvailability>,
) {
    val bucketMs: Long get() = bucketSec * MS_PER_SECOND

    private companion object {
        const val MS_PER_SECOND = 1_000L
    }
}

interface AvailabilityRepository {
    suspend fun load(
        target: AvailabilityTarget,
        from: Long,
        to: Long,
        bucketSec: Int,
        restaurantId: String?,
    ): Outcome<AvailabilityMap, ConsoleError>
}

/** Карта за период, заканчивающийся сейчас. */
class LoadAvailability(private val repository: AvailabilityRepository, private val clock: Clock) {
    suspend operator fun invoke(
        target: AvailabilityTarget,
        period: AvailabilityPeriod,
        restaurantId: String? = null,
    ): Outcome<AvailabilityMap, ConsoleError> {
        val now = clock.nowMillis()
        return repository.load(target, now - period.spanMs, now, period.bucketSec, restaurantId)
    }
}
