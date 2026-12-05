package ru.restofleet.server.domain.common

/**
 * Порт фоновой работы, не привязанной к HTTP-запросу (RV-16, реш. 772): пересчёт `desired` области профиля пачками и
 * публикация retained. Реализация сервера запускает [block] в своей области корутин и сразу возвращается (обрыв
 * запроса клиентом работу не отменяет, ошибка — в лог); тестовая выполняет [block] сразу.
 */
interface BackgroundJobs {
    suspend fun launch(name: String, block: suspend () -> Unit)
}
