// SPDX-License-Identifier: GPL-3.0-or-later
package app.nectarlink.services.client

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NectarlinkServiceContractTest {
    private val allowed = setOf("app.nectarlink", "app.nectarlink.dev")

    @Test
    fun uninstall_never_targets_nectarlink_or_invalid_packages() {
        assertTrue(NectarlinkServiceContract.isAllowedUninstallPackage("com.example.app", "sn.nectarlink.services"))
        assertFalse(NectarlinkServiceContract.isAllowedUninstallPackage("app.nectarlink", "sn.nectarlink.services"))
        assertFalse(NectarlinkServiceContract.isAllowedUninstallPackage("app.nectarlink.dev", "sn.nectarlink.services"))
        assertFalse(NectarlinkServiceContract.isAllowedUninstallPackage("app.nectarlink.services", "sn.nectarlink.services"))
        assertFalse(NectarlinkServiceContract.isAllowedUninstallPackage("sn.nectarlink.services", "app.nectarlink"))
        assertFalse(NectarlinkServiceContract.isAllowedUninstallPackage("sn.nectarlink.services.dev", "app.nectarlink"))
        assertFalse(NectarlinkServiceContract.isAllowedUninstallPackage("com.example.app; rm -rf /"))
        assertFalse(NectarlinkServiceContract.isAllowedUninstallPackage("invalid"))
    }

    @Test
    fun background_launch_and_provisioning_enforce_fixed_activity_and_package() {
        val pcStart = NectarlinkServiceContract.ALLOWED_BACKGROUND_ACTIVITY
        assertTrue(NectarlinkServiceContract.isAllowedBackgroundLaunch("app.nectarlink", pcStart, allowed))
        assertFalse(NectarlinkServiceContract.isAllowedBackgroundLaunch("app.nectarlink", "app.nectarlink.android.MainActivity", allowed))
        assertFalse(NectarlinkServiceContract.isAllowedBackgroundLaunch("com.other.app", pcStart, allowed))

        assertTrue(NectarlinkServiceContract.isAllowedProvisionPackage("app.nectarlink.dev", allowed))
        assertFalse(NectarlinkServiceContract.isAllowedProvisionPackage("com.other.app", allowed))
    }

    @Test
    fun shell_command_allowlist_matches_helper_limits() {
        assertTrue(NectarlinkServiceContract.isAllowedShellCommand("cmd statusbar expand-notifications", allowed))
        assertTrue(NectarlinkServiceContract.isAllowedShellCommand("settings put system screen_brightness 200", allowed))
        assertTrue(NectarlinkServiceContract.isAllowedShellCommand("pm uninstall com.example.app", allowed))
        assertTrue(
            NectarlinkServiceContract.isAllowedShellCommand(
                "am start -n app.nectarlink/${NectarlinkServiceContract.ALLOWED_BACKGROUND_ACTIVITY}",
                allowed,
            ),
        )
        assertFalse(NectarlinkServiceContract.isAllowedShellCommand("settings put system screen_brightness 256", allowed))
        assertFalse(NectarlinkServiceContract.isAllowedShellCommand("pm uninstall app.nectarlink", allowed))
        assertFalse(NectarlinkServiceContract.isAllowedShellCommand("am start -n com.android.settings/.Settings", allowed))
        assertFalse(NectarlinkServiceContract.isAllowedShellCommand("id", allowed))
    }

    @Test
    fun wallpaper_requests_and_pictures_stay_inside_limits() {
        assertTrue(
            NectarlinkServiceContract.isAllowedWallpaperRequest(
                NectarlinkServiceContract.WALLPAPER_DEFAULT_WIDTH,
                NectarlinkServiceContract.WALLPAPER_DEFAULT_HEIGHT,
                NectarlinkServiceContract.WALLPAPER_DEFAULT_BYTES,
            ),
        )
        assertFalse(NectarlinkServiceContract.isAllowedWallpaperRequest(0, 780, 80 * 1024))
        assertFalse(NectarlinkServiceContract.isAllowedWallpaperRequest(360, -1, 80 * 1024))
        assertFalse(NectarlinkServiceContract.isAllowedWallpaperRequest(360, 780, 0))
        assertFalse(
            NectarlinkServiceContract.isAllowedWallpaperRequest(
                NectarlinkServiceContract.MAX_WALLPAPER_DIMENSION + 1,
                780,
                80 * 1024,
            ),
        )
        assertFalse(
            NectarlinkServiceContract.isAllowedWallpaperRequest(
                360,
                780,
                NectarlinkServiceContract.MAX_WALLPAPER_BYTES + 1,
            ),
        )

        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 0)
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A)
        assertTrue(NectarlinkServiceContract.isAcceptableWallpaperJpeg(jpeg, 80 * 1024))
        assertFalse(NectarlinkServiceContract.isAcceptableWallpaperJpeg(jpeg, jpeg.size - 1))
        assertFalse(NectarlinkServiceContract.isAcceptableWallpaperJpeg(png, 80 * 1024))
        assertFalse(NectarlinkServiceContract.isAcceptableWallpaperJpeg(ByteArray(0), 80 * 1024))
        assertFalse(NectarlinkServiceContract.isAcceptableWallpaperJpeg(null, 80 * 1024))
    }

    @Test
    fun wallpaper_is_optional_and_keeps_api_version_1() {
        assertTrue(NectarlinkServiceContract.API_VERSION == 1)
        assertTrue(
            (NectarlinkServiceContract.CORE_ELEVATED_CAPABILITIES and NectarlinkServiceContract.CAP_WALLPAPER) == 0L,
        )
        assertTrue(
            NectarlinkServiceContract.hasAllRequiredCapabilities(
                NectarlinkServiceContract.requiredElevatedCapabilities(35),
                35,
            ),
        )
    }

    @Test
    fun supported_api_version_matches_known_range() {
        assertTrue(NectarlinkServiceContract.isSupportedApiVersion(NectarlinkServiceContract.API_VERSION))
        assertFalse(NectarlinkServiceContract.isSupportedApiVersion(0))
        assertFalse(NectarlinkServiceContract.isSupportedApiVersion(-1))
        assertFalse(NectarlinkServiceContract.isSupportedApiVersion(NectarlinkServiceContract.API_VERSION + 1))

        val full35 = NectarlinkServiceContract.requiredElevatedCapabilities(35)
        assertTrue(NectarlinkServiceContract.hasAllRequiredCapabilities(full35, 35))
        assertFalse(
            NectarlinkServiceContract.hasAllRequiredCapabilities(
                full35 and NectarlinkServiceContract.CAP_CLIPBOARD_SYNC.inv(),
                35,
            ),
        )
        assertFalse(
            NectarlinkServiceContract.hasAllRequiredCapabilities(
                full35 and NectarlinkServiceContract.CAP_APP_VIRTUAL_DISPLAY.inv(),
                35,
            ),
        )
        assertTrue(
            NectarlinkServiceContract.hasAllRequiredCapabilities(
                NectarlinkServiceContract.CORE_ELEVATED_CAPABILITIES,
                29,
            ),
        )
    }
}
