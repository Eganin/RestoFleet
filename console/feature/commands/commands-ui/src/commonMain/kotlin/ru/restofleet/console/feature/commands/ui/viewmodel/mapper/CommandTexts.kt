package ru.restofleet.console.feature.commands.ui.viewmodel.mapper

import ru.restofleet.console.feature.commands.domain.CommandType
import ru.restofleet.console.feature.commands.domain.Disabled

/** Тексты команд для одиночной и групповой отправки. */
internal object CommandTexts {
    fun title(t: CommandType): String = when (t) {
        CommandType.Ping -> "Ping"
        CommandType.ShowMessage -> "Показать сообщение"
        CommandType.CollectDiagnostics -> "Собрать диагностику"
        CommandType.LaunchApp -> "Открыть приложение"
        CommandType.Reboot -> "Перезагрузить"
        CommandType.LockTask -> "Киоск"
        CommandType.UnlockTask -> "Выйти из киоска"
        CommandType.InstallUpdate -> "Установить обновление"
    }

    fun subtitle(t: CommandType): String = when (t) {
        CommandType.Ping -> "ответ со временем устройства"
        CommandType.ShowMessage -> "текст персоналу на экране"
        CommandType.CollectDiagnostics -> "снимок + прогон всех проверок"
        CommandType.LaunchApp -> "открыть приложение по имени пакета"
        CommandType.Reboot -> "устройство перезагрузится через 3 с"
        CommandType.LockTask -> "закрепить приложение на экране"
        CommandType.UnlockTask -> "снять закрепление приложения"
        CommandType.InstallUpdate -> "тихая установка APK"
    }

    fun reason(d: Disabled?): String? = when (d) {
        null -> null
        Disabled.NeedsDeviceOwner -> "Нужен режим Device Owner"
        Disabled.NotInThisStage -> "Параметры команды недоступны в консоли (диплом)"
        Disabled.NoRights -> "Нет права отправлять команды"
        Disabled.AdminOnly -> "Опасная команда: только администратор"
    }

    fun label(key: String): String = when (key) {
        "text" -> "Текст сообщения"
        "pkg" -> "Пакет приложения"
        "package" -> "Пакет"
        "url" -> "Адрес APK"
        "sha256" -> "SHA-256"
        else -> key
    }
}
