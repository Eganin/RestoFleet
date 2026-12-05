package ru.restofleet.agent.domain.usecase

import ru.restofleet.agent.domain.port.ShadowStore

/**
 * Политики устройства по сохранённой тени без `reported` (старт агента, обнаружение Device Owner, ДМ10.2–10.3): киоск
 * восстанавливается и без связи. Нет тени — пусто; возвращает коды ошибок политик.
 */
class ReapplyDevicePolicy(
    private val store: ShadowStore,
    private val devicePolicy: ApplyDevicePolicy,
) {
    suspend operator fun invoke(): List<String> = store.load()?.let { devicePolicy(it) }.orEmpty()
}
