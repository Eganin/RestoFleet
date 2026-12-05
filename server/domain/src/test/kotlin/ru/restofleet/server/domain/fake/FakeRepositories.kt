package ru.restofleet.server.domain.fake

import ru.restofleet.server.domain.rule.AlertRuleOverride
import ru.restofleet.server.domain.rule.AlertRuleRepository
import ru.restofleet.server.domain.alert.RuleId
import ru.restofleet.server.domain.ingest.DeviceApp
import ru.restofleet.server.domain.ingest.DeviceAppRepository
import ru.restofleet.server.domain.ingest.InstalledApp
import ru.restofleet.server.domain.profile.ParamProfile
import ru.restofleet.server.domain.profile.ParamProfileRepository
import ru.restofleet.server.domain.profile.ProfileKey
import ru.restofleet.server.domain.profile.ProfileScope
import ru.restofleet.server.domain.provisioning.DeviceCertificateRepository
import ru.restofleet.server.domain.provisioning.DeviceCertificate
import ru.restofleet.server.domain.command.CommandConfirmation
import ru.restofleet.server.domain.command.ConfirmationRepository
import ru.restofleet.server.domain.command.GroupCommand
import ru.restofleet.server.domain.command.GroupCommandRepository

import ru.restofleet.server.domain.audit.AuditFilter
import ru.restofleet.server.domain.audit.AuditRecord
import ru.restofleet.server.domain.audit.AuditRepository

import ru.restofleet.server.domain.access.UserRestaurantRepository

import ru.restofleet.server.domain.auth.RefreshToken
import ru.restofleet.server.domain.auth.RefreshTokenRepository
import ru.restofleet.server.domain.auth.User
import ru.restofleet.server.domain.auth.UserRepository
import ru.restofleet.server.domain.command.Command
import ru.restofleet.server.domain.command.CommandReasons
import ru.restofleet.server.domain.command.CommandRepository
import ru.restofleet.server.domain.command.CommandStatus
import ru.restofleet.server.domain.common.PageRequest
import ru.restofleet.server.domain.common.TimeRange
import ru.restofleet.server.domain.device.CredentialRepository
import ru.restofleet.server.domain.device.Device
import ru.restofleet.server.domain.device.DeviceCounts
import ru.restofleet.server.domain.device.DeviceAnnouncement
import ru.restofleet.server.domain.device.DeviceFilter
import ru.restofleet.server.domain.device.DeviceRepository
import ru.restofleet.server.domain.device.DeviceStatus
import ru.restofleet.server.domain.device.DeviceTransport
import ru.restofleet.server.domain.device.FleetQueries
import ru.restofleet.server.domain.ingest.DeviceEvent
import ru.restofleet.server.domain.ingest.ProbeRecord
import ru.restofleet.server.domain.ingest.ProbeReport
import ru.restofleet.server.domain.ingest.TelemetryRepository
import ru.restofleet.server.domain.ingest.TelemetrySnapshot
import ru.restofleet.server.domain.presence.DeviceSession
import ru.restofleet.server.domain.presence.SessionRepository
import ru.restofleet.server.domain.provisioning.ProvisioningToken
import ru.restofleet.server.domain.provisioning.TokenRepository
import ru.restofleet.server.domain.restaurant.Restaurant
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.server.domain.restaurant.RestaurantRepository
import ru.restofleet.server.domain.shadow.ReportedShadow
import ru.restofleet.server.domain.shadow.Shadow
import ru.restofleet.server.domain.shadow.ShadowRepository
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.shadow.ShadowDocument

class FakeRestaurantRepository(private val db: InMemoryDb) : RestaurantRepository {
    override suspend fun insert(restaurant: Restaurant) =
        db.update { it.copy(restaurants = it.restaurants + (restaurant.id to restaurant)) }

    override suspend fun update(restaurant: Restaurant) = insert(restaurant)

    override suspend fun findById(id: RestaurantId): Restaurant? = db.read { it.restaurants[id] }

    override suspend fun findByCode(code: String): Restaurant? =
        db.read { s -> s.restaurants.values.firstOrNull { it.code == code } }

    override suspend fun list(): List<Restaurant> = db.read { s -> s.restaurants.values.sortedBy { it.code } }
}

class FakeDeviceRepository(private val db: InMemoryDb) : DeviceRepository {
    override suspend fun insert(device: Device) = db.update { it.copy(devices = it.devices + (device.id to device)) }

    override suspend fun findById(id: DeviceId): Device? = db.read { it.devices[id] }

    override suspend fun findByIds(ids: Collection<DeviceId>): List<Device> =
        db.read { s -> ids.mapNotNull { s.devices[it] } }

    override suspend fun list(filter: DeviceFilter, page: PageRequest): List<Device> = db.read { s ->
        s.devices.values
            .filter { filter.restaurantId == null || it.restaurantId == filter.restaurantId }
            .filter { filter.restaurantIds == null || it.restaurantId in filter.restaurantIds }
            .filter { d ->
                filter.app == null || s.apps[d.id to filter.app]?.let { a ->
                    filter.appVersionLt == null || a.versionCode < filter.appVersionLt
                } == true
            }
            .filter { filter.role == null || it.role == filter.role }
            .filter { filter.status == null || it.status == filter.status }
            .filter { filter.agentVersion == null || it.agentVersion == filter.agentVersion }
            .filter { d -> filter.query == null || matches(d, s.restaurants[d.restaurantId], filter.query) }
            .filter { d ->
                !filter.problemsOnly ||
                    s.alerts.values.any { it.deviceId == d.id && it.isActive && it.parentIncidentId == null }
            }
            .sortedWith(compareBy({ it.createdAt }, { it.id.value }))
            .drop(page.offset.toInt())
            .take(page.limit)
    }

    override suspend fun activeIds(ids: Collection<DeviceId>): Set<DeviceId> =
        db.read { s -> ids.filter { id -> s.devices[id]?.isDecommissioned == false }.toSet() }

    override suspend fun markOnline(
        id: DeviceId,
        at: Long,
        transport: DeviceTransport,
        announcement: DeviceAnnouncement,
    ) =
        change(id) {
            it.copy(
                status = DeviceStatus.ONLINE,
                lastSeenAt = at,
                transport = transport,
                agentVersion = announcement.agentVersion ?: it.agentVersion,
                mode = announcement.mode ?: it.mode,
                info = announcement.info ?: it.info,
            )
        }

    override suspend fun markOffline(id: DeviceId, at: Long) = change(id) { it.copy(status = DeviceStatus.OFFLINE) }

    override suspend fun touch(ids: Collection<DeviceId>, at: Long) =
        ids.forEach { id -> change(id) { it.copy(lastSeenAt = at) } }

    override suspend fun markStalePollersOffline(cutoff: Long): Int {
        val stale = db.read { s ->
            s.devices.values.filter {
                it.transport == DeviceTransport.POLL && it.status == DeviceStatus.ONLINE &&
                    (it.lastSeenAt ?: 0) < cutoff
            }
        }
        stale.forEach { d -> change(d.id) { it.copy(status = DeviceStatus.OFFLINE) } }
        return stale.size
    }

    override suspend fun decommission(id: DeviceId, at: Long) {
        db.update { s ->
            val d = s.devices.getValue(id)
            s.copy(devices = s.devices + (id to d.copy(status = DeviceStatus.DECOMMISSIONED, decommissionedAt = at)))
        }
    }

    private fun matches(device: Device, restaurant: Restaurant?, query: String): Boolean =
        listOfNotNull(device.name, restaurant?.code, restaurant?.name, device.info?.model)
            .any { it.contains(query, ignoreCase = true) }

    private fun change(id: DeviceId, transform: (Device) -> Device) = db.update { s ->
        val d = s.devices[id]
        if (d == null || d.isDecommissioned) s else s.copy(devices = s.devices + (id to transform(d)))
    }
}

class FakeFleetQueries(private val db: InMemoryDb) : FleetQueries {
    override suspend fun fleet(seenSince: Long): List<Device> = db.read { s ->
        s.devices.values.filter { !it.isDecommissioned && (it.lastSeenAt ?: Long.MIN_VALUE) >= seenSince }
    }

    override suspend fun counts(offlineSince: Long, restaurantIds: Set<RestaurantId>?): DeviceCounts = db.read { s ->
        val live = s.devices.values.filterNot { it.isDecommissioned }
            .filter { restaurantIds == null || it.restaurantId in restaurantIds }
        DeviceCounts(
            total = live.size,
            online = live.count { it.status == DeviceStatus.ONLINE },
            offline = live.count { it.status == DeviceStatus.OFFLINE },
            offlineRecently = live.count { it.status == DeviceStatus.OFFLINE && (it.lastSeenAt ?: 0) >= offlineSince },
            byRestaurant = live.groupingBy { it.restaurantId }.eachCount(),
            onlineByRestaurant = live.filter { it.status == DeviceStatus.ONLINE }
                .groupingBy { it.restaurantId }.eachCount(),
        )
    }
}

class FakeCredentialRepository(private val db: InMemoryDb) : CredentialRepository {
    override suspend fun insert(deviceId: DeviceId, passwordHash: String, createdAt: Long) =
        db.update {
            it.copy(credentials = it.credentials + (deviceId to StoredCredential(passwordHash, createdAt, null)))
        }

    override suspend fun findActiveHash(deviceId: DeviceId): String? =
        db.read { s -> s.credentials[deviceId]?.takeIf { it.revokedAt == null }?.hash }

    override suspend fun revoke(deviceId: DeviceId, at: Long) = db.update { s ->
        val c = s.credentials[deviceId] ?: return@update s
        s.copy(credentials = s.credentials + (deviceId to c.copy(revokedAt = at)))
    }
}

class FakeTokenRepository(private val db: InMemoryDb) : TokenRepository {
    override suspend fun insertAll(tokens: List<ProvisioningToken>) =
        db.update { s -> s.copy(tokens = s.tokens + tokens.associateBy { it.id }) }

    override suspend fun redeem(tokenHash: String, now: Long): ProvisioningToken? {
        val token = db.read { s ->
            s.tokens.values.firstOrNull { it.tokenHash == tokenHash && it.usedAt == null && it.expiresAt > now }
        } ?: return null
        val used = token.copy(usedAt = now)
        db.update { it.copy(tokens = it.tokens + (used.id to used)) }
        return used
    }

    override suspend fun findByHash(tokenHash: String): ProvisioningToken? =
        db.read { s -> s.tokens.values.firstOrNull { it.tokenHash == tokenHash } }

    override suspend fun attachDevice(tokenId: String, deviceId: DeviceId) = db.update { s ->
        s.copy(tokens = s.tokens + (tokenId to s.tokens.getValue(tokenId).copy(deviceId = deviceId)))
    }
}

class FakeSessionRepository(private val db: InMemoryDb) : SessionRepository {
    override suspend fun open(session: DeviceSession) = db.update { s ->
        if (s.sessions.any { it.deviceId == session.deviceId && it.connId == session.connId }) {
            s
        } else {
            s.copy(sessions = s.sessions + session)
        }
    }

    override suspend fun latest(deviceId: DeviceId): DeviceSession? =
        db.read { s -> s.sessions.filter { it.deviceId == deviceId }.maxByOrNull { it.connectedAt } }

    override suspend fun find(deviceId: DeviceId, connId: String): DeviceSession? =
        db.read { s -> s.sessions.firstOrNull { it.deviceId == deviceId && it.connId == connId } }

    override suspend fun latestFor(ids: Collection<DeviceId>): Map<DeviceId, DeviceSession> =
        ids.mapNotNull { id -> latest(id)?.let { id to it } }.toMap()

    override suspend fun close(deviceId: DeviceId, connId: String, at: Long, reason: String) = db.update { s ->
        s.copy(
            sessions = s.sessions.map {
                if (it.deviceId == deviceId && it.connId == connId &&
                    it.isOpen) it.copy(disconnectedAt = at, reason = reason) else it
            },
        )
    }

    override suspend fun closeOpen(deviceId: DeviceId, at: Long, reason: String, exceptConnId: String?) =
        db.update { s ->
        s.copy(
            sessions = s.sessions.map {
                if (it.deviceId == deviceId && it.isOpen && it.connId != exceptConnId) {
                    it.copy(disconnectedAt = at, reason = reason)
                } else {
                    it
                }
            },
        )
    }
}

class FakeShadowRepository(private val db: InMemoryDb) : ShadowRepository {
    var lockedFor = mutableListOf<DeviceId>()

    override suspend fun insert(shadow: Shadow) =
        db.update { it.copy(shadows = it.shadows + (shadow.deviceId to shadow)) }

    override suspend fun find(deviceId: DeviceId): Shadow? = db.read { it.shadows[deviceId] }

    override suspend fun findForUpdate(deviceId: DeviceId): Shadow? = find(deviceId).also { lockedFor += deviceId }

    override suspend fun updateDesired(deviceId: DeviceId, desired: ShadowDocument, version: Long, at: Long) =
        db.update { s ->
            val sh = s.shadows.getValue(deviceId)
            val updated = sh.copy(desired = desired, desiredVersion = version, desiredUpdatedAt = at)
            s.copy(shadows = s.shadows + (deviceId to updated))
        }

    override suspend fun updateReported(report: ReportedShadow, at: Long) = db.update { s ->
        val sh = s.shadows.getValue(report.deviceId)
        val updated = sh.copy(
            reported = report.document,
            reportedVersion = report.appliedVersion,
            appliedAt = report.appliedAt,
            reportedAt = at,
            errors = report.errors,
        )
        s.copy(shadows = s.shadows + (report.deviceId to updated))
    }

    override suspend fun listActive(): List<Shadow> = db.read { s ->
        s.shadows.values.filter { sh -> s.devices[sh.deviceId]?.isDecommissioned == false }
    }
}

class FakeTelemetryRepository(private val db: InMemoryDb) : TelemetryRepository {
    override suspend fun insertTelemetry(items: List<TelemetrySnapshot>): Int {
        var inserted = 0
        db.update { s ->
            val fresh = items.filter { t -> s.telemetry.none { it.deviceId == t.deviceId && it.ts == t.ts } }
                .distinctBy { it.deviceId to it.ts }
            inserted = fresh.size
            s.copy(telemetry = s.telemetry + fresh)
        }
        return inserted
    }

    override suspend fun insertProbes(reports: List<ProbeReport>): Int {
        var inserted = 0
        db.update { s ->
            val rows = reports.flatMap { r -> r.results.map { ProbeRecord(r.deviceId, r.ts, it) } }
                .filter { p -> s.probes.none { it.deviceId == p.deviceId && it.ts == p.ts &&
                    it.result.target == p.result.target } }
            inserted = rows.size
            s.copy(probes = s.probes + rows)
        }
        return inserted
    }

    override suspend fun insertEvents(events: List<DeviceEvent>): Int {
        db.update { it.copy(events = it.events + events) }
        return events.size
    }

    override suspend fun latest(deviceId: DeviceId): TelemetrySnapshot? =
        db.read { s -> s.telemetry.filter { it.deviceId == deviceId }.maxByOrNull { it.ts } }

    override suspend fun latestFor(ids: Collection<DeviceId>): Map<DeviceId, TelemetrySnapshot> =
        ids.mapNotNull { id -> latest(id)?.let { id to it } }.toMap()

    override suspend fun telemetry(deviceId: DeviceId, range: TimeRange, page: PageRequest): List<TelemetrySnapshot> =
        db.read { s -> s.telemetry.filter { it.deviceId == deviceId &&
            range.has(it.ts) }.sortedByDescending { it.ts }.page(page) }

    override suspend fun probes(
        deviceId: DeviceId,
        range: TimeRange,
        target: String?,
        page: PageRequest,
    ): List<ProbeRecord> =
        db.read { s ->
            s.probes.filter { it.deviceId == deviceId && range.has(it.ts) &&
                (target == null || it.result.target == target) }
                .sortedByDescending { it.ts }.page(page)
        }

    override suspend fun events(
        deviceId: DeviceId,
        range: TimeRange,
        type: String?,
        page: PageRequest,
    ): List<DeviceEvent> =
        db.read { s ->
            s.events.filter { it.deviceId == deviceId && range.has(it.ts) && (type == null || it.type == type) }
                .sortedByDescending { it.ts }.page(page)
        }

    private fun TimeRange.has(ts: Long) = (from == null || ts >= from) && (to == null || ts < to)

    private fun <T> List<T>.page(page: PageRequest) = drop(page.offset.toInt()).take(page.limit)
}

class FakeCommandRepository(private val db: InMemoryDb) : CommandRepository {
    override suspend fun insert(command: Command) =
        db.update { it.copy(commands = it.commands + (command.cmdId to command)) }

    override suspend fun find(cmdId: String): Command? = db.read { it.commands[cmdId] }

    override suspend fun findForUpdate(cmdId: String): Command? = find(cmdId)

    override suspend fun listByDevice(deviceId: DeviceId, page: PageRequest): List<Command> = db.read { s ->
        s.commands.values.filter { it.deviceId == deviceId }
            .sortedWith(compareByDescending<Command> { it.createdAt }.thenByDescending { it.cmdId })
            .drop(page.offset.toInt()).take(page.limit)
    }

    override suspend fun update(command: Command) = insert(command)

    override suspend fun expireDue(now: Long): Int {
        val due = db.read { s ->
            s.commands.values.filter {
                (it.status == CommandStatus.QUEUED || it.status == CommandStatus.DELIVERED) && it.expiresAt < now
            }
        }
        due.forEach {
            insert(it.copy(status = CommandStatus.EXPIRED, finishedAt = now, reason = CommandReasons.EXPIRED))
        }
        return due.size
    }

    override suspend fun failUnfinished(deviceId: DeviceId, reason: String, now: Long): Int {
        val open = db.read { s ->
            s.commands.values.filter {
                it.deviceId == deviceId && (it.status == CommandStatus.QUEUED || it.status == CommandStatus.DELIVERED)
            }
        }
        open.forEach { insert(it.copy(status = CommandStatus.FAILED, finishedAt = now, reason = reason)) }
        return open.size
    }

    override suspend fun deliverQueued(deviceId: DeviceId, now: Long): List<Command> {
        val queued = db.read { s ->
            s.commands.values.filter { it.deviceId == deviceId && it.status == CommandStatus.QUEUED &&
                it.expiresAt > now }
                .sortedBy { it.createdAt }
        }
        return queued.map { it.copy(status = CommandStatus.DELIVERED, deliveredAt = now).also { c -> insert(c) } }
    }

    override suspend fun listByGroup(groupId: String): List<Command> =
        db.read { s -> s.commands.values.filter { it.groupId == groupId }.sortedBy { it.cmdId } }
}

class FakeUserRepository(private val db: InMemoryDb) : UserRepository {
    override suspend fun insert(user: User) = db.update { it.copy(users = it.users + (user.id to user)) }

    override suspend fun findByLogin(login: String): User? =
        db.read { s -> s.users.values.firstOrNull { it.login == login } }

    override suspend fun findById(id: String): User? = db.read { it.users[id] }

    override suspend fun updatePassword(id: String, passwordHash: String) =
        db.update { s -> s.copy(users = s.users + (id to s.users.getValue(id).copy(passwordHash = passwordHash))) }

    override suspend fun updateRole(id: String, role: String) =
        db.update { s -> s.copy(users = s.users + (id to s.users.getValue(id).copy(role = role))) }

    override suspend fun setDisabled(id: String, at: Long?) =
        db.update { s -> s.copy(users = s.users + (id to s.users.getValue(id).copy(disabledAt = at))) }

    override suspend fun invalidateSessions(id: String, at: Long) =
        db.update { s -> s.copy(users = s.users + (id to s.users.getValue(id).copy(sessionsValidAfter = at))) }
}

class FakeRefreshTokenRepository(private val db: InMemoryDb) : RefreshTokenRepository {
    override suspend fun insert(token: RefreshToken) =
        db.update { it.copy(refreshTokens = it.refreshTokens + (token.id to token)) }

    override suspend fun consume(tokenHash: String, now: Long): RefreshToken? {
        val token = db.read { s ->
            s.refreshTokens.values.firstOrNull { it.tokenHash == tokenHash && it.revokedAt == null &&
                it.expiresAt > now }
        } ?: return null
        val revoked = token.copy(revokedAt = now)
        insert(revoked)
        return revoked
    }

    override suspend fun findByHash(tokenHash: String): RefreshToken? =
        db.read { s -> s.refreshTokens.values.firstOrNull { it.tokenHash == tokenHash } }

    override suspend fun revokeFamily(familyId: String, now: Long): Int {
        val active = db.read { s -> s.refreshTokens.values.filter { it.familyId == familyId && it.revokedAt == null } }
        active.forEach { insert(it.copy(revokedAt = now)) }
        return active.size
    }

    override suspend fun hasActive(familyId: String, now: Long): Boolean =
        db.read { s ->
            s.refreshTokens.values.any { it.familyId == familyId && it.revokedAt == null && it.expiresAt > now }
        }

    override suspend fun activeSuccessor(tokenId: String, now: Long): RefreshToken? = db.read { s ->
        s.refreshTokens.values.firstOrNull { it.rotatedFrom == tokenId && it.revokedAt == null && it.expiresAt > now }
    }

    override suspend fun revoke(tokenId: String, now: Long): Boolean {
        val token = db.read { s -> s.refreshTokens[tokenId]?.takeIf { it.revokedAt == null } } ?: return false
        insert(token.copy(revokedAt = now))
        return true
    }

    override suspend fun revokeAll(userId: String, now: Long): Int {
        val active = db.read { s -> s.refreshTokens.values.filter { it.userId == userId && it.revokedAt == null } }
        active.forEach { insert(it.copy(revokedAt = now)) }
        return active.size
    }
}

class FakeUserRestaurantRepository(private val db: InMemoryDb) : UserRestaurantRepository {
    override suspend fun restaurantsOf(userId: String): Set<RestaurantId> =
        db.read { it.userRestaurants[userId].orEmpty() }

    override suspend fun replace(userId: String, restaurantIds: Set<RestaurantId>) =
        db.update { it.copy(userRestaurants = it.userRestaurants + (userId to restaurantIds)) }
}

class FakeAuditRepository(private val db: InMemoryDb) : AuditRepository {
    override suspend fun append(record: AuditRecord) = db.update { it.copy(audit = it.audit + record) }

    override suspend fun list(filter: AuditFilter, page: PageRequest): List<AuditRecord> = db.read { s ->
        s.audit
            .filter { r -> filter.range.from?.let { r.ts >= it } ?: true }
            .filter { r -> filter.range.to?.let { r.ts < it } ?: true }
            .filter { filter.login == null || it.actor.login == filter.login }
            .filter { filter.action == null || it.action == filter.action }
            .filter { filter.objectType == null || it.objectType == filter.objectType }
            .filter { filter.objectId == null || it.objectId == filter.objectId }
            .sortedWith(compareByDescending<AuditRecord> { it.ts }.thenByDescending { it.id })
            .drop(page.offset.toInt()).take(page.limit)
    }
}

class FakeGroupCommandRepository(private val db: InMemoryDb) : GroupCommandRepository {
    override suspend fun insert(group: GroupCommand) = db.update { it.copy(groups = it.groups + (group.id to group)) }

    override suspend fun find(id: String): GroupCommand? = db.read { it.groups[id] }
}

class FakeConfirmationRepository(private val db: InMemoryDb) : ConfirmationRepository {
    override suspend fun insert(confirmation: CommandConfirmation) =
        db.update { it.copy(confirmations = it.confirmations + (confirmation.tokenHash to confirmation)) }

    override suspend fun findForUpdate(tokenHash: String): CommandConfirmation? =
        db.read { it.confirmations[tokenHash] }

    override suspend fun markUsed(tokenHash: String, at: Long) = db.update { s ->
        s.copy(confirmations = s.confirmations + (tokenHash to s.confirmations.getValue(tokenHash).copy(usedAt = at)))
    }
}

class FakeDeviceCertificateRepository(private val db: InMemoryDb) : DeviceCertificateRepository {
    override suspend fun insert(certificate: DeviceCertificate) =
        db.update { it.copy(certificates = it.certificates + certificate) }

    override suspend fun current(deviceId: DeviceId): DeviceCertificate? = db.read { s ->
        s.certificates.filter { it.deviceId == deviceId && it.replacedAt == null && it.revokedAt == null }
            .maxByOrNull { it.issuedAt }
    }

    /** Устройства, чьё продление шло под блокировкой (RV-5). */
    val lockedForRenewal = mutableListOf<DeviceId>()

    override suspend fun currentForUpdate(deviceId: DeviceId): DeviceCertificate? {
        lockedForRenewal += deviceId
        return current(deviceId)
    }

    override suspend fun replaceCurrent(deviceId: DeviceId, at: Long) = db.update { s ->
        s.copy(
            certificates = s.certificates.map {
                val current = it.deviceId == deviceId && it.replacedAt == null && it.revokedAt == null
                if (current) it.copy(replacedAt = at) else it
            },
        )
    }

    override suspend fun revokeAll(deviceId: DeviceId, at: Long): Int {
        val n = db.read { s -> s.certificates.count { it.deviceId == deviceId && it.revokedAt == null } }
        db.update { s ->
            s.copy(
                certificates = s.certificates.map {
                    if (it.deviceId == deviceId && it.revokedAt == null) it.copy(revokedAt = at) else it
                },
            )
        }
        return n
    }
}

class FakeParamProfileRepository(private val db: InMemoryDb) : ParamProfileRepository {
    /** Обращения к хранилищу (RV-16: слои читаются один раз на проход). */
    var reads = 0
        private set

    /** Вызывается перед атомарной записью — имитация параллельной правки (RV-15). */
    var beforeSave: (suspend () -> Unit)? = null

    override suspend fun find(key: ProfileKey): ParamProfile? = db.read { it.profiles[key] }.also { reads++ }

    override suspend fun saveVersioned(profile: ParamProfile, expectedVersion: Long): Boolean {
        beforeSave?.invoke()
        if ((db.read { it.profiles[profile.key] }?.version ?: 0L) != expectedVersion) return false
        upsert(profile)
        return true
    }

    override suspend fun list(scope: ProfileScope?): List<ParamProfile> = db.read { s ->
        s.profiles.values.filter { scope == null || it.key.scope == scope }
            .sortedWith(compareBy({ it.key.scope }, { it.key.ref }))
    }

    override suspend fun upsert(profile: ParamProfile) =
        db.update { it.copy(profiles = it.profiles + (profile.key to profile)) }
}

class FakeAlertRuleRepository(private val db: InMemoryDb) : AlertRuleRepository {
    override suspend fun list(rule: RuleId?): List<AlertRuleOverride> =
        db.read { s -> s.alertRules.values.filter { rule == null || it.rule == rule }.sortedBy { it.id } }

    override suspend fun find(id: String): AlertRuleOverride? = db.read { it.alertRules[id] }

    override suspend fun insert(rule: AlertRuleOverride) =
        db.update { it.copy(alertRules = it.alertRules + (rule.id to rule)) }

    override suspend fun update(rule: AlertRuleOverride, expectedVersion: Long): Boolean {
        if (db.read { it.alertRules[rule.id]?.version } != expectedVersion) return false
        insert(rule)
        return true
    }

    override suspend fun delete(id: String) = db.update { it.copy(alertRules = it.alertRules - id) }
}

class FakeDeviceAppRepository(private val db: InMemoryDb) : DeviceAppRepository {
    override suspend fun upsert(deviceId: DeviceId, apps: List<InstalledApp>, at: Long) = db.update { s ->
        s.copy(apps =
            s.apps + apps.associate { (deviceId to it.pkg) to DeviceApp(deviceId, it.pkg, it.versionCode, at) })
    }

    override suspend fun remove(deviceId: DeviceId, pkg: String) =
        db.update { it.copy(apps = it.apps - (deviceId to pkg)) }

    override suspend fun all(): List<DeviceApp> = db.read { it.apps.values.toList() }
}
