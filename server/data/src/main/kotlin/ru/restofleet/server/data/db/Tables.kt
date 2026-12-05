package ru.restofleet.server.data.db

import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone
import org.jetbrains.exposed.v1.json.jsonb

/** JSON-документ хранится текстом: разбор — в мапперах data-слоя, БД проверяет корректность (`jsonb`). */
private fun Table.json(name: String) = jsonb<String>(name, { it }, { it })

internal object RestaurantsTable : Table("restaurants") {
    val id = javaUUID("id")
    val code = varchar("code", 32)
    val name = varchar("name", 200)
    val city = varchar("city", 200)
    val address = varchar("address", 200)
    val timezone = varchar("timezone", 64)
    val createdAt = timestampWithTimeZone("created_at")
    val updatedAt = timestampWithTimeZone("updated_at")
    val workHours = json("work_hours").nullable()
    override val primaryKey = PrimaryKey(id)
}

internal object DevicesTable : Table("devices") {
    val id = varchar("id", 64)
    val restaurantId = javaUUID("restaurant_id")
    val role = varchar("role", 16)
    val name = varchar("name", 100).nullable()
    val status = varchar("status", 16)
    val transport = varchar("transport", 8).nullable()
    val lastSeenAt = timestampWithTimeZone("last_seen_at").nullable()
    val decommissionedAt = timestampWithTimeZone("decommissioned_at").nullable()
    val createdAt = timestampWithTimeZone("created_at")
    val model = varchar("model", 100).nullable()
    val manufacturer = varchar("manufacturer", 100).nullable()
    val osVersion = varchar("os_version", 32).nullable()
    val apiLevel = integer("api_level").nullable()
    val agentVersion = varchar("agent_version", 64).nullable()
    val mode = varchar("mode", 32).nullable()
    override val primaryKey = PrimaryKey(id)
}

internal object DeviceCredentialsTable : Table("device_credentials") {
    val deviceId = varchar("device_id", 64)
    val passwordHash = varchar("password_hash", 100)
    val createdAt = timestampWithTimeZone("created_at")
    val revokedAt = timestampWithTimeZone("revoked_at").nullable()
    override val primaryKey = PrimaryKey(deviceId)
}

internal object ProvisioningTokensTable : Table("provisioning_tokens") {
    val id = javaUUID("id")
    val tokenHash = char("token_hash", 64)
    val restaurantId = javaUUID("restaurant_id")
    val role = varchar("role", 16)
    val name = varchar("name", 100).nullable()
    val createdAt = timestampWithTimeZone("created_at")
    val expiresAt = timestampWithTimeZone("expires_at")
    val usedAt = timestampWithTimeZone("used_at").nullable()
    val deviceId = varchar("device_id", 64).nullable()
    override val primaryKey = PrimaryKey(id)
}

internal object DeviceSessionsTable : Table("device_sessions") {
    val deviceId = varchar("device_id", 64)
    val connId = varchar("conn_id", 64)
    val connectedAt = timestampWithTimeZone("connected_at")
    val disconnectedAt = timestampWithTimeZone("disconnected_at").nullable()
    val reason = varchar("reason", 32).nullable()
    override val primaryKey = PrimaryKey(deviceId, connId)
}

internal object ShadowsTable : Table("shadows") {
    val deviceId = varchar("device_id", 64)
    val desired = json("desired")
    val desiredVersion = long("desired_version")
    val desiredUpdatedAt = timestampWithTimeZone("desired_updated_at")
    val reported = json("reported").nullable()
    val reportedVersion = long("reported_version").nullable()
    val appliedAt = timestampWithTimeZone("applied_at").nullable()
    val reportedAt = timestampWithTimeZone("reported_at").nullable()
    val errors = json("errors")
    override val primaryKey = PrimaryKey(deviceId)
}

internal object TelemetryTable : Table("telemetry") {
    val deviceId = varchar("device_id", 64)
    val ts = timestampWithTimeZone("ts")
    val seq = long("seq")
    val batteryLevel = short("battery_level").nullable()
    val charging = bool("charging").nullable()
    val tempC = double("temp_c").nullable()
    val thermal = varchar("thermal", 16).nullable()
    val rssi = integer("rssi").nullable()
    val freeMb = long("free_mb").nullable()
    val availMb = long("avail_mb").nullable()
    val fgApp = varchar("fg_app", 255).nullable()
    val payload = json("payload")
    override val primaryKey = PrimaryKey(deviceId, ts)
}

internal object ProbeResultsTable : Table("probe_results") {
    val deviceId = varchar("device_id", 64)
    val ts = timestampWithTimeZone("ts")
    val target = varchar("target", 64)
    val ok = bool("ok")
    val status = integer("status").nullable()
    val error = varchar("error", 32).nullable()
    val totalMs = long("total_ms")
    val dnsMs = long("dns_ms").nullable()
    val connectMs = long("connect_ms").nullable()
    val tlsMs = long("tls_ms").nullable()
    val ttfbMs = long("ttfb_ms").nullable()
    override val primaryKey = PrimaryKey(deviceId, ts, target)
}

internal object EventsTable : Table("events") {
    val id = long("id").autoIncrement()
    val deviceId = varchar("device_id", 64)
    val ts = timestampWithTimeZone("ts")
    val type = varchar("type", 32)
    val payload = json("payload")
    override val primaryKey = PrimaryKey(id)
}

internal object CommandsTable : Table("commands") {
    val cmdId = varchar("cmd_id", 160)
    val deviceId = varchar("device_id", 64)
    val type = varchar("type", 64)
    val params = json("params")
    val status = varchar("status", 16)
    val createdAt = timestampWithTimeZone("created_at")
    val expiresAt = timestampWithTimeZone("expires_at")
    val deliveredAt = timestampWithTimeZone("delivered_at").nullable()
    val finishedAt = timestampWithTimeZone("finished_at").nullable()
    val result = json("result").nullable()
    val reason = text("reason").nullable()
    val groupId = varchar("group_id", 64).nullable()
    override val primaryKey = PrimaryKey(cmdId)
}

internal object UsersTable : Table("users") {
    val id = javaUUID("id")
    val login = varchar("login", 64)
    val passwordHash = varchar("password_hash", 100)
    val role = varchar("role", 16)
    val createdAt = timestampWithTimeZone("created_at")
    val disabledAt = timestampWithTimeZone("disabled_at").nullable()
    val sessionsValidAfter = timestampWithTimeZone("sessions_valid_after").nullable()
    override val primaryKey = PrimaryKey(id)
}

internal object UserRestaurantsTable : Table("user_restaurants") {
    val userId = javaUUID("user_id")
    val restaurantId = javaUUID("restaurant_id")
    override val primaryKey = PrimaryKey(userId, restaurantId)
}

internal object RefreshTokensTable : Table("refresh_tokens") {
    val id = javaUUID("id")
    val userId = javaUUID("user_id")
    val tokenHash = char("token_hash", 64)
    val createdAt = timestampWithTimeZone("created_at")
    val expiresAt = timestampWithTimeZone("expires_at")
    val revokedAt = timestampWithTimeZone("revoked_at").nullable()
    val familyId = javaUUID("family_id")
    val sessionExpiresAt = timestampWithTimeZone("session_expires_at")
    val rotatedFrom = javaUUID("rotated_from").nullable()
    override val primaryKey = PrimaryKey(id)
}

internal object AlertsTable : Table("alerts") {
    val id = javaUUID("id")
    val ruleId = varchar("rule_id", 8)
    val severity = varchar("severity", 16)
    val state = varchar("state", 16)
    val deviceId = varchar("device_id", 64)
    val restaurantId = javaUUID("restaurant_id")
    val target = varchar("target", 255).nullable()
    val openedAt = timestampWithTimeZone("opened_at")
    val ackBy = varchar("ack_by", 64).nullable()
    val ackAt = timestampWithTimeZone("ack_at").nullable()
    val resolvedAt = timestampWithTimeZone("resolved_at").nullable()
    val resolvedBy = varchar("resolved_by", 64).nullable()
    val comment = varchar("comment", 500).nullable()
    val auto = bool("auto")
    val parentIncidentId = javaUUID("parent_incident_id").nullable()
    val details = json("details")
    override val primaryKey = PrimaryKey(id)
}

internal object AlertConditionsTable : Table("alert_conditions") {
    val deviceId = varchar("device_id", 64)
    val ruleId = varchar("rule_id", 8)
    val target = varchar("target", 255)
    val facet = varchar("facet", 32)
    val since = timestampWithTimeZone("since")
    val details = json("details")
    override val primaryKey = PrimaryKey(deviceId, ruleId, target, facet)
}

internal object ProbeStatesTable : Table("probe_states") {
    val deviceId = varchar("device_id", 64)
    val target = varchar("target", 64)
    val state = varchar("state", 8)
    val since = timestampWithTimeZone("since")
    val lastResultAt = timestampWithTimeZone("last_result_at").nullable()
    val error = varchar("error", 32).nullable()
    override val primaryKey = PrimaryKey(deviceId, target)
}

internal object IncidentsTable : Table("incidents") {
    val id = javaUUID("id")
    val kind = varchar("kind", 32)
    val ruleId = varchar("rule_id", 8)
    val target = varchar("target", 64)
    val restaurants = json("restaurants")
    val startedAt = timestampWithTimeZone("started_at")
    val resolvedAt = timestampWithTimeZone("resolved_at").nullable()
    val resolveReason = varchar("resolve_reason", 16).nullable()
    val missedTicks = integer("missed_ticks")
    val ackBy = varchar("ack_by", 64).nullable()
    val ackAt = timestampWithTimeZone("ack_at").nullable()
    val comment = varchar("comment", 500).nullable()
    val evidence = json("evidence")
    override val primaryKey = PrimaryKey(id)
}

internal object ProbeAgg1mTable : Table("probe_agg_1m") {
    val restaurantId = javaUUID("restaurant_id")
    val target = varchar("target", 64)
    val bucket = timestampWithTimeZone("bucket")
    val devicesTotal = integer("devices_total")
    val devicesOnline = integer("devices_online")
    val targetOnline = integer("target_online")
    val targetDown = integer("target_down")
    val refDown = integer("ref_down")
    override val primaryKey = PrimaryKey(restaurantId, target, bucket)
}

internal object AuditLogTable : Table("audit_log") {
    val id = javaUUID("id")
    val ts = timestampWithTimeZone("ts")
    val userId = javaUUID("user_id").nullable()
    val login = varchar("login", 64)
    val role = varchar("role", 16)
    val action = varchar("action", 64)
    val objectType = varchar("object_type", 32)
    val objectId = varchar("object_id", 128).nullable()
    val summary = varchar("summary", 500)
    val details = json("details")
    override val primaryKey = PrimaryKey(id)
}

internal object CommandConfirmationsTable : Table("command_confirmations") {
    val tokenHash = varchar("token_hash", 64)
    val userId = javaUUID("user_id")
    val target = varchar("target", 128)
    val payloadHash = varchar("payload_hash", 64)
    val expiresAt = timestampWithTimeZone("expires_at")
    val usedAt = timestampWithTimeZone("used_at").nullable()
    override val primaryKey = PrimaryKey(tokenHash)
}

internal object GroupCommandsTable : Table("group_commands") {
    val id = varchar("id", 64)
    val restaurantId = javaUUID("restaurant_id")
    val type = varchar("type", 64)
    val params = json("params")
    val roles = array<String>("roles")
    val createdBy = varchar("created_by", 64)
    val createdAt = timestampWithTimeZone("created_at")
    override val primaryKey = PrimaryKey(id)
}

internal object DeviceCertificatesTable : Table("device_certificates") {
    val serial = varchar("serial", 40)
    val deviceId = varchar("device_id", 64)
    val issuedAt = timestampWithTimeZone("issued_at")
    val notAfter = timestampWithTimeZone("not_after")
    val replacedAt = timestampWithTimeZone("replaced_at").nullable()
    val revokedAt = timestampWithTimeZone("revoked_at").nullable()
    override val primaryKey = PrimaryKey(serial)
}

internal object ParamProfilesTable : Table("param_profiles") {
    val scope = varchar("scope", 16)
    val ref = varchar("ref", 64)
    val document = json("document")
    val version = long("version")
    val updatedAt = timestampWithTimeZone("updated_at")
    val updatedBy = varchar("updated_by", 64)
    override val primaryKey = PrimaryKey(scope, ref)
}

internal object AlertRulesTable : Table("alert_rules") {
    val id = javaUUID("id")
    val ruleId = varchar("rule_id", 8)
    val scope = varchar("scope", 16)
    val ref = varchar("ref", 64)
    val enabled = bool("enabled")
    val params = json("params")
    val durationSec = integer("duration_sec")
    val workHoursOnly = bool("work_hours_only")
    val version = long("version")
    val updatedAt = timestampWithTimeZone("updated_at")
    val updatedBy = varchar("updated_by", 64)
    override val primaryKey = PrimaryKey(id)
}

internal object DeviceAppsTable : Table("device_apps") {
    val deviceId = varchar("device_id", 64)
    val pkg = varchar("pkg", 255)
    val versionCode = long("version_code")
    val versionName = varchar("version_name", 100).nullable()
    val updatedAt = timestampWithTimeZone("updated_at")
    override val primaryKey = PrimaryKey(deviceId, pkg)
}
