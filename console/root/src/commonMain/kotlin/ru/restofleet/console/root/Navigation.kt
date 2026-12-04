package ru.restofleet.console.root

import com.arkivanov.decompose.ComponentContext
import ru.restofleet.console.core.decompose.ContentComponent

/** Вкладки нижней панели. */
enum class Tab(val title: String, val glyph: String) {
    Overview("Обзор", "◉"),
    Devices("Устройства", "▤"),
    Alerts("Тревоги", "▲"),
    Restaurants("Рестораны", "⌂"),
}

/** Экраны внутри стеков вкладок. Конфигурации — только данные: ни фич, ни компонентов. */
sealed interface Screen {
    data object Dashboard : Screen

    /** Список устройств; [restaurantId] — из списка ресторанов, [problemsOnly] — стартовое значение фильтра. */
    data class Devices(
        val restaurantId: String? = null,
        val restaurantName: String? = null,
        val problemsOnly: Boolean = true,
    ) : Screen

    data class DeviceDetails(val deviceId: String) : Screen

    /** Тревоги и инциденты под одним переключателем. */
    data object Alerts : Screen

    data class IncidentDetails(val incidentId: String) : Screen

    data object Restaurants : Screen

    data object Provisioning : Screen

    /** Карточка ресторана (Desktop): [restaurantId] `null` — создание. */
    data class RestaurantCard(val restaurantId: String?, val restaurantName: String? = null) : Screen

    // Desktop (реш. 623): корневые экраны секций и новые разделы Д
    /** Список инцидентов без переключателя (на Desktop у него своя секция). */
    data object IncidentList : Screen

    /** Список тревог без переключателя. */
    data object AlertList : Screen

    data object Availability : Screen

    data object Profiles : Screen

    /** Редактор слоя профиля: [scope] — `global`, `restaurant`, `role`; [ref] — id ресторана или роль. */
    data class ProfileEditor(val scope: String, val ref: String?, val title: String) : Screen

    data object Rules : Screen

    /** Правило R-xx: переопределения и редактор. */
    data class RuleDetails(val ruleId: String) : Screen

    /** Отчёты (вкладки «Доступность ресторанов · Проблемные устройства · Бэкенд»). */
    data object Reports : Screen

    /** Аудит: вкладка отчётов, открытая сразу. */
    data object Audit : Screen
}

/** Корневой экран вкладки. */
fun Tab.rootScreen(): Screen = when (this) {
    Tab.Overview -> Screen.Dashboard
    Tab.Devices -> Screen.Devices(problemsOnly = true)
    Tab.Alerts -> Screen.Alerts
    Tab.Restaurants -> Screen.Restaurants
}

/** Навигация, доступная экранам через их `Output`: фичи друг о друге не знают, связывает родитель. */
interface MainNavigator {
    /** Открывает экран поверх стека активной вкладки. */
    fun open(screen: Screen)

    fun switchTab(tab: Tab)

    /** Закрывает верхний экран стека активной вкладки. */
    fun back()

    fun logout()

    /** Открыть ресторан из списка: Android — его устройства, Desktop — карточка рядом со списком. */
    fun openRestaurant(restaurantId: String, name: String)

    /** Экран умеет создавать и править рестораны (Desktop, FR-CN-15). */
    val restaurantEditing: Boolean
}

/** Создаёт компонент экрана. Реализация (composition root) знает фабрики фич и `Output`-ы. */
fun interface ScreenFactory {
    fun create(context: ComponentContext, screen: Screen, navigator: MainNavigator): ContentComponent
}
