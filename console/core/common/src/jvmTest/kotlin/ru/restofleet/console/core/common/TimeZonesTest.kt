package ru.restofleet.console.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TimeZonesTest {
    @Test
    fun `catalog contains real zones and rejects the rest`() {
        assertThat(TimeZones.all()).containsAtLeast("Europe/Moscow", "Asia/Yekaterinburg", "UTC")
        assertThat(TimeZones.all()).isInOrder()
        assertThat(TimeZones.isKnown("Europe/Moscow")).isTrue()
        assertThat(TimeZones.isKnown("Mars/Olympus")).isFalse()
        assertThat(TimeZones.isKnown("")).isFalse()
    }

    @Test
    fun `local offset is within the real range of zones`() {
        val offset = TimeZones.offsetMinutes(1_796_468_400_000L)
        assertThat(offset).isAtLeast(-12 * 60)
        assertThat(offset).isAtMost(14 * 60)
    }
}
