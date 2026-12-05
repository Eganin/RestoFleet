package ru.restofleet.server.data.db

import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import ru.restofleet.server.domain.audit.AuditActor
import ru.restofleet.server.domain.audit.AuditFilter
import ru.restofleet.server.domain.audit.AuditRecord
import ru.restofleet.server.domain.audit.AuditRepository
import ru.restofleet.server.domain.common.PageRequest
import ru.restofleet.shared.protocol.ShadowJson

/** `audit_log` (реш. 615): только вставка и чтение. */
internal class ExposedAuditRepository : AuditRepository {
    override suspend fun append(record: AuditRecord) {
        AuditLogTable.insert {
            it[id] = record.id.toUuid()
            it[ts] = record.ts.toTimestamp()
            it[userId] = record.actor.userId?.toUuidOrNull()
            it[login] = record.actor.login.take(LOGIN_MAX)
            it[role] = record.actor.role.take(ROLE_MAX)
            it[action] = record.action
            it[objectType] = record.objectType
            it[objectId] = record.objectId?.take(OBJECT_ID_MAX)
            it[summary] = record.summary
            it[details] = ShadowJson.encode(record.details)
        }
    }

    override suspend fun list(filter: AuditFilter, page: PageRequest): List<AuditRecord> {
        val conditions = listOfNotNull(
            filter.range.from?.let { AuditLogTable.ts greaterEq it.toTimestamp() },
            filter.range.to?.let { AuditLogTable.ts less it.toTimestamp() },
            filter.login?.let { AuditLogTable.login eq it },
            filter.action?.let { AuditLogTable.action eq it },
            filter.objectType?.let { AuditLogTable.objectType eq it },
            filter.objectId?.let { AuditLogTable.objectId eq it },
        )
        return AuditLogTable.selectAll()
            .where(conditions.fold(Op.TRUE as Op<Boolean>) { acc, op -> acc and op })
            .orderBy(AuditLogTable.ts to SortOrder.DESC, AuditLogTable.id to SortOrder.DESC)
            .limit(page.limit)
            .offset(page.offset)
            .map { it.toRecord() }
    }

    private fun ResultRow.toRecord() = AuditRecord(
        id = this[AuditLogTable.id].toString(),
        ts = this[AuditLogTable.ts].toMillis(),
        actor = AuditActor(this[AuditLogTable.userId]?.toString(), this[AuditLogTable.login], this[AuditLogTable.role]),
        action = this[AuditLogTable.action],
        objectType = this[AuditLogTable.objectType],
        objectId = this[AuditLogTable.objectId],
        summary = this[AuditLogTable.summary],
        details = ShadowJson.decode(this[AuditLogTable.details]),
    )

    private companion object {
        const val LOGIN_MAX = 64
        const val ROLE_MAX = 16
        const val OBJECT_ID_MAX = 128
    }
}
