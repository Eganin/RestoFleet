package ru.restofleet.agent.presentation.setup.scan

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import ru.restofleet.agent.domain.model.LumaFrame
import ru.restofleet.agent.domain.port.QrCodeReader
import java.nio.ByteBuffer

/**
 * Анализатор кадров CameraX (FR-AG-11): плоскость Y кадра → [reader]; найденный текст — в [onResult] (поток
 * анализатора). Кадр закрывается всегда, иначе CameraX перестанет присылать новые. Текст QR не логируется.
 */
class QrAnalyzer(
    private val reader: QrCodeReader,
    private val onResult: (String) -> Unit,
) : ImageAnalysis.Analyzer {
    override fun analyze(image: ImageProxy) {
        image.use {
            val luma = it.planes.firstOrNull() ?: return
            reader.decode(LumaFrames.of(luma.buffer, it.width, it.height, luma.rowStride))?.let(onResult)
        }
    }
}

/** Копия плоскости яркости: буфер CameraX живёт только до `close()` кадра. */
object LumaFrames {
    fun of(buffer: ByteBuffer, width: Int, height: Int, rowStride: Int): LumaFrame {
        val copy = buffer.duplicate().apply { rewind() }
        return LumaFrame(ByteArray(copy.remaining()).also(copy::get), width, height, rowStride)
    }
}
