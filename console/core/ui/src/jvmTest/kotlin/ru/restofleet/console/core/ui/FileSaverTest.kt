package ru.restofleet.console.core.ui

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** RV-12 (ДМ18, реш. 780): запись выгрузки не бросает — сбой диска и прав становится результатом, а не падением. */
class FileSaverTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `written file is saved`() {
        val file = File(tmp.root, "report.csv")

        assertThat(FileSaver.write(file, byteArrayOf(1, 2, 3))).isEqualTo(SaveResult.SAVED)
        assertThat(file.readBytes()).isEqualTo(byteArrayOf(1, 2, 3))
    }

    @Test
    fun `io failure becomes FAILED instead of an exception`() {
        val directory = tmp.newFolder("taken")

        assertThat(FileSaver.write(directory, byteArrayOf(1))).isEqualTo(SaveResult.FAILED)
        assertThat(FileSaver.write(File(tmp.root, "missing/dir/report.csv"), byteArrayOf(1))).isEqualTo(SaveResult.FAILED)
    }
}
