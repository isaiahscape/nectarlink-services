// SPDX-License-Identifier: GPL-3.0-or-later
package app.nectarlink.services.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubmixCaptureTest {
    @Test
    fun the_fixed_volume_way_is_tried_first_and_is_the_only_one_not_held() {
        assertEquals(SubmixWay.ATTRS_FIXED_VOLUME, SubmixWay.entries.first())
        assertEquals(
            listOf(SubmixWay.ATTRS_PLAIN, SubmixWay.LEGACY_SOURCE),
            SubmixWay.entries.filter { !it.fixedVolume },
        )
    }

    @Test
    fun a_failed_start_is_released_and_the_next_way_tried() {
        val released = mutableListOf<SubmixWay>()
        var allFailed = false
        var reported: SubmixWay? = null
        val started = startSubmixRecorder(
            ways = SubmixWay.entries,
            open = { way -> way.takeIf { it != SubmixWay.ATTRS_FIXED_VOLUME } },
            start = { if (it == SubmixWay.ATTRS_PLAIN) throw IllegalStateException("startRecording denied") },
            release = { released += it },
            onAllFailed = { allFailed = true },
            onStarted = { reported = it },
        )
        assertEquals(SubmixWay.LEGACY_SOURCE, started)
        assertEquals(SubmixWay.LEGACY_SOURCE, reported)
        assertEquals(listOf(SubmixWay.ATTRS_PLAIN), released)
        assertFalse(allFailed)
    }

    @Test
    fun the_last_failure_is_reported_when_no_way_records() {
        val released = mutableListOf<SubmixWay>()
        var reported: RuntimeException? = null
        val started = startSubmixRecorder(
            ways = SubmixWay.entries,
            open = { it },
            start = { throw IllegalStateException(it.name) },
            release = { released += it },
            onAllFailed = { reported = it },
        )
        assertNull(started)
        assertEquals(SubmixWay.entries.toList(), released)
        assertTrue(reported?.message == SubmixWay.LEGACY_SOURCE.name)
    }
}
