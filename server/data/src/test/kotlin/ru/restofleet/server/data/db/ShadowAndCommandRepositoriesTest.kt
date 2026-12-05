package ru.restofleet.server.data.db

import ru.restofleet.server.domain.ingest.ProbeReport
import ru.restofleet.server.domain.ingest.ProbeResult
import ru.restofleet.server.domain.rule.AlertRuleOverride
import ru.restofleet.server.domain.rule.RuleScope
import ru.restofleet.server.domain.alert.RuleId
import ru.restofleet.server.domain.ingest.InstalledApp
import ru.restofleet.server.domain.device.DeviceFilter
import ru.restofleet.server.domain.common.PageRequest
import ru.restofleet.server.domain.profile.ParamProfile
import ru.restofleet.server.domain.profile.ProfileKey
import ru.restofleet.server.domain.profile.ProfileScope
import ru.restofleet.shared.shadow.ShadowLayer
import ru.restofleet.server.domain.provisioning.DeviceCertificate
import ru.restofleet.server.domain.device.DeviceRole
import ru.restofleet.server.domain.command.GroupCommand
import ru.restofleet.server.domain.command.CommandConfirmation
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Test
import ru.restofleet.server.data.support.Samples
import ru.restofleet.server.data.support.Samples.T0
import ru.restofleet.server.data.support.TestDatabase
import ru.restofleet.server.domain.command.CommandReasons
import ru.restofleet.server.domain.command.CommandStatus
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.shadow.DefaultDesired
import ru.restofleet.server.domain.shadow.ReportedShadow
import ru.restofleet.server.domain.shadow.Shadow
import ru.restofleet.shared.shadow.ShadowDocument
import ru.restofleet.shared.shadow.ShadowValue

internal class ShadowAndCommandRepositoriesTest : PostgresTest() {
    private val shadows = ExposedShadowRepository()
    private val commands = ExposedCommandRepository()

    @Test
    fun `shadow round trip keeps documents, versions and errors`() {
        val d = givenDevice()
        val initial = Shadow.initial(d.id, DefaultDesired.document, T0)

        tx { shadows.insert(initial) }

        assertThat(tx { shadows.find(d.id) }).isEqualTo(initial)
        assertThat(tx { shadows.find(Samples.deviceId()) }).isNull()
        assertThat(TestDatabase.scalar("SELECT jsonb_typeof(desired) FROM shadows")).isEqualTo("object")
    }

    @Test
    fun `desired and reported are updated independently`() {
        val d = givenDevice()
        tx { shadows.insert(Shadow.initial(d.id, DefaultDesired.document, T0)) }
        val desired = ShadowDocument(mapOf("telemetry" to ShadowValue.Obj(mapOf("intervalSec" to ShadowValue.Num(60)))))
        val errors = listOf("watchedApps:empty")
        val reported = ReportedShadow(d.id, desired, appliedVersion = 2, appliedAt = T0 + 50, errors = errors)

        tx { shadows.updateDesired(d.id, desired, version = 2, at = T0 + 10) }
        tx { shadows.updateReported(reported, at = T0 + 60) }

        val stored = tx { shadows.find(d.id) }!!
        assertThat(stored.desired).isEqualTo(desired)
        assertThat(stored.desiredVersion).isEqualTo(2)
        assertThat(stored.desiredUpdatedAt).isEqualTo(T0 + 10)
        assertThat(stored.reported).isEqualTo(desired)
        assertThat(stored.reportedVersion).isEqualTo(2)
        assertThat(stored.appliedAt).isEqualTo(T0 + 50)
        assertThat(stored.reportedAt).isEqualTo(T0 + 60)
        assertThat(stored.errors).containsExactly("watchedApps:empty")
        assertThat(stored.delta.isEmpty).isTrue()
        assertThat(stored.isPending).isFalse()
    }

    @Test
    fun `findForUpdate holds the row until commit so concurrent version bumps serialize`() {
        val d = givenDevice()
        tx { shadows.insert(Shadow.initial(d.id, DefaultDesired.document, T0)) }
        val locked = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()

        runBlocking(Dispatchers.IO) {
            val first = async {
                TestDatabase.tx.inTransaction {
                    val s = shadows.findForUpdate(d.id)!!
                    locked.complete(Unit)
                    delay(300)
                    shadows.updateDesired(d.id, s.desired, s.desiredVersion + 1, T0 + 1)
                    synchronized(order) { order += "first" }
                }
            }
            val second = async {
                locked.await()
                TestDatabase.tx.inTransaction {
                    val s = shadows.findForUpdate(d.id)!!
                    synchronized(order) { order += "second saw ${s.desiredVersion}" }
                    shadows.updateDesired(d.id, s.desired, s.desiredVersion + 1, T0 + 2)
                }
            }
            first.await()
            second.await()
        }

        assertThat(order).containsExactly("first", "second saw 2").inOrder()
        assertThat(tx { shadows.find(d.id) }!!.desiredVersion).isEqualTo(3)
    }

    @Test
    fun `command round trip and update of state fields only`() {
        val d = givenDevice()
        val command = Samples.command(d.id)
        tx { commands.insert(command) }

        val done = command.copy(
            status = CommandStatus.SUCCEEDED,
            deliveredAt = T0 + 1,
            finishedAt = T0 + 2,
            result = mapOf("deviceTime" to "123"),
            reason = "ok",
        )
        tx { commands.update(done.copy(type = "reboot")) }

        assertThat(tx { commands.find(command.cmdId) }).isEqualTo(done)
        assertThat(tx { commands.findForUpdate(command.cmdId) }).isEqualTo(done)
        assertThat(tx { commands.find("c-none") }).isNull()
    }

    @Test
    fun `expireDue moves only pending commands past their expiry`() {
        val d = givenDevice()
        val due = Samples.command(d.id, expiresAt = T0 + 10)
        val dueDelivered = Samples.command(d.id, status = CommandStatus.DELIVERED, expiresAt = T0 + 10)
        val alive = Samples.command(d.id, expiresAt = T0 + 1_000)
        val finished = Samples.command(d.id, status = CommandStatus.SUCCEEDED, expiresAt = T0 + 10)
        tx { listOf(due, dueDelivered, alive, finished).forEach { commands.insert(it) } }

        val expired = tx { commands.expireDue(now = T0 + 11) }

        assertThat(expired).isEqualTo(2)
        listOf(due, dueDelivered).forEach {
            val c = tx { commands.find(it.cmdId) }!!
            assertThat(c.status).isEqualTo(CommandStatus.EXPIRED)
            assertThat(c.reason).isEqualTo(CommandReasons.EXPIRED)
            assertThat(c.finishedAt).isEqualTo(T0 + 11)
        }
        assertThat(tx { commands.find(alive.cmdId) }!!.status).isEqualTo(CommandStatus.QUEUED)
        assertThat(tx { commands.find(finished.cmdId) }!!.status).isEqualTo(CommandStatus.SUCCEEDED)
        assertThat(tx { commands.expireDue(now = T0 + 10) }).isEqualTo(0)
    }

    @Test
    fun `failUnfinished fails queued and delivered commands of one device only`() {
        val d = givenDevice()
        val other = givenDevice()
        val queued = Samples.command(d.id, cmdId = "c-q")
        val delivered = Samples.command(d.id, cmdId = "c-d", status = CommandStatus.DELIVERED)
        val finished = Samples.command(d.id, cmdId = "c-s", status = CommandStatus.SUCCEEDED)
        val foreign = Samples.command(other.id, cmdId = "c-f")
        tx { listOf(queued, delivered, finished, foreign).forEach { commands.insert(it) } }

        val failed = tx { commands.failUnfinished(d.id, CommandReasons.DECOMMISSIONED, now = T0 + 7) }

        assertThat(failed).isEqualTo(2)
        listOf(queued, delivered).forEach {
            val c = tx { commands.find(it.cmdId) }!!
            assertThat(c.status).isEqualTo(CommandStatus.FAILED)
            assertThat(c.reason).isEqualTo(CommandReasons.DECOMMISSIONED)
            assertThat(c.finishedAt).isEqualTo(T0 + 7)
        }
        assertThat(tx { commands.find(finished.cmdId) }!!.status).isEqualTo(CommandStatus.SUCCEEDED)
        assertThat(tx { commands.find(foreign.cmdId) }!!.status).isEqualTo(CommandStatus.QUEUED)
    }

    @Test
    fun `deliverQueued hands out each live queued command once, oldest first, only to its device`() {
        val d = givenDevice()
        val other = givenDevice()
        val older = Samples.command(d.id, cmdId = "c-b", createdAt = T0)
        val newer = Samples.command(d.id, cmdId = "c-a", createdAt = T0 + 5)
        val stale = Samples.command(d.id, expiresAt = T0 + 1)
        val delivered = Samples.command(d.id, status = CommandStatus.DELIVERED)
        val foreign = Samples.command(other.id)
        tx { listOf(newer, older, stale, delivered, foreign).forEach { commands.insert(it) } }

        val first = tx { commands.deliverQueued(d.id, now = T0 + 2) }
        val second = tx { commands.deliverQueued(d.id, now = T0 + 3) }

        assertThat(first.map { it.cmdId }).containsExactly("c-b", "c-a").inOrder()
        assertThat(first.map { it.status }.toSet()).containsExactly(CommandStatus.DELIVERED)
        assertThat(first.map { it.deliveredAt }.toSet()).containsExactly(T0 + 2)
        assertThat(second).isEmpty()
        assertThat(tx { commands.find(foreign.cmdId) }!!.status).isEqualTo(CommandStatus.QUEUED)
        assertThat(tx { commands.find(stale.cmdId) }!!.status).isEqualTo(CommandStatus.QUEUED)
    }

    @Test
    fun `group command rows carry the group id and long member ids, confirmations are one time rows`() {
        val restaurant = givenRestaurant()
        val d = givenDevice(restaurant)
        val groups = ExposedGroupCommandRepository()
        val confirmations = ExposedConfirmationRepository()
        val group = GroupCommand(
            "g-${Samples.uuid()}", restaurant.id, "ping", ShadowDocument.EMPTY, setOf(DeviceRole.KITCHEN), "admin", T0,
        )
        val member = Samples.command(d.id, cmdId = group.cmdIdFor(d.id)).copy(groupId = group.id)
        val user = Samples.uuid()
        val confirmation =
            CommandConfirmation("a".repeat(64), user, "device:${d.id.value}", "b".repeat(64), T0 + 120_000)

        tx { groups.insert(group) }
        tx { commands.insert(member) }
        tx { commands.insert(Samples.command(d.id)) }
        tx { confirmations.insert(confirmation) }
        tx { confirmations.markUsed(confirmation.tokenHash, T0 + 5) }

        assertThat(tx { groups.find(group.id) }).isEqualTo(group)
        assertThat(tx { groups.find("g-none") }).isNull()
        assertThat(member.cmdId.length).isGreaterThan(64)
        assertThat(tx { commands.listByGroup(group.id) }).containsExactly(member)
        assertThat(tx { confirmations.findForUpdate(confirmation.tokenHash) })
            .isEqualTo(confirmation.copy(usedAt = T0 + 5))
        assertThat(tx { confirmations.findForUpdate("c".repeat(64)) }).isNull()
    }

    @Test
    fun `device certificates are replaced on renewal and revoked on decommission`() {
        val d = givenDevice()
        val certificates = ExposedDeviceCertificateRepository()
        val first = DeviceCertificate("01", d.id, T0, T0 + 1_000)
        val second = DeviceCertificate("02", d.id, T0 + 10, T0 + 2_000)

        tx { certificates.insert(first) }
        tx { certificates.replaceCurrent(d.id, T0 + 10) }
        tx { certificates.insert(second) }

        assertThat(tx { certificates.current(d.id) }).isEqualTo(second)
        assertThat(tx { certificates.currentForUpdate(d.id) }).isEqualTo(second)
        assertThat(tx { certificates.revokeAll(d.id, T0 + 20) }).isEqualTo(2)
        assertThat(tx { certificates.current(d.id) }).isNull()
        assertThat(tx { certificates.revokeAll(d.id, T0 + 30) }).isEqualTo(0)
    }

    @Test
    fun `profile layers keep explicit removals and are upserted by scope and ref`() {
        val profiles = ExposedParamProfileRepository()
        val key = ProfileKey(ProfileScope.RESTAURANT, "r-1")
        val layer = ShadowLayer(
            ShadowDocument(mapOf("telemetry" to ShadowValue.Obj(mapOf("intervalSec" to ShadowValue.Num(60))))),
            setOf(listOf("thresholds", "fgAbsentMin")),
        )

        tx { profiles.upsert(ParamProfile(key, layer, 1, T0, "admin")) }
        tx { profiles.upsert(ParamProfile(key, layer, 2, T0 + 1, "support")) }
        tx { profiles.upsert(ParamProfile(ProfileKey.GLOBAL, ShadowLayer.EMPTY, 1, T0, "admin")) }

        assertThat(tx { profiles.find(key) }).isEqualTo(ParamProfile(key, layer, 2, T0 + 1, "support"))
        assertThat(tx { profiles.list(ProfileScope.RESTAURANT) }.map { it.key }).containsExactly(key)
        assertThat(tx { profiles.list() }).hasSize(2)
        assertThat(tx { profiles.find(ProfileKey(ProfileScope.ROLE, "kitchen")) }).isNull()
    }

    @Test
    fun `profile and rule writes check the expected version atomically`() {
        // RV-15 (реш. 773): параллельная правка с той же ожидаемой версией — конфликт, а не перезапись
        val profiles = ExposedParamProfileRepository()
        val key = ProfileKey(ProfileScope.RESTAURANT, Samples.uuid())
        val v1 = ParamProfile(key, ShadowLayer.EMPTY, 1, T0, "admin")

        assertThat(tx { profiles.saveVersioned(v1, 0) }).isTrue()
        assertThat(tx { profiles.saveVersioned(v1.copy(updatedBy = "other"), 0) }).isFalse()
        assertThat(tx { profiles.saveVersioned(v1.copy(version = 2), 1) }).isTrue()
        assertThat(tx { profiles.saveVersioned(v1.copy(version = 2, updatedBy = "late"), 1) }).isFalse()
        assertThat(tx { profiles.find(key) }!!.updatedBy).isEqualTo("admin")
        assertThat(tx { profiles.find(key) }!!.version).isEqualTo(2)

        val rules = ExposedAlertRuleRepository()
        val rule = AlertRuleOverride(
            Samples.uuid(), RuleId.R04, RuleScope.RESTAURANT, Samples.uuid(), true, emptyMap(), 60, false, 1, T0, "a",
        )
        tx { rules.insert(rule) }
        assertThat(tx { rules.update(rule.copy(version = 2), 1) }).isTrue()
        assertThat(tx { rules.update(rule.copy(version = 2, enabled = false), 1) }).isFalse()
        assertThat(tx { rules.find(rule.id) }!!.enabled).isTrue()
    }

    @Test
    fun `rule overrides, device apps and the app version filter round trip`() {
        val rules = ExposedAlertRuleRepository()
        val apps = ExposedDeviceAppRepository()
        val d = givenDevice()
        val other = givenDevice()
        val rule = AlertRuleOverride(
            Samples.uuid(), RuleId.R06, RuleScope.ROLE, "kitchen", true, mapOf("freeMbEnter" to 300.0), 60, false, 1,
            T0, "admin",
        )

        tx { rules.insert(rule) }
        tx { rules.update(rule.copy(enabled = false, version = 2), 1) }
        tx { apps.upsert(d.id, listOf(InstalledApp("com.android.chrome", 500, "5.0")), T0) }
        tx { apps.upsert(other.id, listOf(InstalledApp("com.android.chrome", 700)), T0) }
        tx { apps.upsert(d.id, listOf(InstalledApp("com.android.chrome", 550)), T0 + 1) }

        assertThat(tx { rules.find(rule.id) }).isEqualTo(rule.copy(enabled = false, version = 2))
        assertThat(tx { rules.list(RuleId.R06) }).hasSize(1)
        assertThat(tx { rules.list(RuleId.R01) }).isEmpty()
        assertThat(tx { apps.all() }.map { it.versionCode }).containsExactly(550L, 700L)
        val below = DeviceFilter(app = "com.android.chrome", appVersionLt = 600)
        assertThat(tx { devices.list(below, PageRequest.of()) }.map { it.id }).containsExactly(d.id)
        assertThat(tx { devices.list(DeviceFilter(app = "com.android.chrome"), PageRequest.of()) }).hasSize(2)
        tx { apps.remove(d.id, "com.android.chrome") }
        tx { rules.delete(rule.id) }
        assertThat(tx { apps.all() }).hasSize(1)
        assertThat(tx { rules.find(rule.id) }).isNull()
    }

    @Test
    fun `latency is the p95 of successful probes of a target per restaurant since the window start`() {
        val restaurant = givenRestaurant()
        val d = givenDevice(restaurant)
        val telemetry = ExposedTelemetryRepository()
        fun probe(ts: Long, ok: Boolean, ms: Long, target: String = "api") =
            ProbeReport(d.id, ts, listOf(ProbeResult(target, ok, 200, null, ms, null, null, null, null)))
        val rows = (1..20).map { probe(T0 + it, ok = true, ms = it * 100L) } +
            probe(T0 + 50, ok = false, ms = 99_999) + probe(T0 + 51, ok = true, ms = 99_999, target = "kds") +
            probe(T0 - 10_000, ok = true, ms = 99_999)
        tx { telemetry.insertProbes(rows) }

        val latency = tx { ExposedProbeHistoryRepository().latency("api", T0) }.single()

        assertThat(latency.restaurantId).isEqualTo(restaurant.id)
        assertThat(latency.samples).isEqualTo(20)
        assertThat(latency.p95Ms).isEqualTo(1905)
    }
}
