package ru.restofleet.agent.data.credentials

import ru.restofleet.agent.domain.model.DeviceRole
import ru.restofleet.agent.domain.model.IssuedCertificate
import ru.restofleet.agent.domain.model.MtlsCredentials
import ru.restofleet.agent.domain.port.BrokerSettings
import ru.restofleet.shared.kernel.DeviceId
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

/**
 * Простой бинарный формат записи учётки (до шифрования): версия, host, port, deviceId, password; с версии 2 (КМ3) —
 * ещё роль и ресторан из провижининга (пустая строка — нет, реш. 210); с версии 3 (П, V-5) — код и название
 * ресторана; с версии 4 (Д, ДМ11) — адрес API и mTLS (листенер, PEM-цепочка, срок, слот ключа).
 * Запись версии 1 (агент MVP, `DEV_CONFIG`) читается без роли, версии 2 — без кода и названия.
 * Неизвестная роль — `null`, учётка остаётся. Без JSON-библиотеки и без зависимостей от protocol; любой сбой
 * разбора — `null` («запись повреждена»).
 */
internal object CredentialCodec {
    private const val V1 = 1
    private const val V2 = 2
    private const val V3 = 3
    private const val VERSION = 4
    private const val MAX_PEM_BYTES = 64 * 1024
    private val PORTS = 1..65_535

    fun encode(s: BrokerSettings): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use {
            it.writeByte(VERSION)
            it.writeUTF(s.host)
            it.writeInt(s.port)
            it.writeUTF(s.deviceId.value)
            it.writeUTF(s.password)
            it.writeUTF(s.role?.code.orEmpty())
            it.writeUTF(s.restaurantId.orEmpty())
            it.writeUTF(s.restaurantCode.orEmpty())
            it.writeUTF(s.restaurantName.orEmpty())
            it.writeUTF(s.apiBaseUrl.orEmpty())
            writeMtls(it, s.mtls)
        }
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): BrokerSettings? =
        try {
            DataInputStream(ByteArrayInputStream(bytes)).use { read(it) }
        } catch (_: IOException) {
            null
        }

    private fun read(input: DataInputStream): BrokerSettings? {
        val version = input.readUnsignedByte()
        if (version !in V1..VERSION) return null
        val host = input.readUTF()
        val port = input.readInt()
        val deviceId = DeviceId.parse(input.readUTF())
        val password = input.readUTF()
        val role = if (version >= V2) input.readUTF() else ""
        val restaurantId = if (version >= V2) input.readUTF() else ""
        val restaurantCode = if (version >= V3) input.readUTF() else ""
        val restaurantName = if (version >= V3) input.readUTF() else ""
        val apiBaseUrl = if (version >= VERSION) input.readUTF() else ""
        val mtls = if (version >= VERSION) readMtls(input) else null
        val valid = input.available() == 0 && port in PORTS && deviceId != null
        return if (valid) {
            BrokerSettings(
                host = host,
                port = port,
                deviceId = deviceId,
                password = password,
                role = DeviceRole.fromCode(role),
                restaurantId = restaurantId.ifEmpty { null },
                restaurantCode = restaurantCode.ifEmpty { null },
                restaurantName = restaurantName.ifEmpty { null },
                apiBaseUrl = apiBaseUrl.ifEmpty { null },
                mtls = mtls,
            )
        } else {
            null
        }
    }

    private fun writeMtls(out: DataOutputStream, mtls: MtlsCredentials?) {
        out.writeBoolean(mtls != null)
        if (mtls == null) return
        out.writeUTF(mtls.host)
        out.writeInt(mtls.port)
        val pem = mtls.certificate.chainPem.encodeToByteArray()
        out.writeInt(pem.size)
        out.write(pem)
        out.writeLong(mtls.certificate.notBefore)
        out.writeLong(mtls.certificate.notAfter)
        out.writeUTF(mtls.keyAlias)
    }

    private fun readMtls(input: DataInputStream): MtlsCredentials? {
        if (!input.readBoolean()) return null
        val host = input.readUTF()
        val port = input.readInt()
        val size = input.readInt()
        if (size !in 0..MAX_PEM_BYTES || port !in PORTS) throw IOException("malformed mtls")
        val pem = ByteArray(size).also { input.readFully(it) }.decodeToString()
        val certificate = IssuedCertificate(pem, input.readLong(), input.readLong())
        return MtlsCredentials(host, port, certificate, input.readUTF())
    }
}
