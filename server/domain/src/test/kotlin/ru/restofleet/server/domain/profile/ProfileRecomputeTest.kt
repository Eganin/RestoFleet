package ru.restofleet.server.domain.profile

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.server.domain.alert.RuleId
import ru.restofleet.server.domain.audit.AuditActor
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.fake.World
import ru.restofleet.server.domain.fake.World.Companion.deviceId
import ru.restofleet.server.domain.profile.usecase.UpdateProfile
import ru.restofleet.server.domain.realtime.RealtimeEvent
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.server.domain.restaurant.RestaurantPatch
import ru.restofleet.server.domain.restaurant.usecase.UpdateRestaurant
import ru.restofleet.server.domain.rule.AlertRuleOverride
import ru.restofleet.server.domain.rule.RuleScope
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.shadow.ShadowDocument
import ru.restofleet.shared.shadow.ShadowLayer
import ru.restofleet.shared.shadow.ShadowValue
import ru.restofleet.shared.shadow.WorkInterval
import ru.restofleet.shared.shadow.WorkSchedule

/**
 * Пересчёт `desired` области на 10 000 устройств и целостность профилей (RV-14, RV-15, RV-16, RV-19; реш. 772, 773).
 */
class ProfileRecomputeTest {
    private val w = World()
    private val admin = AuditActor("u-1", "admin", "admin")
    private val recompute =
        DesiredRecompute(w.area, w.resolver, w.shadows, w.publisher, w.bus, w.tx, w.clock, batch = 2)
    private val update = UpdateProfile(w.profiles, w.area, recompute, w.jobs, w.audit, w.tx, w.clock)
    private val restaurant = ProfileKey(ProfileScope.RESTAURANT, "r-1")

    private fun interval(seconds: Int) = ShadowLayer(
        ShadowDocument(mapOf("telemetry" to ShadowValue.Obj(mapOf("intervalSec" to ShadowValue.Num(seconds))))),
    )

    private fun devices(n: Int) = (1..n).map { i ->
        w.device("d-$i", restaurantId = "r-1")
        w.shadow("d-$i")
        deviceId("d-$i")
    }

    @Test
    fun recomputeRunsInBackgroundInSeparateBatchTransactionsAndReadsLayersOncePerBatch() = runTest {
        w.restaurant("r-1")
        val ids = devices(5)
        val commitsBefore = w.tx.commits

        val saved = update(restaurant, interval(120), 0, admin)

        assertThat(saved).isInstanceOf(Outcome.Success::class.java)
        assertThat(w.jobs.launched).containsExactly("profile restaurant/r-1")
        // 1 — проверка и запись слоя, 1 — список устройств, 3 — пачки по 2
        assertThat(w.tx.commits - commitsBefore).isEqualTo(5)
        assertThat(w.publisher.desired.map { it.first }).containsExactlyElementsIn(ids)
        assertThat(w.bus.published.filterIsInstance<RealtimeEvent.ShadowChanged>()).hasSize(5)
        assertThat(ids.map { w.db.state.shadows.getValue(it).desiredVersion }.distinct()).containsExactly(2L)
        // Слои не зависят от числа устройств: версия (1) + проверка (глобальный и три роли типовых устройств; слой
        // ресторана — подмена) + 3 пачки × (глобальный, роль, ресторан); раньше — 4 чтения на устройство
        assertThat(w.profiles.reads).isAtMost(14)
    }

    @Test
    fun invalidLayerIsRejectedEvenWhenTheAreaHasNoDevices() = runTest {
        w.restaurant("r-1")
        val bad = interval(1)
        val expected = Outcome.Failure(
            ServerError.Validation("document.telemetryIntervalSec", "telemetryIntervalSec:out_of_range"),
        )

        assertThat(update(restaurant, bad, 0, admin)).isEqualTo(expected)
        // Слой роли заменяет умолчание роли целиком — без порогов итог недопустим
        val role = update(ProfileKey(ProfileScope.ROLE, "hall"), bad, 0, admin) as Outcome.Failure
        assertThat(role.error).isInstanceOf(ServerError.Validation::class.java)
        assertThat(w.db.state.profiles).isEmpty()
        assertThat(w.jobs.launched).isEmpty()
    }

    @Test
    fun concurrentEditWithTheSameExpectedVersionIsAConflictAndOverridesUseTheSameRule() = runTest {
        w.restaurant("r-1")
        assertThat(update(restaurant, interval(60), 0, admin)).isInstanceOf(Outcome.Success::class.java)
        // Второй администратор успел записать версию 2 между чтением версии и записью
        w.profiles.beforeSave = {
            w.profiles.beforeSave = null
            w.profiles.upsert(ParamProfile(restaurant, interval(90), 2, 0, "admin2"))
        }

        assertThat(update(restaurant, interval(120), 1, admin))
            .isEqualTo(Outcome.Failure(ServerError.Conflict("version_mismatch")))
        val rule = AlertRuleOverride(
            "rule-1", RuleId.R04, RuleScope.GLOBAL,
            "-", true, emptyMap(), 60, false, 3, 0, "t",
        )
        w.seed { it.copy(alertRules = it.alertRules + (rule.id to rule)) }
        assertThat(w.tx.inTransaction { w.alertRules.update(rule.copy(version = 4), 2) }).isFalse()
        assertThat(w.tx.inTransaction { w.alertRules.update(rule.copy(version = 4), 3) }).isTrue()
    }

    @Test
    fun workHoursOrTimezoneChangeRecomputesTheRestaurantAreaOtherFieldsDoNot() = runTest {
        w.restaurant("r-1")
        val ids = devices(3)
        val updateRestaurant =
            UpdateRestaurant(w.restaurants, w.audit, w.tx, w.clock, BackgroundAreaRecompute(recompute, w.jobs))

        updateRestaurant(RestaurantId("r-1"), RestaurantPatch(name = "Новое имя"))
        assertThat(w.jobs.launched).isEmpty()
        val hours = WorkSchedule(mapOf("mon" to listOf(WorkInterval("09:00", "18:00"))))
        updateRestaurant(RestaurantId("r-1"), RestaurantPatch(workHours = hours))

        assertThat(w.jobs.launched).containsExactly("restaurant r-1 recompute")
        ids.forEach { id ->
            val desired = w.db.state.shadows.getValue(id).desired
            assertThat(desired["workHours"]).isNotNull()
            assertThat(desired["timezone"]).isEqualTo(ShadowValue.Str("Europe/Moscow"))
        }
        updateRestaurant(RestaurantId("r-1"), RestaurantPatch(timezone = "Europe/Samara"))
        assertThat(w.jobs.launched).hasSize(2)
        assertThat(w.db.state.shadows.getValue(ids.first()).desired["timezone"])
            .isEqualTo(ShadowValue.Str("Europe/Samara"))
    }
}
