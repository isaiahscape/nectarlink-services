// SPDX-License-Identifier: GPL-3.0-or-later
package app.nectarlink.services.wallpaper

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperReaderTest {
    @Test
    fun target_size_keeps_the_screens_shape_inside_the_box() {
        // 1080 x 2400 (9:20) is height-bound in 360 x 780.
        assertEquals(351 to 780, WallpaperReader.targetSize(1080, 2400, 360, 780))
        // The same phone held sideways gives the same portrait picture.
        assertEquals(351 to 780, WallpaperReader.targetSize(2400, 1080, 360, 780))
        // 1080 x 1920 (9:16) is width-bound.
        assertEquals(360 to 640, WallpaperReader.targetSize(1080, 1920, 360, 780))
        // No screen size: the whole box.
        assertEquals(360 to 780, WallpaperReader.targetSize(0, 0, 360, 780))
    }

    @Test
    fun crop_takes_the_middle_at_the_wanted_shape() {
        // A wide picture loses its sides.
        assertArrayEquals(intArrayOf(500, 0, 1500, 2000), WallpaperReader.cropRect(2000, 2000, 360, 720))
        // A tall picture loses its top and bottom.
        assertArrayEquals(intArrayOf(0, 1000, 1000, 3000), WallpaperReader.cropRect(1000, 4000, 360, 720))
        // Already the right shape: all of it.
        assertArrayEquals(intArrayOf(0, 0, 720, 1440), WallpaperReader.cropRect(720, 1440, 360, 720))
        assertArrayEquals(intArrayOf(0, 0, 0, 0), WallpaperReader.cropRect(0, 100, 360, 720))
    }

    @Test
    fun sample_size_never_drops_below_the_target() {
        assertEquals(1, WallpaperReader.sampleSize(360, 780, 360, 780))
        assertEquals(2, WallpaperReader.sampleSize(720, 1560, 360, 780))
        assertEquals(4, WallpaperReader.sampleSize(1440, 3120, 360, 780))
        // 1000 wide can't be halved twice and still cover 360.
        assertEquals(2, WallpaperReader.sampleSize(1000, 4000, 360, 780))
        assertEquals(1, WallpaperReader.sampleSize(0, 0, 360, 780))
    }

    @Test
    fun only_real_live_wallpapers_count_as_live() {
        assertFalse(WallpaperReader.isLiveService(null, null))
        assertFalse(WallpaperReader.isLiveService("", "Anything"))
        assertFalse(WallpaperReader.isLiveService("com.android.systemui", "com.android.systemui.wallpapers.ImageWallpaper"))
        assertFalse(
            WallpaperReader.isLiveService(
                "com.samsung.android.wallpaper.live",
                "com.samsung.android.wallpaper.live.LayeredWallpaperService",
            ),
        )
        assertTrue(WallpaperReader.isLiveService("com.example.live", "com.example.live.Service"))
    }
}
