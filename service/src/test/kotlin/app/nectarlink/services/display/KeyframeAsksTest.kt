// SPDX-License-Identifier: GPL-3.0-or-later
package app.nectarlink.services.display

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyframeAsksTest {
    @Test
    fun the_first_ask_goes_through_whatever_the_clock_says() {
        assertTrue(KeyframeAsks().take(0L))
        assertTrue(KeyframeAsks().take(123L))
    }

    @Test
    fun a_burst_reaches_the_encoder_twice_a_second_at_most() {
        val asks = KeyframeAsks()
        // An ask every 10 ms for a second.
        assertEquals(listOf(0L, 500L, 1000L), (0L..1000L step 10).filter(asks::take))
    }

    @Test
    fun a_refused_ask_does_not_push_the_next_one_back() {
        val asks = KeyframeAsks()
        assertTrue(asks.take(1000L))
        assertFalse(asks.take(1499L))
        assertTrue(asks.take(1500L))
    }
}
