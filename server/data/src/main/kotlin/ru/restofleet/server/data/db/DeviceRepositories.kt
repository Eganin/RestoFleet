package ru.restofleet.server.data.db

import org.jetbrains.exposed.v1.core.inSubQuery
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.LikePattern
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.count
import org.jetbrains.exposed.v1.core.exists
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.like
import org.jetbrains.exposed.v1.core.lowerCase
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.core.statements.UpdateBuilder
import org.jetbrains.exposed.v1.core.statements.UpdateStatement
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import ru.restofleet.server.domain.common.PageRequest
import ru.restofleet.server.domain.device.CredentialRepository
import ru.restofleet.server.domain.device.Device
import ru.restofleet.server.domain.device.DeviceAnnouncement
import ru.restofleet.server.domain.device.DeviceCounts
import ru.restofleet.server.domain.device.DeviceFilter
import ru.restofleet.server.domain.device.DeviceInfo
import ru.restofleet.server.domain.device.DeviceRepository
import ru.restofleet.server.domain.device.DeviceRole
import ru.restofleet.server.domain.device.DeviceStatus
import ru.restofleet.server.domain.device.DeviceTransport
import ru.restofleet.server.domain.device.FleetQueries
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.shared.kernel.DeviceId

/** `devices`: атомарные изменения статуса; выведенное из эксплуатации устройство не трогают (кроме [decommission]). */
internal class ExposedDeviceRepository : DeviceRepository {
    override suspend fun insert(device: Device) {
        DevicesTable.insert {
            it[id] = device.id.value
            it[restaurantId] = device.restaurantId.value.toUuid()
            it[role] = device.role.code
            it[name] = device.name
            it[status] = device.status.code
            it[transport] = device.transport?.code
            it[lastSeenAt] = device.lastSeenAt?.toTimestamp()
            it[decommissionedAt] = device.decommissionedAt?.toTimestamp()
            it[createdAt] = device.createdAt.toTimestamp()
            it.info(device.info)
            it[agentVersion] = device.agentVersion
            it[mode] = device.mode
        }
    }

    override suspend fun findById(id: DeviceId): Device? =
        DevicesTable.selectAll().where { DevicesTable.id eq id.value }.singleOrNull()?.toDevice()

    override suspend fun findByIds(ids: Collection<DeviceId>): List<Device> {
        if (ids.isEmpty()) return emptyList()
        return DevicesTable.selectAll().where { DevicesTable.id inList ids.map { it.value } }.map { it.toDevice() }
    }

    override suspend fun list(filter: DeviceFilter, page: PageRequest): List<Device> {
        val conditions = listOfNotNull(
            filter.restaurantId?.let { r ->
                r.value.toUuidOrNull()?.let { DevicesTable.restaurantId eq it } ?: return emptyList()
            },
            filter.role?.let { DevicesTable.role eq it.code },
            filter.status?.let { DevicesTable.status eq it.code },
            filter.agentVersion?.let { DevicesTable.agentVersion eq it },
            filter.query?.let(::matches),
            hasProblems().takeIf { filter.problemsOnly },
            filter.restaurantIds?.let { ids -> DevicesTable.restaurantId inList ids.uuids() },
            filter.app?.let { appFilter(it, filter.appVersionLt) },
        )
        return DevicesTable.join(RestaurantsTable, JoinType.INNER, DevicesTable.restaurantId, RestaurantsTable.id)
            .selectAll()
            .where(conditions.fold(Op.TRUE as Op<Boolean>) { acc, op -> acc and op })
            .orderBy(DevicesTable.createdAt to SortOrder.ASC, DevicesTable.id to SortOrder.ASC)
            .limit(page.limit)
            .offset(page.offset)
            .map { it.toDevice() }
    }

    override suspend fun activeIds(ids: Collection<DeviceId>): Set<DeviceId> {
        if (ids.isEmpty()) return emptySet()
        return DevicesTable.select(DevicesTable.id)
            .where { (DevicesTable.id inList ids.map { it.value }) and notDecommissioned() }
            .mapNotNull { DeviceId.parse(it[DevicesTable.id]) }
            .toSet()
    }

    override suspend fun markOnline(
        id: DeviceId,
        at: Long,
        transport: DeviceTransport,
        announcement: DeviceAnnouncement,
    ) {
        change(id) {
            it[status] = DeviceStatus.ONLINE.code
            it[lastSeenAt] = at.toTimestamp()
            it[DevicesTable.transport] = transport.code
            announcement.agentVersion?.let { v -> it[agentVersion] = v.take(MAX_VERSION) }
            announcement.mode?.let { m -> it[mode] = m.take(MAX_MODE) }
            announcement.info?.let { info -> it.info(info) }
        }
    }

    override suspend fun markOffline(id: DeviceId, at: Long) {
        change(id) { it[status] = DeviceStatus.OFFLINE.code }
    }

    override suspend fun touch(ids: Collection<DeviceId>, at: Long) {
        if (ids.isEmpty()) return
        DevicesTable.update({ (DevicesTable.id inList ids.map { it.value }) and notDecommissioned() }) {
            it[lastSeenAt] = at.toTimestamp()
        }
    }

    override suspend fun markStalePollersOffline(cutoff: Long): Int = DevicesTable.update({
        (DevicesTable.transport eq DeviceTransport.POLL.code) and
            (DevicesTable.status eq DeviceStatus.ONLINE.code) and
            (DevicesTable.lastSeenAt less cutoff.toTimestamp())
    }) { it[status] = DeviceStatus.OFFLINE.code }

    override suspend fun decommission(id: DeviceId, at: Long) {
        DevicesTable.update({ DevicesTable.id eq id.value }) {
            it[status] = DeviceStatus.DECOMMISSIONED.code
            it[decommissionedAt] = at.toTimestamp()
        }
    }
}

private const val MAX_VERSION = 64
private const val MAX_MODE = 32
private const val MAX_MODEL = 100
private const val MAX_OS = 32

/** Изменение строки устройства, если оно не выведено из эксплуатации. */
private fun change(id: DeviceId, body: DevicesTable.(UpdateStatement) -> Unit) {
    DevicesTable.update({ (DevicesTable.id eq id.value) and notDecommissioned() }, body = body)
}

private fun notDecommissioned(): Op<Boolean> = DevicesTable.status neq DeviceStatus.DECOMMISSIONED.code

/** `q`: подстрока без учёта регистра; `%`, `_` и `\` в запросе — буквально (реш. 424). */
private fun matches(query: String): Op<Boolean> {
    val pattern = LikePattern("%" + LikePattern.ofLiteral(query.lowercase()).pattern + "%", '\\')
    return listOf(DevicesTable.name, RestaurantsTable.code, RestaurantsTable.name, DevicesTable.model)
        .map<_, Op<Boolean>> { column -> column.lowerCase() like pattern }
        .reduce { acc, op -> acc or op }
}

/** Есть незакрытая тревога, не покрытая инцидентом (`problems=true`). */
private fun hasProblems(): Op<Boolean> = exists(
    AlertsTable.select(AlertsTable.id).where {
        (AlertsTable.deviceId eq DevicesTable.id) and notResolved() and AlertsTable.parentIncidentId.isNull()
    },
)

private fun UpdateBuilder<*>.info(info: DeviceInfo?) {
    this[DevicesTable.model] = info?.model?.take(MAX_MODEL)
    this[DevicesTable.manufacturer] = info?.manufacturer?.take(MAX_MODEL)
    this[DevicesTable.osVersion] = info?.osVersion?.take(MAX_OS)
    this[DevicesTable.apiLevel] = info?.apiLevel
}

private fun ResultRow.toDevice(): Device {
    val model = this[DevicesTable.model]
    val info = model?.let {
        DeviceInfo(
            model = it,
            manufacturer = this[DevicesTable.manufacturer].orEmpty(),
            osVersion = this[DevicesTable.osVersion].orEmpty(),
            apiLevel = this[DevicesTable.apiLevel] ?: 0,
        )
    }
    return Device(
        id = DeviceId.parse(this[DevicesTable.id]) ?: error("invalid device id in database"),
        restaurantId = RestaurantId(this[DevicesTable.restaurantId].toString()),
        role = DeviceRole.fromCode(this[DevicesTable.role]) ?: error("unknown role in database"),
        name = this[DevicesTable.name],
        status = DeviceStatus.fromCode(this[DevicesTable.status]) ?: error("unknown status in database"),
        transport = DeviceTransport.fromCode(this[DevicesTable.transport]),
        lastSeenAt = this[DevicesTable.lastSeenAt]?.toMillis(),
        decommissionedAt = this[DevicesTable.decommissionedAt]?.toMillis(),
        createdAt = this[DevicesTable.createdAt].toMillis(),
        info = info,
        agentVersion = this[DevicesTable.agentVersion],
        mode = this[DevicesTable.mode],
    )
}

/** Запросы по парку: учитываемые устройства для агрегатора и счётчики сводки. */
internal class ExposedFleetQueries : FleetQueries {
    override suspend fun fleet(seenSince: Long): List<Device> = DevicesTable.selectAll()
        .where { notDecommissioned() and (DevicesTable.lastSeenAt greaterEq seenSince.toTimestamp()) }
        .map { it.toDevice() }

    override suspend fun counts(offlineSince: Long, restaurantIds: Set<RestaurantId>?): DeviceCounts {
        val n = DevicesTable.id.count()
        val scope = restaurantIds?.let { ids -> DevicesTable.restaurantId inList ids.uuids() }
        val rows = DevicesTable.select(DevicesTable.restaurantId, DevicesTable.status, n)
            .where { scope?.let { notDecommissioned() and it } ?: notDecommissioned() }
            .groupBy(DevicesTable.restaurantId, DevicesTable.status)
            .map { row ->
                val restaurant = RestaurantId(row[DevicesTable.restaurantId].toString())
                Triple(restaurant, row[DevicesTable.status], row[n].toInt())
            }
        val recent = DevicesTable.select(n).where {
            val offline = (DevicesTable.status eq DeviceStatus.OFFLINE.code) and
                (DevicesTable.lastSeenAt greaterEq offlineSince.toTimestamp())
            scope?.let { offline and it } ?: offline
        }.single()[n].toInt()
        return DeviceCounts(
            total = rows.sumOf { it.third },
            online = rows.filter { it.second == DeviceStatus.ONLINE.code }.sumOf { it.third },
            offline = rows.filter { it.second == DeviceStatus.OFFLINE.code }.sumOf { it.third },
            offlineRecently = recent,
            byRestaurant = rows.groupBy({ it.first }, { it.third }).mapValues { (_, v) -> v.sum() },
            onlineByRestaurant = rows.filter { it.second == DeviceStatus.ONLINE.code }
                .groupBy({ it.first }, { it.third }).mapValues { (_, v) -> v.sum() },
        )
    }
}

/** `device_credentials`. */
internal class ExposedCredentialRepository : CredentialRepository {
    override suspend fun insert(deviceId: DeviceId, passwordHash: String, createdAt: Long) {
        DeviceCredentialsTable.insert {
            it[DeviceCredentialsTable.deviceId] = deviceId.value
            it[DeviceCredentialsTable.passwordHash] = passwordHash
            it[DeviceCredentialsTable.createdAt] = createdAt.toTimestamp()
        }
    }

    override suspend fun findActiveHash(deviceId: DeviceId): String? = DeviceCredentialsTable
        .select(DeviceCredentialsTable.passwordHash, DeviceCredentialsTable.revokedAt)
        .where { DeviceCredentialsTable.deviceId eq deviceId.value }
        .singleOrNull()
        ?.takeIf { it[DeviceCredentialsTable.revokedAt] == null }
        ?.get(DeviceCredentialsTable.passwordHash)

    override suspend fun revoke(deviceId: DeviceId, at: Long) {
        DeviceCredentialsTable.update({ DeviceCredentialsTable.deviceId eq deviceId.value }) {
            it[revokedAt] = at.toTimestamp()
        }
    }
}

/** FR-CN-04: устройство с пакетом [pkg] (и версией ниже [versionLt]) в `device_apps`. */
private fun appFilter(pkg: String, versionLt: Long?): Op<Boolean> {
    val apps = DeviceAppsTable.select(DeviceAppsTable.deviceId).where {
        val byPkg = DeviceAppsTable.pkg eq pkg
        versionLt?.let { byPkg and (DeviceAppsTable.versionCode less it) } ?: byPkg
    }
    return DevicesTable.id inSubQuery apps
}
