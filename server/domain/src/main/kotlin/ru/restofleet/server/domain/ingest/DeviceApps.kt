package ru.restofleet.server.domain.ingest

import ru.restofleet.shared.kernel.DeviceId

/** Версия приложения устройства (`device_apps`). */
data class DeviceApp(val deviceId: DeviceId, val pkg: String, val versionCode: Long, val updatedAt: Long)

/** Порт `device_apps` (R-11, FR-CN-04). Только в транзакции. */
interface DeviceAppRepository {
    suspend fun upsert(deviceId: DeviceId, apps: List<InstalledApp>, at: Long)

    suspend fun remove(deviceId: DeviceId, pkg: String)

    suspend fun all(): List<DeviceApp>
}
