package ru.restofleet.server.data.db

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.batchUpsert
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import ru.restofleet.server.domain.alert.RuleId
import ru.restofleet.server.domain.ingest.DeviceApp
import ru.restofleet.server.domain.ingest.DeviceAppRepository
import ru.restofleet.server.domain.ingest.InstalledApp
import ru.restofleet.server.domain.rule.AlertRuleOverride
import ru.restofleet.server.domain.rule.AlertRuleRepository
import ru.restofleet.server.domain.rule.RuleScope
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.protocol.RfJson

/** `alert_rules` (реш. 619): параметры — JSON `{ключ: число}`. */
internal class ExposedAlertRuleRepository : AlertRuleRepository {
    private val paramsSerializer = MapSerializer(String.serializer(), Double.serializer())

    override suspend fun list(rule: RuleId?): List<AlertRuleOverride> = AlertRulesTable.selectAll()
        .apply { rule?.let { r -> where { AlertRulesTable.ruleId eq r.code } } }
        .orderBy(AlertRulesTable.ruleId to SortOrder.ASC, AlertRulesTable.scope to SortOrder.ASC)
        .mapNotNull { it.toOverride() }

    override suspend fun find(id: String): AlertRuleOverride? {
        val uuid = id.toUuidOrNull() ?: return null
        return AlertRulesTable.selectAll().where { AlertRulesTable.id eq uuid }.singleOrNull()?.toOverride()
    }

    override suspend fun insert(rule: AlertRuleOverride) {
        AlertRulesTable.insert {
            it[id] = rule.id.toUuid()
            it[ruleId] = rule.rule.code
            it[scope] = rule.scope.code
            it[ref] = rule.ref
            write(it, rule)
        }
    }

    override suspend fun update(rule: AlertRuleOverride, expectedVersion: Long): Boolean =
        AlertRulesTable.update({
            (AlertRulesTable.id eq rule.id.toUuid()) and (AlertRulesTable.version eq expectedVersion)
        }) { write(it, rule) } == 1

    override suspend fun delete(id: String) {
        val uuid = id.toUuidOrNull() ?: return
        AlertRulesTable.deleteWhere { AlertRulesTable.id eq uuid }
    }

    private fun write(row: org.jetbrains.exposed.v1.core.statements.UpdateBuilder<*>, rule: AlertRuleOverride) {
        row[AlertRulesTable.enabled] = rule.enabled
        row[AlertRulesTable.params] = RfJson.encodeToString(paramsSerializer, rule.params)
        row[AlertRulesTable.durationSec] = rule.durationSec
        row[AlertRulesTable.workHoursOnly] = rule.workHoursOnly
        row[AlertRulesTable.version] = rule.version
        row[AlertRulesTable.updatedAt] = rule.updatedAt.toTimestamp()
        row[AlertRulesTable.updatedBy] = rule.updatedBy
    }

    private fun ResultRow.toOverride(): AlertRuleOverride? {
        val rule = RuleId.fromCode(this[AlertRulesTable.ruleId])
        val scope = RuleScope.fromCode(this[AlertRulesTable.scope])
        return if (rule == null || scope == null) {
            null
        } else {
            AlertRuleOverride(
                id = this[AlertRulesTable.id].toString(), rule = rule, scope = scope, ref = this[AlertRulesTable.ref],
                enabled = this[AlertRulesTable.enabled],
                params = RfJson.decodeFromString(paramsSerializer, this[AlertRulesTable.params]),
                durationSec = this[AlertRulesTable.durationSec], workHoursOnly = this[AlertRulesTable.workHoursOnly],
                version = this[AlertRulesTable.version], updatedAt = this[AlertRulesTable.updatedAt].toMillis(),
                updatedBy = this[AlertRulesTable.updatedBy],
            )
        }
    }
}

/** `device_apps` (R-11, FR-CN-04). */
internal class ExposedDeviceAppRepository : DeviceAppRepository {
    override suspend fun upsert(deviceId: DeviceId, apps: List<InstalledApp>, at: Long) {
        if (apps.isEmpty()) return
        DeviceAppsTable.batchUpsert(apps, DeviceAppsTable.deviceId, DeviceAppsTable.pkg, shouldReturnGeneratedValues =
            false) {
            this[DeviceAppsTable.deviceId] = deviceId.value
            this[DeviceAppsTable.pkg] = it.pkg.take(MAX_PKG)
            this[DeviceAppsTable.versionCode] = it.versionCode
            this[DeviceAppsTable.versionName] = it.versionName?.take(MAX_NAME)
            this[DeviceAppsTable.updatedAt] = at.toTimestamp()
        }
    }

    override suspend fun remove(deviceId: DeviceId, pkg: String) {
        DeviceAppsTable.deleteWhere { (DeviceAppsTable.deviceId eq deviceId.value) and (DeviceAppsTable.pkg eq pkg) }
    }

    override suspend fun all(): List<DeviceApp> = DeviceAppsTable.selectAll().mapNotNull { row ->
        DeviceId.parse(row[DeviceAppsTable.deviceId])?.let {
            val updatedAt = row[DeviceAppsTable.updatedAt].toMillis()
            DeviceApp(it, row[DeviceAppsTable.pkg], row[DeviceAppsTable.versionCode], updatedAt)
        }
    }

    private companion object {
        const val MAX_PKG = 255
        const val MAX_NAME = 100
    }
}
