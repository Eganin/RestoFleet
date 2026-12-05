package ru.restofleet.console.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import ru.restofleet.console.root.RootComponent
import ru.restofleet.console.root.RootContent
import java.io.File

private const val FRAME_NANOS = 16_000_000L
private const val FRAME_MILLIS = 16L
private const val SETTLE_FRAMES = 10
private const val SCALE = 2f

/**
 * Сцена вне экрана (реш. 422, 623): валидация без окна и без вывода на передний план. Кадры идут в реальном времени,
 * чтобы успели отработать запросы, анимации и `LaunchedEffect`.
 */
@OptIn(ExperimentalComposeUiApi::class)
class OffscreenScene(width: Int, height: Int, content: @androidx.compose.runtime.Composable () -> Unit) : AutoCloseable {
    private val scene = ImageComposeScene(
        width = (width * SCALE).toInt(),
        height = (height * SCALE).toInt(),
        density = Density(SCALE),
        content = content,
    )
    private var nanos = 0L

    /** Рисует кадры [millis] миллисекунд (реального времени): ответы сети успевают дойти до экрана. */
    fun settle(millis: Long) {
        val end = System.currentTimeMillis() + millis
        do {
            scene.render(nanos)
            nanos += FRAME_NANOS
            Thread.sleep(FRAME_MILLIS)
        } while (System.currentTimeMillis() < end)
    }

    /** Нажатие в точке (в dp окна). */
    fun click(xDp: Float, yDp: Float) {
        val position = Offset(xDp * SCALE, yDp * SCALE)
        scene.sendPointerEvent(PointerEventType.Move, position)
        scene.sendPointerEvent(PointerEventType.Press, position)
        scene.sendPointerEvent(PointerEventType.Release, position)
    }

    fun savePng(target: File) {
        val image = scene.render(nanos)
        val data = checkNotNull(image.encodeToData(EncodedImageFormat.PNG)) { "PNG encoding failed" }
        target.absoluteFile.parentFile?.mkdirs()
        target.writeBytes(data.bytes)
    }

    override fun close() = scene.close()
}

/** Рисует корень вне экрана и сохраняет PNG; несколько кадров подряд — чтобы успели отработать запуск и анимации. */
fun renderScreenshot(root: RootComponent, target: File, width: Int, height: Int, dark: Boolean = false) {
    OffscreenScene(width, height) { RootContent(root, dark = dark) }.use { scene ->
        repeat(SETTLE_FRAMES) { scene.settle(0) }
        scene.savePng(target)
    }
}
