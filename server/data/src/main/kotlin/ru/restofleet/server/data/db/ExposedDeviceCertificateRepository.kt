package ru.restofleet.server.data.db

import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import ru.restofleet.server.domain.provisioning.DeviceCertificate
import ru.restofleet.server.domain.provisioning.DeviceCertificateRepository
import ru.restofleet.shared.kernel.DeviceId

/** `device_certificates` (реш. 616): серийный номер и сроки, без PEM. */
internal class ExposedDeviceCertificateRepository : DeviceCertificateRepository {
    override suspend fun insert(certificate: DeviceCertificate) {
        DeviceCertificatesTable.insert {
            it[serial] = certificate.serial
            it[deviceId] = certificate.deviceId.value
            it[issuedAt] = certificate.issuedAt.toTimestamp()
            it[notAfter] = certificate.notAfter.toTimestamp()
            it[replacedAt] = certificate.replacedAt?.toTimestamp()
            it[revokedAt] = certificate.revokedAt?.toTimestamp()
        }
    }

    override suspend fun currentForUpdate(deviceId: DeviceId): DeviceCertificate? {
        // Блокировка строки устройства (RV-5): параллельные продления одного устройства идут по очереди
        DevicesTable.select(DevicesTable.id).where { DevicesTable.id eq deviceId.value }.forUpdate().toList()
        return current(deviceId)
    }

    override suspend fun current(deviceId: DeviceId): DeviceCertificate? = DeviceCertificatesTable.selectAll()
        .where { active(deviceId) }
        .orderBy(DeviceCertificatesTable.issuedAt to SortOrder.DESC)
        .limit(1)
        .singleOrNull()
        ?.let { row ->
            DeviceCertificate(
                serial = row[DeviceCertificatesTable.serial],
                deviceId = deviceId,
                issuedAt = row[DeviceCertificatesTable.issuedAt].toMillis(),
                notAfter = row[DeviceCertificatesTable.notAfter].toMillis(),
            )
        }

    override suspend fun replaceCurrent(deviceId: DeviceId, at: Long) {
        DeviceCertificatesTable.update({ active(deviceId) }) { it[replacedAt] = at.toTimestamp() }
    }

    override suspend fun revokeAll(deviceId: DeviceId, at: Long): Int = DeviceCertificatesTable.update({
        (DeviceCertificatesTable.deviceId eq deviceId.value) and DeviceCertificatesTable.revokedAt.isNull()
    }) { it[revokedAt] = at.toTimestamp() }

    private fun active(deviceId: DeviceId) = (DeviceCertificatesTable.deviceId eq deviceId.value) and
        DeviceCertificatesTable.replacedAt.isNull() and DeviceCertificatesTable.revokedAt.isNull()
}
