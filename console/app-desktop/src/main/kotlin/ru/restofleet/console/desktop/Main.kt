package ru.restofleet.console.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import com.arkivanov.decompose.DecomposeSettings
import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.decompose.extensions.compose.lifecycle.LifecycleController
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.resume
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.Dispatchers
import org.koin.dsl.koinApplication
import ru.restofleet.console.core.common.AppDispatchers
import ru.restofleet.console.core.storage.InMemoryTokenStore
import ru.restofleet.console.root.RootContent
import ru.restofleet.console.root.di.PlatformDependencies
import ru.restofleet.console.root.di.consoleModules
import ru.restofleet.console.root.di.createRootComponent
import java.awt.Dimension
import java.io.File
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

private const val WINDOW_WIDTH = 1440
private const val WINDOW_HEIGHT = 900
private const val MIN_WIDTH = 1100
private const val MIN_HEIGHT = 700
private const val SHOT_WIDTH = 420
private const val SHOT_HEIGHT = 860
private const val STAND_CA_PROPERTY = "rf.standCa"
private const val SERVER_PROPERTY = "rf.server"
private const val DEV_TOOLS_PROPERTY = "rf.devTools"
private const val SCREENSHOT_FLAG = "--screenshot"

/**
 * Desktop-консоль (реш. 623): окно 1440×900 (не меньше 1100×700), боковая навигация и «список + карточка».
 * Токены только в памяти. `-Drf.standCa=<pem>` — CA стенда, `-Drf.server=<https://…>` — адрес на экране входа.
 * Режимы без окна: `--screenshot <png>` (экран входа 420×860) и `--snapshot-tour <dir>` (обход секций, только при
 * `-Drf.devTools=true`; логин — `RF_CONSOLE_LOGIN`, пароль — из файла `RF_CONSOLE_PASSWORD_FILE`).
 */
fun main(args: Array<String>) {
    val screenshot = args.indexOf(SCREENSHOT_FLAG).takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
    val server = System.getProperty(SERVER_PROPERTY).orEmpty()
    val tour = TourArgs.parse(args, System.getProperty(DEV_TOOLS_PROPERTY) == "true", System.getenv())
    val platform = desktopPlatform(System.getProperty(STAND_CA_PROPERTY)?.let(::File), server)
    val koin = koinApplication { modules(consoleModules(platform)) }.koin
    val lifecycle = LifecycleRegistry()
    when {
        tour is TourParse.Rejected -> {
            System.err.println("snapshot-tour: ${tour.reason}")
            exitProcess(1)
        }
        tour is TourParse.Ready -> {
            System.setProperty("java.awt.headless", "true")
            exitProcess(runSnapshotTour(koin, tour.config, server, WINDOW_WIDTH, WINDOW_HEIGHT))
        }
        screenshot != null -> {
            DecomposeSettings.update { it.copy(mainThreadCheckEnabled = false) }
            val root = koin.createRootComponent(DefaultComponentContext(lifecycle), Dispatchers.Unconfined)
            lifecycle.resume()
            renderScreenshot(root, File(screenshot), SHOT_WIDTH, SHOT_HEIGHT)
        }
        else -> {
            val root = onUiThread {
                koin.createRootComponent(DefaultComponentContext(lifecycle), Dispatchers.Main, desktop = true)
            }
            application {
                val state = WindowState(size = DpSize(WINDOW_WIDTH.dp, WINDOW_HEIGHT.dp))
                LifecycleController(lifecycle, state)
                Window(onCloseRequest = ::exitApplication, state = state, title = "RestoFleet — консоль") {
                    window.minimumSize = Dimension(MIN_WIDTH, MIN_HEIGHT)
                    RootContent(root)
                }
            }
        }
    }
}

internal fun desktopPlatform(standCa: File?, defaultServer: String = ""): PlatformDependencies {
    val trust = StandTrust.trustManager(standCa)
    return PlatformDependencies(
        engineFactory = {
            OkHttp.create {
                config { sslSocketFactory(StandTrust.sslContext(trust).socketFactory, trust) }
            }
        },
        tokenStore = InMemoryTokenStore(),
        dispatchers = AppDispatchers(Dispatchers.Main, Dispatchers.IO, Dispatchers.Default),
        defaultServer = defaultServer,
    )
}

private fun <T> onUiThread(block: () -> T): T {
    var result: Result<T>? = null
    SwingUtilities.invokeAndWait { result = runCatching(block) }
    return checkNotNull(result).getOrThrow()
}
