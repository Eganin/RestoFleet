package ru.restofleet.agent

import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat

/**
 * Смена владельца устройства (`ACTION_DEVICE_OWNER_CHANGED`, API 26+): агент пересчитывает режим Device Owner без
 * перезапуска (ДМ10.2). Регистрируется на время жизни сервиса. Экспортирован: действие — защищённая системная рассылка
 * (другое приложение её не отправит), а вызов лишь пересчитывает режим (идемпотентно); `RECEIVER_NOT_EXPORTED` на
 * API < 33 требует подписного разрешения `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`. Логики нет — только [onChange].
 */
class DeviceOwnerChangeReceiver(private val onChange: () -> Unit) : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == DevicePolicyManager.ACTION_DEVICE_OWNER_CHANGED) onChange()
    }

    fun register(context: Context) {
        ContextCompat.registerReceiver(
            context,
            this,
            IntentFilter(DevicePolicyManager.ACTION_DEVICE_OWNER_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,
        )
    }
}
