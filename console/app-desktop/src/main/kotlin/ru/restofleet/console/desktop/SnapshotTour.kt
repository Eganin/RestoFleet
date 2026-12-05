package ru.restofleet.console.desktop

import com.arkivanov.decompose.DecomposeSettings
import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.destroy
import com.arkivanov.essenty.lifecycle.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.koin.core.Koin
import ru.restofleet.console.feature.auth.domain.Login
import ru.restofleet.console.root.DesktopMainComponent
import ru.restofleet.console.root.RootComponent
import ru.restofleet.console.root.RootContent
import ru.restofleet.console.root.Section
import ru.restofleet.console.root.di.createRootComponent
import ru.restofleet.shared.kernel.Outcome
import java.io.File

internal const val TOUR_FLAG = "--snapshot-tour"
internal const val ENV_LOGIN = "RF_CONSOLE_LOGIN"
internal const val ENV_PASSWORD_FILE = "RF_CONSOLE_PASSWORD_FILE"
internal const val ENV_SETTLE_MS = "RF_TOUR_SETTLE_MS"

private const val DEFAULT_SETTLE_MS = 2500L
private const val CLICK_SETTLE_MS = 400L
private const val MAIN_WAIT_MS = 30_000L
private const val POLL_MS = 100L
private const val RAIL_DP = 96f
private const val MAIN_SHARE = 0.42f
private val ROW_CANDIDATES_DP = listOf(150f, 200f, 250f, 300f)

/** Параметры обхода. Пароль в `toString` и в сообщения не попадает (реш. 623). */
class TourConfig(val dir: File, val login: String, private val password: String, val settleMs: Long) {
    fun password(): String = password

    override fun toString(): String = "TourConfig(dir=$dir, login=$login, password=***)"
}

sealed interface TourParse {
    data class Ready(val config: TourConfig) : TourParse

    /** Не обход (флага нет). */
    data object NotRequested : TourParse

    data class Rejected(val reason: String) : TourParse
}

object TourArgs {
    /**
     * `--snapshot-tour <dir>` работает только при `-Drf.devTools=true`; логин — `RF_CONSOLE_LOGIN`, пароль читается
     * из файла `RF_CONSOLE_PASSWORD_FILE` (не из аргументов и не из окружения).
     */
    @Suppress("ReturnCount") // последовательные проверки «отказ с причиной» читаются лучше вложенных условий
    fun parse(args: Array<String>, devTools: Boolean, env: Map<String, String>): TourParse {
        val index = args.indexOf(TOUR_FLAG)
        if (index < 0) return TourParse.NotRequested
        val dir = args.getOrNull(index + 1)?.takeIf { !it.startsWith("--") }
            ?: return TourParse.Rejected("snapshot-tour needs an output directory")
        if (!devTools) return TourParse.Rejected("snapshot-tour requires -Drf.devTools=true")
        val login = env[ENV_LOGIN]?.takeIf { it.isNotBlank() } ?: return TourParse.Rejected("$ENV_LOGIN is not set")
        val file = env[ENV_PASSWORD_FILE]?.takeIf { it.isNotBlank() }?.let(::File)
            ?: return TourParse.Rejected("$ENV_PASSWORD_FILE is not set")
        if (!file.isFile) return TourParse.Rejected("password file not found")
        val password = file.readText().trimEnd('\n', '\r')
        if (password.isEmpty()) return TourParse.Rejected("password file is empty")
        val settle = env[ENV_SETTLE_MS]?.toLongOrNull() ?: DEFAULT_SETTLE_MS
        return TourParse.Ready(TourConfig(File(dir), login, password, settle))
    }

    /** Имя PNG: `01-overview.png`, карточка — `01-overview-card.png`. */
    fun fileName(index: Int, section: Section, card: Boolean): String =
        "%02d-%s%s.png".format(index + 1, section.name.lowercase(), if (card) "-card" else "")
}

/**
 * Обход секций без окна (реш. 623): вход, по PNG на секцию и на карточку первого элемента. Карточка открывается
 * нажатием в нескольких типичных местах первой строки списка — на экране, где списка нет, её просто не будет.
 * Возвращает код выхода: 0 — обход выполнен, 2 — вход не удался, 3 — главный экран не появился.
 */
@Suppress("ReturnCount") // код выхода — результат каждого этапа обхода
fun runSnapshotTour(koin: Koin, config: TourConfig, server: String, width: Int, height: Int): Int {
    DecomposeSettings.update { it.copy(mainThreadCheckEnabled = false) }
    val lifecycle = LifecycleRegistry()
    val root = koin.createRootComponent(DefaultComponentContext(lifecycle), Dispatchers.Unconfined, desktop = true)
    lifecycle.resume()
    try {
        val result = runBlocking { koin.get<Login>()(server, config.login, config.password()) }
        if (result is Outcome.Failure) {
            println("tour: login failed (${result.error.code})")
            return EXIT_LOGIN
        }
        val desktop = awaitDesktop(root) ?: return EXIT_NO_MAIN.also { println("tour: main screen did not appear") }
        OffscreenScene(width, height) { RootContent(root, dark = false) }.use { scene ->
            scene.settle(config.settleMs)
            desktop.sections.value.forEachIndexed { index, section -> shoot(desktop, scene, config, index, section, width) }
        }
        return 0
    } finally {
        lifecycle.destroy()
    }
}

private fun shoot(desktop: DesktopMainComponent, scene: OffscreenScene, config: TourConfig, index: Int, section: Section, width: Int) {
    desktop.select(section)
    scene.settle(config.settleMs)
    scene.savePng(File(config.dir, TourArgs.fileName(index, section, card = false)))
    val x = RAIL_DP + (width - RAIL_DP) * MAIN_SHARE / 2
    for (y in ROW_CANDIDATES_DP) {
        scene.click(x, y)
        scene.settle(CLICK_SETTLE_MS)
        if (desktop.hasDetails) break
    }
    if (desktop.hasDetails) {
        scene.settle(config.settleMs)
        scene.savePng(File(config.dir, TourArgs.fileName(index, section, card = true)))
        desktop.closeDetails()
    }
}

private fun awaitDesktop(root: RootComponent): DesktopMainComponent? {
    val end = System.currentTimeMillis() + MAIN_WAIT_MS
    while (System.currentTimeMillis() < end) {
        val child = root.stack.value.active.instance
        if (child is RootComponent.Child.Main) return child.component as? DesktopMainComponent
        Thread.sleep(POLL_MS)
    }
    return null
}

private const val EXIT_LOGIN = 2
private const val EXIT_NO_MAIN = 3
