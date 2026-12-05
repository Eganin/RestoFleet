package ru.restofleet.agent.presentation.setup.scan

import androidx.camera.core.ImageProxy
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test
import ru.restofleet.agent.domain.model.LumaFrame
import ru.restofleet.agent.domain.port.QrCodeReader
import java.nio.ByteBuffer

class QrAnalyzerTest {
    private val frames = mutableListOf<LumaFrame>()
    private var answer: String? = null
    private val reader = QrCodeReader { frames += it; answer }

    private fun image(bytes: ByteArray = byteArrayOf(1, 2, 3, 4, 5, 6)): ImageProxy {
        val plane = mockk<ImageProxy.PlaneProxy> {
            every { buffer } returns ByteBuffer.wrap(bytes)
            every { rowStride } returns 3
        }
        return mockk(relaxed = true) {
            every { planes } returns arrayOf(plane)
            every { width } returns 3
            every { height } returns 2
        }
    }

    @Test
    fun foundQrIsReportedAndTheFrameIsClosed() {
        answer = "restofleet://provision?v=1"
        val results = mutableListOf<String>()
        val image = image()

        QrAnalyzer(reader) { results += it }.analyze(image)

        assertThat(results).containsExactly("restofleet://provision?v=1")
        assertThat(frames.single().data).isEqualTo(byteArrayOf(1, 2, 3, 4, 5, 6))
        assertThat(listOf(frames.single().width, frames.single().height, frames.single().rowStride))
            .containsExactly(3, 2, 3).inOrder()
        verify { image.close() }
    }

    @Test
    fun frameWithoutQrReportsNothingButIsClosed() {
        val results = mutableListOf<String>()
        val image = image()

        QrAnalyzer(reader) { results += it }.analyze(image)

        assertThat(results).isEmpty()
        verify { image.close() }
    }

    @Test
    fun frameWithoutPlanesIsSkipped() {
        val image = mockk<ImageProxy>(relaxed = true) { every { planes } returns emptyArray() }

        QrAnalyzer(reader) { error("no result expected") }.analyze(image)

        assertThat(frames).isEmpty()
        verify { image.close() }
    }

    @Test
    fun lumaCopyDoesNotDependOnTheBufferPosition() {
        val buffer = ByteBuffer.wrap(byteArrayOf(9, 8, 7)).apply { position(2) }

        val frame = LumaFrames.of(buffer, 3, 1, 3)

        assertThat(frame.data).isEqualTo(byteArrayOf(9, 8, 7))
        assertThat(buffer.position()).isEqualTo(2)
    }
}
