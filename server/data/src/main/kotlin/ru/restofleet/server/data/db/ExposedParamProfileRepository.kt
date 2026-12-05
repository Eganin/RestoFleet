package ru.restofleet.server.data.db

import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import kotlinx.serialization.json.JsonObject
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.upsert
import ru.restofleet.server.domain.profile.ParamProfile
import ru.restofleet.server.domain.profile.ParamProfileRepository
import ru.restofleet.server.domain.profile.ProfileKey
import ru.restofleet.server.domain.profile.ProfileScope
import ru.restofleet.shared.protocol.RfJson
import ru.restofleet.shared.protocol.ShadowJson

/** `param_profiles` (реш. 618): документ слоя — JSON с явными `null` (удаления). */
internal class ExposedParamProfileRepository : ParamProfileRepository {
    override suspend fun find(key: ProfileKey): ParamProfile? = ParamProfilesTable.selectAll()
        .where { (ParamProfilesTable.scope eq key.scope.code) and (ParamProfilesTable.ref eq key.ref) }
        .singleOrNull()?.toProfile()

    override suspend fun list(scope: ProfileScope?): List<ParamProfile> = ParamProfilesTable.selectAll()
        .apply { scope?.let { where { ParamProfilesTable.scope eq it.code } } }
        .orderBy(ParamProfilesTable.scope to SortOrder.ASC, ParamProfilesTable.ref to SortOrder.ASC)
        .mapNotNull { it.toProfile() }

    override suspend fun upsert(profile: ParamProfile) {
        ParamProfilesTable.upsert {
            it[scope] = profile.key.scope.code
            it[ref] = profile.key.ref
            it[document] = documentOf(profile)
            it[version] = profile.version
            it[updatedAt] = profile.updatedAt.toTimestamp()
            it[updatedBy] = profile.updatedBy
        }
    }

    /** RV-15 (реш. 773): 0 — вставка без `ON CONFLICT UPDATE`; иначе `UPDATE … WHERE version = ?`. */
    override suspend fun saveVersioned(profile: ParamProfile, expectedVersion: Long): Boolean =
        if (expectedVersion == 0L) {
            ParamProfilesTable.insertIgnore {
                it[scope] = profile.key.scope.code
                it[ref] = profile.key.ref
                it[document] = documentOf(profile)
                it[version] = profile.version
                it[updatedAt] = profile.updatedAt.toTimestamp()
                it[updatedBy] = profile.updatedBy
            }.insertedCount == 1
        } else {
            ParamProfilesTable.update({
                (ParamProfilesTable.scope eq profile.key.scope.code) and (ParamProfilesTable.ref eq profile.key.ref) and
                    (ParamProfilesTable.version eq expectedVersion)
            }) {
                it[document] = documentOf(profile)
                it[version] = profile.version
                it[updatedAt] = profile.updatedAt.toTimestamp()
                it[updatedBy] = profile.updatedBy
            } == 1
        }

    private fun documentOf(profile: ParamProfile): String =
        RfJson.encodeToString(JsonObject.serializer(), ShadowJson.layerToJson(profile.layer))

    /** Строка с неизвестной областью или не-объектом (CHECK и запись это исключают) — пропускается. */
    private fun ResultRow.toProfile(): ParamProfile? {
        val scope = ProfileScope.fromCode(this[ParamProfilesTable.scope])
        val document = RfJson.parseToJsonElement(this[ParamProfilesTable.document]) as? JsonObject
        return if (scope == null || document == null) {
            null
        } else {
            ParamProfile(
                key = ProfileKey(scope, this[ParamProfilesTable.ref]),
                layer = ShadowJson.layerFromJson(document),
                version = this[ParamProfilesTable.version],
                updatedAt = this[ParamProfilesTable.updatedAt].toMillis(),
                updatedBy = this[ParamProfilesTable.updatedBy],
            )
        }
    }
}
