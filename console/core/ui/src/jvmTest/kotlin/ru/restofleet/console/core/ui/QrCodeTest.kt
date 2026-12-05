package ru.restofleet.console.core.ui

import com.google.common.truth.Truth.assertThat
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import org.junit.Test
import ru.restofleet.shared.protocol.rest.ProvisioningQr
import ru.restofleet.shared.protocol.rest.ProvisioningQrPayload
import ru.restofleet.shared.kernel.Outcome

class QrCodeTest {
    private companion object {
        const val BLACK = 0xFF000000.toInt()
        const val WHITE = 0xFFFFFFFF.toInt()
    }

    private fun decode(matrix: QrMatrix): String {
        val scale = 6
        val quiet = 4
        val side = (matrix.size + 2 * quiet) * scale
        val pixels = IntArray(side * side) { i ->
            val mx = (i % side) / scale - quiet
            val my = (i / side) / scale - quiet
            val dark = mx in 0 until matrix.size && my in 0 until matrix.size && matrix[mx, my]
            if (dark) BLACK else WHITE
        }
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(side, side, pixels)))
        return MultiFormatReader().decode(bitmap).text
    }

    @Test
    fun `provisioning payload survives encode and decode`() {
        val payload = ProvisioningQrPayload("https://rf.stand.local:8443", "ABCD-EF12-3456")
        val text = ProvisioningQr.encode(payload)

        val decoded = decode(QrEncoder.encode(text))

        assertThat(decoded).isEqualTo(text)
        assertThat(ProvisioningQr.parse(decoded)).isEqualTo(Outcome.Success(payload))
    }

    @Test
    fun `plain and cyrillic strings round trip too`() {
        listOf("x", "restofleet://provision?v=1", "Сокол · MSK-01").forEach {
            assertThat(decode(QrEncoder.encode(it))).isEqualTo(it)
        }
    }

    @Test
    fun `matrix is square and indexed row by column`() {
        val m = QrMatrix(2, booleanArrayOf(true, false, false, true))
        assertThat(m[0, 0]).isTrue()
        assertThat(m[1, 0]).isFalse()
        assertThat(m[0, 1]).isFalse()
        assertThat(m[1, 1]).isTrue()
        val broken = runCatching { QrMatrix(3, BooleanArray(4)) }
        assertThat(broken.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)
    }
}
