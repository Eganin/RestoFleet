package ru.restofleet.server.domain.profile

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.server.domain.audit.AuditActions
import ru.restofleet.server.domain.audit.AuditActor
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.device.DeviceRole
import ru.restofleet.server.domain.device.DeviceStatus
import ru.restofleet.server.domain.fake.World
import ru.restofleet.server.domain.fake.World.Companion.deviceId
import ru.restofleet.server.domain.profile.usecase.EnsureDefaultProfiles
import ru.restofleet.server.domain.profile.usecase.GetAppliedReport
import ru.restofleet.server.domain.profile.usecase.GetProfile
import ru.restofleet.server.domain.profile.usecase.GetResolvedDesired
import ru.restofleet.server.domain.profile.usecase.ListProfiles
import ru.restofleet.server.domain.profile.usecase.UpdateProfile
import ru.restofleet.server.domain.realtime.RealtimeEvent
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.server.domain.shadow.DefaultDesired
import ru.restofleet.server.domain.shadow.ReportedShadow
import ru.restofleet.server.domain.shadow.usecase.UpdateDesired
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.shadow.ShadowDocument
import ru.restofleet.shared.shadow.ShadowLayer
import ru.restofleet.shared.shadow.ShadowValue
import ru.restofleet.shared.shadow.WorkInterval
import ru.restofleet.shared.shadow.WorkSchedule

/** Профили параметров (FR-BE-22, 23, реш. 618): слияние слоёв, пересчёт области, «X из Y», слой устройства. */
class ProfilesTest {
    private val w = World()
    private val admin = AuditActor("u-1", "admin", "admin")
    private val update =
        UpdateProfile(w.profiles, w.area, w.resolver, w.shadows, w.publisher, w.bus, w.audit, w.tx, w.clock)
    private val applied = GetAppliedReport(w.area, w.shadows, w.tx)
    private val resolved = GetResolvedDesired(w.devices, w.resolver, w.tx)
    private val desired = UpdateDesired(
        w.devices, w.shadows, w.publisher, w.audit, w.tx, w.clock, w.profiles, w.resolver, w.bus,
    )

    private fun num(v: Int) = ShadowValue.Num(v)
    private fun obj(vararg f: Pair<String, ShadowValue>) = ShadowValue.Obj(f.toMap())
    private fun layer(vararg f: Pair<String, ShadowValue>, removed: Set<List<String>> = emptySet()) =
        ShadowLayer(ShadowDocument(f.toMap()), removed)

    private fun interval(doc: ShadowDocument) =
        ((doc["telemetry"] as ShadowValue.Obj).fields["intervalSec"] as ShadowValue.Num).value.toInt()

    private fun fgAbsent(doc: ShadowDocument) =
        ((doc["thresholds"] as ShadowValue.Obj).fields["fgAbsentMin"] as? ShadowValue.Num)?.value?.toInt()

    private data class Row(
        val name: String,
        val profiles: Map<ProfileKey, ShadowLayer>,
        val interval: Int,
        val fg: Int?,
    )

    @Test
    fun resolveTable() = runTest {
        w.restaurant("r-1")
        val device = w.device("d-1", restaurantId = "r-1")
        val g = ProfileKey.GLOBAL
        val r = ProfileKey(ProfileScope.RESTAURANT, "r-1")
        val other = ProfileKey(ProfileScope.RESTAURANT, "r-2")
        val role = ProfileKey(ProfileScope.ROLE, "kitchen")
        val hall = ProfileKey(ProfileScope.ROLE, "hall")
        val dev = ProfileKey(ProfileScope.DEVICE, "d-1")
        val t = { s: Int -> layer("telemetry" to obj("intervalSec" to num(s))) }
        val defaults = interval(DefaultDesired.document)
        val rows = listOf(
            Row("no profiles — role default", emptyMap(), defaults, 10),
            Row("global under role default is hidden", mapOf(g to t(60)), defaults, 10),
            Row("role profile replaces default", mapOf(role to t(45)), 45, null),
            Row("global shows when role is partial", mapOf(g to t(60), role to layer()), 60, null),
            Row("restaurant over global", mapOf(g to t(60), r to t(90), role to layer()), 90, null),
            Row("restaurant over role", mapOf(r to t(90), role to t(120)), 90, null),
            Row("device over restaurant", mapOf(r to t(120), role to t(30), dev to t(15)), 15, null),
            Row("other restaurant ignored", mapOf(other to t(300), role to t(40)), 40, null),
            Row("other role ignored", mapOf(hall to t(300), role to t(41)), 41, null),
            Row(
                "nested thresholds merge",
                mapOf(g to layer("thresholds" to obj("fgAbsentMin" to num(7))), role to t(30)),
                30, 7,
            ),
            Row(
                "device removes inherited key",
                mapOf(
                    g to layer("thresholds" to obj("fgAbsentMin" to num(7))), role to t(30),
                    dev to layer(removed = setOf(listOf("thresholds", "fgAbsentMin"))),
                ),
                30, null,
            ),
            Row(
                "role default plus device patch",
                mapOf(dev to t(20)),
                20, 10,
            ),
        )
        rows.forEach { row ->
            w.seed { s ->
                s.copy(profiles = row.profiles.mapValues { (key, l) -> ParamProfile(key, l, 1, 0, "t") })
            }
            val doc = (resolved(device.id) as Outcome.Success).value.published
            assertWithMessage(row.name).that(interval(doc)).isEqualTo(row.interval)
            if (row.fg != null || row.name.contains("removes")) {
                assertWithMessage("${row.name} fg").that(fgAbsent(doc)).isEqualTo(row.fg)
            }
        }
    }

    @Test
    fun serverKeysAreNotPublishedAndWorkHoursComeFromTheRestaurant() = runTest {
        w.restaurant("r-1")
        val hours = WorkSchedule(mapOf("mon" to listOf(WorkInterval("09:00", "18:00"))))
        w.seed { s ->
            val r = s.restaurants.getValue(RestaurantId("r-1")).copy(workHours = hours)
            s.copy(restaurants = s.restaurants + (r.id to r))
        }
        val device = w.device("d-1", restaurantId = "r-1")
        val minApp = layer("minAppVersions" to obj("com.android.chrome" to num(600)))
        w.seed { it.copy(profiles = mapOf(ProfileKey.GLOBAL to ParamProfile(ProfileKey.GLOBAL, minApp, 1, 0, "t"))) }

        val result = (resolved(device.id) as Outcome.Success).value

        assertThat(result.published.fields).doesNotContainKey("minAppVersions")
        assertThat(result.full.fields).containsKey("minAppVersions")
        assertThat(result.published["timezone"]).isEqualTo(ShadowValue.Str("Europe/Moscow"))
        assertThat(result.published["workHours"].toString()).contains("09:00")
        assertThat(result.layers.map { it.key.scope }).containsExactly(
            ProfileScope.GLOBAL, ProfileScope.ROLE, ProfileScope.RESTAURANT, ProfileScope.DEVICE,
        ).inOrder()
        assertThat(result.layers.first().keys).containsExactly("minAppVersions")
    }

    @Test
    fun restaurantProfileChangesOnlyItsDevicesAndPublishesAfterCommit() = runTest {
        w.restaurant("r-1")
        w.restaurant("r-2", code = "MSK-002")
        w.device("d-1", restaurantId = "r-1")
        w.device("d-2", restaurantId = "r-2")
        w.device("d-3", restaurantId = "r-1", status = DeviceStatus.DECOMMISSIONED)
        listOf("d-1", "d-2", "d-3").forEach { w.shadow(it) }
        val kitchen = ProfileKey(ProfileScope.ROLE, "kitchen")
        val defaults = ParamProfile(kitchen, ShadowLayer(DefaultDesired.document), 1, 0, "t")
        w.seed { it.copy(profiles = mapOf(kitchen to defaults)) }
        val key = ProfileKey(ProfileScope.RESTAURANT, "r-1")

        val saved = update(key, layer("telemetry" to obj("intervalSec" to num(120))), 0, admin) as Outcome.Success
        val again = update(key, layer("telemetry" to obj("intervalSec" to num(120))), 1, admin) as Outcome.Success

        assertThat(saved.value.version).isEqualTo(1)
        assertThat(again.value.version).isEqualTo(2)
        assertThat(w.publisher.desired.map { it.first }).containsExactly(deviceId("d-1"))
        assertThat(w.db.state.shadows.getValue(deviceId("d-1")).desiredVersion).isEqualTo(2)
        assertThat(w.db.state.shadows.getValue(deviceId("d-2")).desiredVersion).isEqualTo(1)
        assertThat(w.bus.published.filterIsInstance<RealtimeEvent.ShadowChanged>().map { it.deviceId })
            .containsExactly(deviceId("d-1"))
        assertThat(w.db.state.audit.last().action).isEqualTo(AuditActions.PROFILE_UPDATE)
    }

    @Test
    fun versionConflictInvalidDocumentAndUnknownAreaAreRejected() = runTest {
        w.restaurant("r-1")
        w.device("d-1", restaurantId = "r-1")
        w.shadow("d-1")
        val key = ProfileKey(ProfileScope.RESTAURANT, "r-1")
        val bad = layer("telemetry" to obj("intervalSec" to num(1)))

        assertThat(update(key, layer(), 5, admin)).isEqualTo(Outcome.Failure(ServerError.Conflict("version_mismatch")))
        assertThat(update(key, bad, 0, admin)).isEqualTo(
            Outcome.Failure(
                ServerError.Validation("document.telemetryIntervalSec", "telemetryIntervalSec:out_of_range"),
            ),
        )
        assertThat(w.db.state.profiles).isEmpty()
        assertThat(update(ProfileKey(ProfileScope.RESTAURANT, "r-9"), layer(), 0, admin))
            .isEqualTo(Outcome.Failure(ServerError.NotFound("restaurant", "r-9")))
        assertThat(update(ProfileKey(ProfileScope.ROLE, "chef"), layer(), 0, admin))
            .isEqualTo(Outcome.Failure(ServerError.Validation("ref", "unknown_role")))
        assertThat(update(ProfileKey(ProfileScope.GLOBAL, "x"), layer(), 0, admin))
            .isEqualTo(Outcome.Failure(ServerError.Validation("ref", "must_be_dash")))
        assertThat(update(ProfileKey(ProfileScope.DEVICE, "d-9"), layer(), 0, admin))
            .isEqualTo(Outcome.Failure(ServerError.NotFound("device", "d-9")))
    }

    @Test
    fun appliedReportCountsAppliedAndExplainsTheRest() = runTest {
        w.restaurant("r-1")
        listOf("d-1", "d-2", "d-3", "d-4").forEach { w.device(it, restaurantId = "r-1", status = DeviceStatus.ONLINE) }
        w.device("d-5", restaurantId = "r-1", status = DeviceStatus.OFFLINE)
        listOf("d-1", "d-2", "d-3", "d-4", "d-5").forEach { w.shadow(it, version = 3) }
        val doc = DefaultDesired.document
        fun report(id: String, version: Long, document: ShadowDocument = doc, errors: List<String> = emptyList()) =
            w.seed { s ->
                val sh = s.shadows.getValue(deviceId(id))
                    .copy(reported = document, reportedVersion = version, errors = errors)
                s.copy(shadows = s.shadows + (sh.deviceId to sh))
            }
        report("d-1", 3)
        report("d-2", 3, errors = listOf("kiosk:requires_device_owner"))
        report("d-3", 3, ShadowDocument(doc.fields - "watchedApps"))
        report("d-4", 2)

        val result = (applied(ProfileKey(ProfileScope.RESTAURANT, "r-1")) as Outcome.Success).value

        assertThat(result.applied).isEqualTo(1)
        assertThat(result.total).isEqualTo(5)
        assertThat(result.pending.associate { it.device.id.value to it.reason }).containsExactly(
            "d-2", PendingReasons.ERRORS, "d-3", PendingReasons.DELTA, "d-4", PendingReasons.NOT_APPLIED,
            "d-5", PendingReasons.OFFLINE,
        )
        assertThat(result.errors).containsExactly("kiosk:requires_device_owner")
    }

    @Test
    fun shadowPutStoresTheDeviceLayerSoAProfileRecalculationKeepsIt() = runTest {
        w.restaurant("r-1")
        w.device("d-1", restaurantId = "r-1")
        w.shadow("d-1")
        val patch = ShadowDocument(mapOf("thresholds" to obj("fgAbsentMin" to num(3))))

        desired(deviceId("d-1"), patch, admin)
        val restaurant = ProfileKey(ProfileScope.RESTAURANT, "r-1")
        update(restaurant, layer("telemetry" to obj("intervalSec" to num(77))), 0, admin)

        val stored = w.db.state.profiles.getValue(ProfileKey(ProfileScope.DEVICE, "d-1"))
        assertThat(stored.layer.document.fields.keys).containsExactly("thresholds")
        val current = w.db.state.shadows.getValue(deviceId("d-1")).desired
        assertThat(fgAbsent(current)).isEqualTo(3)
        assertThat(interval(current)).isEqualTo(77)
    }

    @Test
    fun defaultsBecomeRoleProfilesOnceAndQueriesReadThem() = runTest {
        val ensure = EnsureDefaultProfiles(w.profiles, w.provisioningSettings.desired, w.tx, w.clock)

        assertThat(ensure()).isEqualTo(DeviceRole.entries.size)
        assertThat(ensure()).isEqualTo(0)
        assertThat(ListProfiles(w.profiles, w.tx)(ProfileScope.ROLE)).hasSize(DeviceRole.entries.size)
        assertThat(ListProfiles(w.profiles, w.tx)(ProfileScope.GLOBAL)).isEmpty()
        val kitchen = ProfileKey(ProfileScope.ROLE, "kitchen")
        assertThat((GetProfile(w.profiles, w.tx)(kitchen) as Outcome.Success).value.version).isEqualTo(1)
        assertThat(GetProfile(w.profiles, w.tx)(ProfileKey.GLOBAL))
            .isEqualTo(Outcome.Failure(ServerError.NotFound("profile", "global/-")))
        assertThat(resolved(deviceId("d-9"))).isEqualTo(Outcome.Failure(ServerError.NotFound("device", "d-9")))
        assertThat(ProfileScope.fromCode("device")).isEqualTo(ProfileScope.DEVICE)
        assertThat(ProfileScope.fromCode("x")).isNull()
    }
}
