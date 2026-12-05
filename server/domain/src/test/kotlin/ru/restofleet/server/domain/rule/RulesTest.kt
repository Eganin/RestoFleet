package ru.restofleet.server.domain.rule

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.server.domain.alert.Alert
import ru.restofleet.server.domain.alert.AlertState
import ru.restofleet.server.domain.alert.AlertSubject
import ru.restofleet.server.domain.alert.Condition
import ru.restofleet.server.domain.alert.ConditionKey
import ru.restofleet.server.domain.alert.RuleId
import ru.restofleet.server.domain.alert.usecase.EvaluateServerRules
import ru.restofleet.server.domain.alert.usecase.MatureConditions
import ru.restofleet.server.domain.audit.AuditActions
import ru.restofleet.server.domain.audit.AuditActor
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.device.DeviceRole
import ru.restofleet.server.domain.device.DeviceStatus
import ru.restofleet.server.domain.fake.World
import ru.restofleet.server.domain.fake.World.Companion.deviceId
import ru.restofleet.server.domain.incident.DegradationDetector
import ru.restofleet.server.domain.incident.IncidentKind
import ru.restofleet.server.domain.incident.RestaurantLatency
import ru.restofleet.server.domain.ingest.InstalledApp
import ru.restofleet.server.domain.profile.ParamProfile
import ru.restofleet.server.domain.profile.ProfileKey
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.server.domain.rule.usecase.DeleteAlertRule
import ru.restofleet.server.domain.rule.usecase.ListAlertRules
import ru.restofleet.server.domain.rule.usecase.SaveAlertRule
import ru.restofleet.server.domain.shadow.DefaultDesired
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.shadow.ShadowDocument
import ru.restofleet.shared.shadow.ShadowLayer
import ru.restofleet.shared.shadow.ShadowValue
import ru.restofleet.shared.shadow.WorkInterval
import ru.restofleet.shared.shadow.WorkSchedule

/** Правила (FR-BE-32, реш. 619, 656): резолвер, длительность и рабочие часы, R-10…R-12, переопределения. */
class RulesTest {
    private val w = World()
    private val admin = AuditActor("u-1", "admin", "admin")
    private val r1 = RestaurantId("r-1")

    private fun override(
        rule: RuleId,
        scope: RuleScope,
        ref: String,
        enabled: Boolean = true,
        params: Map<String, Double> = emptyMap(),
        duration: Int = 0,
        hours: Boolean = false,
    ) = AlertRuleOverride(
        "o-${scope.code}-$ref-${rule.code}", rule, scope, ref, enabled, params, duration, hours, 1, 0, "t",
    )

    private data class Case(
        val name: String,
        val overrides: List<AlertRuleOverride>,
        val restaurant: String?,
        val role: DeviceRole?,
        val expected: RuleSettings,
    )

    @Test
    fun resolverTable() {
        val g = override(RuleId.R06, RuleScope.GLOBAL, "-", params = mapOf(RuleCatalog.FREE_MB_ENTER to 300.0))
        val role = override(RuleId.R06, RuleScope.ROLE, "kitchen", duration = 60)
        val rest = override(RuleId.R06, RuleScope.RESTAURANT, "r-1", enabled = false)
        val other = override(RuleId.R06, RuleScope.RESTAURANT, "r-2", duration = 999)
        val base = mapOf(RuleCatalog.FREE_MB_ENTER to 500.0, RuleCatalog.FREE_MB_EXIT to 600.0)
        val cases = listOf(
            Case("catalog default", emptyList(), "r-1", DeviceRole.KITCHEN, RuleSettings(true, base, 0, false)),
            Case("global params merge by key", listOf(g), "r-1", DeviceRole.KITCHEN,
                RuleSettings(true, base + (RuleCatalog.FREE_MB_ENTER to 300.0), 0, false)),
            Case("role over global", listOf(g, role), "r-1", DeviceRole.KITCHEN,
                RuleSettings(true, base + (RuleCatalog.FREE_MB_ENTER to 300.0), 60, false)),
            Case("restaurant over role", listOf(g, role, rest), "r-1", DeviceRole.KITCHEN,
                RuleSettings(false, base + (RuleCatalog.FREE_MB_ENTER to 300.0), 0, false)),
            Case(
                "other restaurant ignored", listOf(other), "r-1", DeviceRole.KITCHEN,
                RuleSettings(true, base, 0, false),
            ),
            Case("other role ignored", listOf(role), "r-1", DeviceRole.HALL, RuleSettings(true, base, 0, false)),
            Case("no restaurant and role — global only", listOf(g, role, rest), null, null,
                RuleSettings(true, base + (RuleCatalog.FREE_MB_ENTER to 300.0), 0, false)),
            Case("restaurant without role", listOf(rest), "r-1", null, RuleSettings(false, base, 0, false)),
            Case("other rule ignored", listOf(override(RuleId.R01, RuleScope.GLOBAL, "-", enabled = false)), "r-1",
                DeviceRole.KITCHEN, RuleSettings(true, base, 0, false)),
            Case(
                "role and other restaurant", listOf(role, other), "r-1", DeviceRole.KITCHEN,
                RuleSettings(true, base, 60, false),
            ),
        )
        cases.forEach { case ->
            val actual = RuleSettingsResolver(case.overrides)
                .resolve(RuleId.R06, case.restaurant?.let(::RestaurantId), case.role)
            assertWithMessage(case.name).that(actual).isEqualTo(case.expected)
        }
        assertThat(RuleSettingsResolver(emptyList()).resolve(RuleId.R04, r1, null).workHoursOnly).isTrue()
        assertThat(RuleCatalog.specs.map { it.rule }).containsExactlyElementsIn(RuleId.entries).inOrder()
    }

    @Test
    fun durationBoundaryAndExitBeforeMaturity() = runTest {
        w.restaurant("r-1")
        w.device("d-1", restaurantId = "r-1", status = DeviceStatus.ONLINE)
        w.seed { it.copy(alertRules = mapOf("o" to override(RuleId.R01, RuleScope.GLOBAL, "-", duration = 60))) }
        val mature = MatureConditions(
            w.conditions, w.alerts, w.devices, w.restaurants, w.alertRules, w.ids, w.bus, w.tx, w.clock,
        )
        val key = ConditionKey(RuleId.R01, deviceId("d-1"), null, "offline")
        val since = w.clock.now
        w.seed { it.copy(conditions = mapOf(key to Condition(key, since, mapOf("reason" to "lwt")))) }

        w.clock.now = since + 59_000
        assertWithMessage("-1 s").that(mature()).isEqualTo(0)
        w.clock.now = since + 60_000
        assertWithMessage("exactly").that(mature()).isEqualTo(1)
        assertThat(mature()).isEqualTo(0)
        // Ручное закрытие: условие держится, но тревога не открывается снова
        w.seed { s -> s.copy(alerts = s.alerts.mapValues { it.value.copy(state = AlertState.RESOLVED) }) }
        w.clock.now += 120_000
        assertThat(mature()).isEqualTo(0)
        // Выход до созревания: условия нет — тревоги нет
        w.seed { it.copy(conditions = emptyMap(), alerts = emptyMap()) }
        assertThat(mature()).isEqualTo(0)
    }

    @Test
    fun workHoursAcrossMidnightGateMaturity() = runTest {
        // Пятница 22:00–02:00 по UTC: проверяем 23:30 пт (открыт) и 03:00 сб (закрыт)
        val hours = WorkSchedule(mapOf("fri" to listOf(WorkInterval("22:00", "02:00"))))
        w.restaurant("r-1")
        w.seed { s ->
            val r = s.restaurants.getValue(r1).copy(timezone = "UTC", workHours = hours)
            s.copy(restaurants = s.restaurants + (r.id to r))
        }
        w.device("d-1", restaurantId = "r-1", status = DeviceStatus.ONLINE)
        val mature = MatureConditions(
            w.conditions, w.alerts, w.devices, w.restaurants, w.alertRules, w.ids, w.bus, w.tx, w.clock,
        )
        val key = ConditionKey(RuleId.R04, deviceId("d-1"), "com.android.chrome", "fg_absent")
        val saturday0300 = 1_795_230_000_000L // 2026-11-21T03:00Z (сб)
        val friday2330 = saturday0300 - 3L * 3_600_000 - 30 * 60_000
        w.seed { it.copy(conditions = mapOf(key to Condition(key, friday2330 - 1, emptyMap()))) }

        w.clock.now = saturday0300
        assertWithMessage("outside hours").that(mature()).isEqualTo(0)
        w.clock.now = friday2330
        assertWithMessage("inside hours").that(mature()).isEqualTo(1)
    }

    @Test
    fun degradationTable() {
        val latency = listOf(
            RestaurantLatency(RestaurantId("a"), 2_500, 12),
            RestaurantLatency(RestaurantId("b"), 2_000, 50),
            RestaurantLatency(RestaurantId("c"), 3_000, 9),
            RestaurantLatency(RestaurantId("d"), 9_000, 40),
            RestaurantLatency(RestaurantId("e"), 2_001, 10),
        )
        val resolver = RuleSettingsResolver(
            listOf(override(RuleId.R10, RuleScope.RESTAURANT, "e", enabled = false)),
        )

        val found = DegradationDetector.detect(latency, setOf(RestaurantId("d")), "api") {
            resolver.resolve(RuleId.R10, it, null)
        }

        assertThat(found.map { it.restaurants.single().value }).containsExactly("a")
        assertThat(found.single().kind).isEqualTo(IncidentKind.DEGRADATION)
    }

    @Test
    fun outdatedAppAndStaleShadowOpenAndCloseServerAlerts() = runTest {
        w.restaurant("r-1")
        w.device("d-1", restaurantId = "r-1", status = DeviceStatus.ONLINE)
        w.device("d-2", restaurantId = "r-1", status = DeviceStatus.ONLINE)
        w.shadow("d-1")
        w.shadow("d-2")
        val minApp = ShadowLayer(
            ShadowDocument(
                mapOf("minAppVersions" to ShadowValue.Obj(mapOf("com.android.chrome" to ShadowValue.Num(600)))),
            ),
        )
        w.seed { it.copy(profiles = mapOf(ProfileKey.GLOBAL to ParamProfile(ProfileKey.GLOBAL, minApp, 1, 0, "t"))) }
        w.tx.run { }
        val evaluate = EvaluateServerRules(
            w.devices, w.apps, w.shadows, w.profiles, w.provisioningSettings.desired, w.alerts, w.alertRules, w.ids,
            w.bus, w.tx, w.clock,
        )
        w.seed { s ->
            s.copy(apps = mapOf((deviceId("d-1") to "com.android.chrome") to
                ru.restofleet.server.domain.ingest.DeviceApp(deviceId("d-1"), "com.android.chrome", 500, 0)))
        }
        // d-2: desired изменён давно, reported нет — delta не пуста
        w.clock.now += 11 * 60_000

        assertThat(evaluate()).isEqualTo(3)
        val subjects = w.db.state.alerts.values.filter { it.isActive }.map { it.subject }
        assertThat(subjects).containsExactly(
            AlertSubject(RuleId.R11, deviceId("d-1"), "com.android.chrome"),
            AlertSubject(RuleId.R12, deviceId("d-1")),
            AlertSubject(RuleId.R12, deviceId("d-2")),
        )
        assertThat(evaluate()).isEqualTo(0)
        // RV-18 (реш. 770): > 1 000 более свежих тревог других правил не прячут активные R-11/R-12
        w.clock.now += 1
        w.seed { s ->
            val flood = (1..1_001).associate { n ->
                "flood-$n" to Alert(
                    "flood-$n", AlertSubject(RuleId.R01, deviceId("d-1"), "t$n"), RestaurantId("r-1"),
                    AlertState.OPEN, w.clock.now,
                )
            }
            s.copy(alerts = s.alerts + flood)
        }
        assertThat(evaluate()).isEqualTo(0)
        w.seed { s ->
            val up = s.apps.mapValues { it.value.copy(versionCode = 700) }
            val applied =
                s.shadows.mapValues { (_, sh) -> sh.copy(reported = sh.desired, reportedVersion = sh.desiredVersion) }
            s.copy(apps = up, shadows = applied)
        }
        assertThat(evaluate()).isEqualTo(3)
        assertThat(w.db.state.alerts.values.filter { it.isActive }.none { it.rule != RuleId.R01 }).isTrue()
    }

    @Test
    fun overridesAreValidatedVersionedAndAudited() = runTest {
        w.restaurant("r-1")
        val save = SaveAlertRule(w.alertRules, AlertRuleValidator(w.restaurants), w.audit, w.tx, w.ids, w.clock)
        val write = AlertRuleWrite(RuleId.R04, RuleScope.RESTAURANT, "r-1", true, emptyMap(), 120, true)

        val created = (save(null, write, admin) as Outcome.Success).value
        val updated = save(created.id, write.copy(durationSec = 300, expectedVersion = 1), admin) as Outcome.Success

        assertThat(updated.value.version).isEqualTo(2)
        assertThat(save(null, write, admin)).isEqualTo(Outcome.Failure(ServerError.Conflict("rule_override_exists")))
        assertThat(save(created.id, write.copy(expectedVersion = 1), admin))
            .isEqualTo(Outcome.Failure(ServerError.Conflict("version_mismatch")))
        val bad = listOf(
            write.copy(rule = RuleId.R06, params = mapOf(RuleCatalog.FREE_MB_ENTER to 10.0)) to "params.freeMbEnter",
            write.copy(rule = RuleId.R06, params = mapOf("x" to 1.0)) to "params.x",
            write.copy(durationSec = -1) to "durationSec",
            write.copy(rule = RuleId.R10, durationSec = 5) to "durationSec",
            write.copy(rule = RuleId.R10, durationSec = 0, workHoursOnly = true) to "workHoursOnly",
            write.copy(scope = RuleScope.ROLE, ref = "chef") to "ref",
            write.copy(scope = RuleScope.GLOBAL, ref = "x") to "ref",
        )
        bad.forEach { (candidate, field) ->
            val error = (save(null, candidate, admin) as Outcome.Failure).error
            assertWithMessage(field).that((error as ServerError.Validation).field).isEqualTo(field)
        }
        assertThat(save(null, write.copy(ref = "r-9"), admin))
            .isEqualTo(Outcome.Failure(ServerError.NotFound("restaurant", "r-9")))
        assertThat(ListAlertRules(w.alertRules, w.tx)(RuleId.R04)).hasSize(1)
        assertThat(DeleteAlertRule(w.alertRules, w.audit, w.tx)(created.id, admin)).isEqualTo(Outcome.Success(Unit))
        assertThat(DeleteAlertRule(w.alertRules, w.audit, w.tx)(created.id, admin))
            .isEqualTo(Outcome.Failure(ServerError.NotFound("alert_rule", created.id)))
        assertThat(w.db.state.audit.map { it.action })
            .containsExactly(AuditActions.RULE_CREATE, AuditActions.RULE_UPDATE, AuditActions.RULE_DELETE).inOrder()
    }

    @Test
    fun ingestRecordsAppVersionsAndPackageChanges() = runTest {
        w.restaurant("r-1")
        w.device("d-1", restaurantId = "r-1", status = DeviceStatus.ONLINE)
        val ingest = w.ingestBatch()
        val telemetry = ru.restofleet.server.domain.ingest.TelemetrySnapshot(
            deviceId("d-1"), 10, 1, null, null, null, null, null, null, null, null, "{}",
            listOf(InstalledApp("com.android.chrome", 500, "5.0")),
        )
        ingest(ru.restofleet.server.domain.ingest.DeviceDataBatch(telemetry = listOf(telemetry)))
        assertThat(w.db.state.apps.values.single().versionCode).isEqualTo(500)
        val removed = ru.restofleet.server.domain.ingest.DeviceEvent(
            deviceId("d-1"), 11, "package_changed", "{}",
            ru.restofleet.server.domain.ingest.DeviceSignal.PackageChanged("com.android.chrome", true, null),
        )
        ingest(ru.restofleet.server.domain.ingest.DeviceDataBatch(events = listOf(removed)))
        assertThat(w.db.state.apps).isEmpty()
        assertThat(DefaultDesired.document.isEmpty).isFalse()
    }
}
