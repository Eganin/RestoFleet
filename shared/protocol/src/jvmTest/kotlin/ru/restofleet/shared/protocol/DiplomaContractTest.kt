package ru.restofleet.shared.protocol

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Test
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.kernel.errorOrNull
import ru.restofleet.shared.kernel.getOrNull
import ru.restofleet.shared.protocol.dto.BroadcastCommandDto
import ru.restofleet.shared.protocol.dto.GroupCommandIds
import ru.restofleet.shared.protocol.dto.WorkHoursDto
import ru.restofleet.shared.protocol.dto.WorkIntervalDto
import ru.restofleet.shared.protocol.rest.CertificateDto
import ru.restofleet.shared.protocol.rest.CertificateRenewRequestDto
import ru.restofleet.shared.protocol.rest.RestPaths
import ru.restofleet.shared.protocol.rest.ProvisionRequestDto
import ru.restofleet.shared.protocol.rest.ProvisioningQr
import ru.restofleet.shared.protocol.rest.ProvisioningQrPayload
import ru.restofleet.shared.protocol.dto.DeviceInfoDto
import ru.restofleet.shared.protocol.rest.console.CommandConfirmationDto
import ru.restofleet.shared.protocol.rest.console.ConsolePaths
import ru.restofleet.shared.protocol.rest.console.PermissionCodes
import ru.restofleet.shared.protocol.rest.console.ProfileScopes
import ru.restofleet.shared.protocol.rest.console.UpdateRestaurantRequestDto
import ru.restofleet.shared.protocol.rest.console.UserRoleCodes
import ru.restofleet.shared.shadow.ShadowLayer
import ru.restofleet.shared.shadow.ShadowValue
import ru.restofleet.shared.shadow.WeekDay

/** Контракт этапа Д (ДМ1, реш. 611): QR, broadcast, слой профиля в JSON, рабочие часы, пути, секреты. */
class DiplomaContractTest {

    // --- QR провижининга (реш. 624) ---

    @Test
    fun qrEncodeParseRoundTrip() {
        val payload = ProvisioningQrPayload(apiUrl = "https://rf.example.ru:8443/api/v1", code = "RFP-7K3M-9QXA-2WBD")
        val text = ProvisioningQr.encode(payload)
        assertThat(text).startsWith("restofleet://provision?v=1&api=")
        assertThat(text).contains("&code=RFP-7K3M-9QXA-2WBD")
        assertThat(text).doesNotContain("https://")
        assertThat(ProvisioningQr.parse(text).getOrNull()).isEqualTo(payload)
    }

    @Test
    fun qrParseTable() {
        val api = "https%3A%2F%2Frf.example.ru%2Fapi%2Fv1"
        val cases = listOf(
            "restofleet://provision?v=1&api=$api&code=ABCD-1234" to null,
            "restofleet://provision?code=ABCD-1234&api=$api&v=1" to null,
            "" to ProvisioningQr.INVALID_QR,
            "https://rf.example.ru" to ProvisioningQr.INVALID_QR,
            "restofleet://other?v=1&api=$api&code=ABCD-1234" to ProvisioningQr.INVALID_QR,
            "restofleet://provision?v=2&api=$api&code=ABCD-1234" to ProvisioningQr.UNSUPPORTED_VERSION,
            "restofleet://provision?api=$api&code=ABCD-1234" to ProvisioningQr.UNSUPPORTED_VERSION,
            "restofleet://provision?v=1&code=ABCD-1234" to ProvisioningQr.INVALID_QR,
            "restofleet://provision?v=1&api=http%3A%2F%2Frf.example.ru&code=ABCD-1234" to ProvisioningQr.API_NOT_HTTPS,
            "restofleet://provision?v=1&api=https%3A%2F%2F&code=ABCD-1234" to ProvisioningQr.API_NOT_HTTPS,
            "restofleet://provision?v=1&api=https%3A%2F%2Fa%20b&code=ABCD-1234" to ProvisioningQr.API_NOT_HTTPS,
            "restofleet://provision?v=1&api=$api" to ProvisioningQr.INVALID_CODE,
            "restofleet://provision?v=1&api=$api&code=AB" to ProvisioningQr.INVALID_CODE,
            "restofleet://provision?v=1&api=$api&code=ABCD%201234" to ProvisioningQr.INVALID_CODE,
            "restofleet://provision?v=1&api=$api&code=${"A".repeat(65)}" to ProvisioningQr.INVALID_CODE,
            "restofleet://provision?v=1&api=$api&code=ABCD-1234&x=" + "y".repeat(600) to ProvisioningQr.INVALID_QR,
            "restofleet://provision?v=1&api=%ZZ&code=ABCD-1234" to ProvisioningQr.INVALID_QR,
        )
        cases.forEach { (text, error) ->
            val result = ProvisioningQr.parse(text)
            assertWithMessage(text.take(80)).that(result.errorOrNull()).isEqualTo(error)
        }
    }

    @Test
    fun qrEncodeRejectsInvalidPayload() {
        val bad = listOf(
            ProvisioningQrPayload("http://rf.example.ru", "ABCD-1234"),
            ProvisioningQrPayload("https://rf.example.ru", "AB"),
        )
        bad.forEach { payload ->
            val thrown = runCatching { ProvisioningQr.encode(payload) }.exceptionOrNull()
            assertWithMessage(payload.apiUrl).that(thrown).isInstanceOf(IllegalArgumentException::class.java)
            assertThat(thrown?.message.orEmpty()).doesNotContain(payload.code)
        }
    }

    @Test
    fun qrPayloadHidesCode() {
        val payload = ProvisioningQrPayload("https://rf.example.ru", "SECRET-CODE-1")
        assertThat(payload.toString()).doesNotContain("SECRET-CODE-1")
        assertThat(payload.toString()).contains("https://rf.example.ru")
    }

    // --- MQTT: broadcast ресторана и групповые команды (реш. 614) ---

    @Test
    fun restaurantBroadcastTopic() {
        assertThat(Topics.restaurantBroadcast("r-msk-001")).isEqualTo("rf/v1/rest/r-msk-001/broadcast")
        assertThat(Topics.restaurantIdOfBroadcast("rf/v1/rest/r-msk-001/broadcast")).isEqualTo("r-msk-001")
        listOf("rf/v1/rest//broadcast", "rf/v1/rest/r1/other", "rf/v1/dev/d1/status", "rf/v1/rest/a/b/broadcast")
            .forEach { assertWithMessage(it).that(Topics.restaurantIdOfBroadcast(it)).isNull() }
        listOf("", "a/b", "a+b", "a#b").forEach { id ->
            assertWithMessage(id).that(runCatching { Topics.restaurantBroadcast(id) }.isFailure).isTrue()
        }
        // Широковещательный топик не путается с топиками устройства
        assertThat(Topics.parse("rf/v1/rest/r1/broadcast")).isNull()
    }

    @Test
    fun broadcastCommandBecomesDeviceRequest() {
        val device = requireNotNull(DeviceId.parse("d-01J9ZK2M4Q"))
        val broadcast = BroadcastCommandDto(
            groupId = "g-1", type = CommandTypes.SHOW_MESSAGE,
            params = buildJsonObject { put("text", "Проверка") }, expiresAt = 99, roles = listOf("kitchen"),
        )
        val request = broadcast.toRequest(device)
        assertThat(request.cmdId).isEqualTo("g-1:d-01J9ZK2M4Q")
        assertThat(request.groupId).isEqualTo("g-1")
        assertThat(request.type).isEqualTo(CommandTypes.SHOW_MESSAGE)
        assertThat(request.expiresAt).isEqualTo(99)
        assertThat(broadcast.appliesTo("kitchen")).isTrue()
        assertThat(broadcast.appliesTo("hall")).isFalse()
        assertThat(broadcast.copy(roles = emptyList()).appliesTo("hall")).isTrue()
        assertThat(GroupCommandIds.groupIdOf("g-1:d-01J9ZK2M4Q")).isEqualTo("g-1")
        assertThat(GroupCommandIds.groupIdOf("c-plain")).isNull()
        assertThat(GroupCommandIds.cmdId("g-2", device)).isEqualTo("g-2:d-01J9ZK2M4Q")
    }

    @Test
    fun unlockTaskIsDangerousCommandType() {
        assertThat(CommandTypes.UNLOCK_TASK).isEqualTo("unlock_task")
        assertThat(CommandTypes.ALL).contains(CommandTypes.UNLOCK_TASK)
        assertThat(CommandTypes.DANGEROUS).containsExactly("reboot", "install_update", "lock_task", "unlock_task")
    }

    // --- Слой профиля в JSON (реш. 618) ---

    @Test
    fun layerJsonKeepsExplicitNullsAsRemovals() {
        val json = buildJsonObject {
            put("watchedApps", JsonNull)
            putJsonObject("thresholds") {
                put("tempHighC", 50)
                put("fgAbsentMin", JsonNull)
            }
        }
        val layer = ShadowJson.layerFromJson(json)
        assertThat(layer.removed).containsExactly(listOf("watchedApps"), listOf("thresholds", "fgAbsentMin"))
        assertThat(layer.document["thresholds"])
            .isEqualTo(ShadowValue.Obj(mapOf("tempHighC" to ShadowValue.Num(50))))
        assertThat(ShadowJson.layerToJson(layer)).isEqualTo(json)
        assertThat(ShadowJson.layerFromJson(JsonObject(emptyMap()))).isEqualTo(ShadowLayer.EMPTY)
        // Объект только из удалений не оставляет пустого объекта в документе (иначе слой не равен самому себе после БД)
        val onlyRemoval = buildJsonObject { putJsonObject("thresholds") { put("fgAbsentMin", JsonNull) } }
        assertThat(ShadowJson.layerFromJson(onlyRemoval).document.isEmpty).isTrue()
        assertThat(ShadowJson.layerFromJson(ShadowJson.layerToJson(ShadowJson.layerFromJson(onlyRemoval))))
            .isEqualTo(ShadowJson.layerFromJson(onlyRemoval))
        val emptyObject = buildJsonObject { putJsonObject("thresholds") {} }
        assertThat(ShadowJson.layerFromJson(emptyObject).document.fields.keys).containsExactly("thresholds")
    }

    // --- Рабочие часы (реш. 620) ---

    @Test
    fun workHoursDtoMapsToSchedule() {
        val dto = WorkHoursDto(
            mapOf(
                "mon" to listOf(WorkIntervalDto("09:00", "18:00")),
                "fri" to listOf(WorkIntervalDto("22:00", "02:00")),
            ),
        )
        val schedule = dto.toSchedule()
        assertThat(schedule.validate()).isEmpty()
        assertThat(schedule.isOpen(WeekDay.SAT, 60)).isTrue()
        assertThat(WorkHoursDto.from(schedule)).isEqualTo(dto)
    }

    // --- REST: пути, коды, секреты ---

    @Test
    fun consolePathsOfDiploma() {
        assertThat(ConsolePaths.ME).isEqualTo("/api/v1/me")
        assertThat(ConsolePaths.CONFIRM_HEADER).isEqualTo("X-RF-Confirm")
        assertThat(ConsolePaths.restaurantCommands("r1")).isEqualTo("/api/v1/restaurants/r1/commands")
        assertThat(ConsolePaths.groupCommand("g1")).isEqualTo("/api/v1/group-commands/g1")
        assertThat(ConsolePaths.paramProfile(ProfileScopes.GLOBAL, null)).isEqualTo("/api/v1/param-profiles/global/-")
        assertThat(ConsolePaths.paramProfile(ProfileScopes.ROLE, "kitchen"))
            .isEqualTo("/api/v1/param-profiles/role/kitchen")
        assertThat(ConsolePaths.paramProfileApplied(ProfileScopes.RESTAURANT, "r1"))
            .isEqualTo("/api/v1/param-profiles/restaurant/r1/applied")
        assertThat(ConsolePaths.deviceDesiredResolved("d1")).isEqualTo("/api/v1/devices/d1/desired/resolved")
        assertThat(ConsolePaths.alertRule("a1")).isEqualTo("/api/v1/alert-rules/a1")
        assertThat(ConsolePaths.report("problem-devices")).isEqualTo("/api/v1/reports/problem-devices")
        assertThat(RestPaths.SELF_CERTIFICATE).isEqualTo("/api/v1/devices/self/certificate")
        val templates = listOf(
            "/api/v1/me", "/api/v1/audit", "/api/v1/restaurants/{id}/commands", "/api/v1/group-commands/{id}",
            "/api/v1/param-profiles", "/api/v1/param-profiles/{scope}/{ref}",
            "/api/v1/param-profiles/{scope}/{ref}/applied",
            "/api/v1/devices/{id}/desired/resolved", "/api/v1/alert-rules/specs", "/api/v1/alert-rules",
            "/api/v1/alert-rules/{id}", "/api/v1/availability", "/api/v1/reports/restaurants",
            "/api/v1/reports/problem-devices", "/api/v1/reports/backend",
        )
        assertThat(ConsolePaths.ALL).containsAtLeastElementsIn(templates)
        assertThat(ConsolePaths.ALL).containsNoDuplicates()
    }

    @Test
    fun rolesAndPermissionCodes() {
        assertThat(UserRoleCodes.ALL).containsExactly("admin", "support", "observer").inOrder()
        assertThat(PermissionCodes.ALL).containsNoDuplicates()
        assertThat(PermissionCodes.ALL).contains(PermissionCodes.COMMAND_SEND_DANGEROUS)
        PermissionCodes.ALL.forEach { assertWithMessage(it).that(it).matches("[a-z_]+\\.[a-z_]+") }
    }

    @Test
    fun restaurantCodeIsImmutable() {
        // реш. 620: `code` из PATCH убран; лишнее поле игнорируется (ignoreUnknownKeys)
        val dto = RfJson.decodeFromString(UpdateRestaurantRequestDto.serializer(), """{ "code": "X", "name": "N" }""")
        assertThat(dto.name).isEqualTo("N")
        val keys = (RfJson.encodeToJsonElement(UpdateRestaurantRequestDto.serializer(), dto) as JsonObject).keys
        assertThat(keys).doesNotContain("code")
    }

    @Test
    fun secretsAreHiddenInToString() {
        val confirmation = CommandConfirmationDto(confirmToken = "ct-424242", expiresAt = 1, summary = "reboot d1")
        assertThat(confirmation.toString()).doesNotContain("ct-424242")
        assertThat(confirmation.toString()).contains("reboot d1")

        val csr = "-----BEGIN CERTIFICATE REQUEST-----\nMIIB-secret\n-----END CERTIFICATE REQUEST-----"
        val provision = ProvisionRequestDto(
            code = "CODE-777777", deviceInfo = DeviceInfoDto("m", "g", "16", 36), agentVersion = "1", csr = csr,
        )
        assertThat(provision.toString()).doesNotContain("CODE-777777")
        assertThat(provision.toString()).doesNotContain("MIIB-secret")
        assertThat(provision.toString()).contains("csr=<pem>")
        assertThat(CertificateRenewRequestDto(csr).toString()).doesNotContain("MIIB-secret")

        val cert = CertificateDto(certificate = "-----BEGIN CERTIFICATE-----\nMIIC-long\n", notAfter = 5)
        assertThat(cert.toString()).doesNotContain("MIIC-long")
        assertThat(cert.toString()).contains("notAfter=5")
    }

    @Test
    fun provisionCsrIsOptional() {
        val plain = RfJson.decodeFromString(
            ProvisionRequestDto.serializer(),
            """{ "code": "C", "deviceInfo": { "model": "m", "manufacturer": "g", "osVersion": "16", "apiLevel": 36 },
               "agentVersion": "1" }""",
        )
        assertThat(plain.csr).isNull()
        val outcome: Outcome<ProvisioningQrPayload, String> = ProvisioningQr.parse("x")
        assertThat(outcome).isInstanceOf(Outcome.Failure::class.java)
        assertThat(JsonPrimitive("x").isString).isTrue()
    }
}
