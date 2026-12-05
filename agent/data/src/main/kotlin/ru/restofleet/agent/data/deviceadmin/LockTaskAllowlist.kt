package ru.restofleet.agent.data.deviceadmin

import android.app.admin.DevicePolicyManager
import android.content.ComponentName

/**
 * Allowlist lock task Device Owner (D4, AG-52). Своё приложение всегда первым, без повторов. Методы возвращают `null`
 * при успехе, иначе причину; `SecurityException` значит потерю роли. Роль проверяет вызывающий ([DpmDeviceAdmin]).
 */
internal class LockTaskAllowlist(
    private val dpm: DevicePolicyManager,
    private val admin: ComponentName,
    private val self: String,
) {
    /** Текущий список (`desired.allowedApps`) плюс [pkg] — для входа в киоск с [pkg]. */
    fun add(pkg: String): DeviceAdminError? = guarded { write(listOf(self) + dpm.getLockTaskPackages(admin) + pkg) }

    /** Текущий список (RV-10); `SecurityException` (роль потеряна) — пусто. */
    @Suppress("SwallowedException") // потеря роли — пустой список, как у не-DO
    fun current(): List<String> = try {
        dpm.getLockTaskPackages(admin).toList()
    } catch (e: SecurityException) {
        emptyList()
    }

    /** Allowlist `desired.allowedApps`. */
    fun set(allowed: List<String>): DeviceAdminError? = guarded { write(listOf(self) + allowed) }

    /**
     * Выход из киоска (`unlock_task`, реш. 702): список очищается — система сразу снимает lock task с задач, пакетов
     * которых в списке больше нет (Android 6+), — и тут же восстанавливается: без явного запуска задача в lock task
     * не вернётся. Не в киоске — то же без видимого эффекта.
     */
    fun leaveLockTask(): DeviceAdminError? = guarded {
        val previous = dpm.getLockTaskPackages(admin).toList()
        write(emptyList())
        write(previous)
    }

    private fun write(packages: List<String>) {
        dpm.setLockTaskPackages(admin, packages.distinct().toTypedArray())
    }

    @Suppress("SwallowedException") // SecurityException означает потерю роли
    private inline fun guarded(block: () -> Unit): DeviceAdminError? = try {
        block()
        null
    } catch (e: SecurityException) {
        DeviceAdminError.NotDeviceOwner
    }
}
