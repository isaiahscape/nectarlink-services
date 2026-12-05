// SPDX-License-Identifier: GPL-3.0-or-later
package app.nectarlink.services.wallpaper

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.system.Os
import android.system.OsConstants
import android.util.Log
import android.view.Display
import app.nectarlink.services.WallpaperImage
import app.nectarlink.services.client.NectarlinkServiceContract
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/**
 * Reads this phone's home-screen wallpaper for the phone picture on a PC's Home
 * (NectarLink's `wallpaper.send`, `docs/protocol/wallpaper.md`).
 *
 * The NectarLink app can only read the wallpaper itself with All files access on
 * Android 13 and later, which its Google Play build never has. This package holds
 * `READ_WALLPAPER_INTERNAL` instead, so it reads the picture, cuts it from its
 * middle to the phone screen's shape, and hands back a small JPEG that goes
 * straight into `wallpaper.image`. The cutting and shrinking follow the app's own
 * `PhoneWallpaper`, so a PC gets the same picture either way.
 */
// Lint only knows the public MANAGE_EXTERNAL_STORAGE route; [canRead] checks the one used here.
@SuppressLint("MissingPermission")
internal object WallpaperReader {
    private const val TAG = "NectarlinkWallpaper"

    const val PERMISSION = "android.permission.READ_WALLPAPER_INTERNAL"

    /**
     * Samsung One UI's wallpaper host: wraps ordinary static Gallery photos
     * (`LayeredWallpaperService`) while still serving the photo through
     * `WallpaperManager.getWallpaperFile(FLAG_SYSTEM)`.
     */
    private const val SAMSUNG_WALLPAPER_PACKAGE = "com.samsung.android.wallpaper.live"

    /** JPEG qualities tried in turn until the picture fits the byte limit. */
    private val QUALITIES = intArrayOf(82, 72, 62, 52, 42)

    /** One read at a time: each holds a decoded bitmap. */
    private val lock = Any()

    fun canRead(context: Context): Boolean =
        context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /**
     * Whether a `WallpaperInfo` component is a live wallpaper with no static
     * picture to read. Android's `ImageWallpaper` and Samsung's host show
     * static photos too, so they aren't turned away up front.
     */
    fun isLiveService(packageName: String?, serviceName: String?): Boolean {
        if (packageName.isNullOrEmpty()) return false
        if (packageName == SAMSUNG_WALLPAPER_PACKAGE) return false
        if (serviceName == "ImageWallpaper" || serviceName?.endsWith(".ImageWallpaper") == true) return false
        return true
    }

    /**
     * The picture's size: the phone screen's shape, as big as fits in
     * [maxWidth] by [maxHeight] (portrait, whichever way the phone is held).
     */
    fun targetSize(screenWidth: Int, screenHeight: Int, maxWidth: Int, maxHeight: Int): Pair<Int, Int> {
        val shortSide = minOf(screenWidth, screenHeight)
        val longSide = maxOf(screenWidth, screenHeight)
        if (shortSide <= 0) return maxWidth to maxHeight
        val scale = minOf(maxWidth.toDouble() / shortSide, maxHeight.toDouble() / longSide)
        val w = (shortSide * scale).toInt().coerceIn(1, maxWidth)
        val h = (longSide * scale).toInt().coerceIn(1, maxHeight)
        return w to h
    }

    /**
     * The middle part of a [sourceWidth] by [sourceHeight] picture that has
     * [width] by [height]'s shape, as `[left, top, right, bottom]`.
     */
    fun cropRect(sourceWidth: Int, sourceHeight: Int, width: Int, height: Int): IntArray {
        if (sourceWidth <= 0 || sourceHeight <= 0 || width <= 0 || height <= 0) return intArrayOf(0, 0, 0, 0)
        val wanted = width.toDouble() / height
        return if (sourceWidth.toDouble() / sourceHeight > wanted) {
            val w = (sourceHeight * wanted).roundToInt().coerceIn(1, sourceWidth)
            val left = (sourceWidth - w) / 2
            intArrayOf(left, 0, left + w, sourceHeight)
        } else {
            val h = (sourceWidth / wanted).roundToInt().coerceIn(1, sourceHeight)
            val top = (sourceHeight - h) / 2
            intArrayOf(0, top, sourceWidth, top + h)
        }
    }

    /**
     * The power of two to decode a [sourceWidth] by [sourceHeight] file at, so
     * it's still at least [width] by [height] once cut to that shape: never
     * the whole picture in memory for a tiny one.
     */
    fun sampleSize(sourceWidth: Int, sourceHeight: Int, width: Int, height: Int): Int {
        val crop = cropRect(sourceWidth, sourceHeight, width, height)
        val cropWidth = crop[2] - crop[0]
        val cropHeight = crop[3] - crop[1]
        if (cropWidth <= 0 || cropHeight <= 0) return 1
        var sample = 1
        while (cropWidth / (sample * 2) >= width && cropHeight / (sample * 2) >= height) {
            sample *= 2
        }
        return sample
    }

    /**
     * Reads the home-screen wallpaper and shrinks it to a JPEG of the phone
     * screen's shape that fits [maxWidth] by [maxHeight] and [maxBytes], or
     * says why not. Slow: runs on the Binder thread that asked.
     */
    fun read(context: Context, maxWidth: Int, maxHeight: Int, maxBytes: Int): WallpaperImage {
        if (!canRead(context)) return without(NectarlinkServiceContract.WALLPAPER_WHY_ACCESS)
        return synchronized(lock) { readLocked(context, maxWidth, maxHeight, maxBytes) }
    }

    private fun readLocked(context: Context, maxWidth: Int, maxHeight: Int, maxBytes: Int): WallpaperImage {
        val manager = runCatching { WallpaperManager.getInstance(context) }.getOrNull()
            ?: return without(NectarlinkServiceContract.WALLPAPER_WHY_NONE)
        if (!runCatching { manager.isWallpaperSupported }.getOrDefault(true)) {
            return without(NectarlinkServiceContract.WALLPAPER_WHY_NONE)
        }
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                manager.getWallpaperInfo(WallpaperManager.FLAG_SYSTEM)
            } else {
                manager.wallpaperInfo
            }
        }.getOrNull()
        if (isLiveService(info?.packageName, info?.serviceName)) {
            return without(NectarlinkServiceContract.WALLPAPER_WHY_LIVE)
        }

        val (width, height) = screenSize(context).let { (w, h) -> targetSize(w, h, maxWidth, maxHeight) }
        val picture = try {
            // Only the built-in wallpaper has neither a service nor a file. With a service
            // and no file, Android's drawable would be that built-in picture, not what's
            // on the home screen, so there is nothing true to send.
            fromFile(manager, width, height) ?: if (info == null) fromDrawable(manager, width, height) else null
        } catch (e: SecurityException) {
            Log.i(TAG, "the wallpaper can't be read", e)
            return without(NectarlinkServiceContract.WALLPAPER_WHY_ACCESS)
        } catch (e: Exception) {
            Log.w(TAG, "the wallpaper couldn't be read", e)
            null
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "the wallpaper is too big to read", e)
            null
        } ?: return without(
            if (info != null) NectarlinkServiceContract.WALLPAPER_WHY_LIVE else NectarlinkServiceContract.WALLPAPER_WHY_NONE,
        )

        val jpeg = try {
            QUALITIES.asSequence()
                .map { quality -> encode(picture, quality, maxBytes) }
                .firstOrNull { it.size <= maxBytes }
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "the wallpaper couldn't be encoded", e)
            null
        } finally {
            picture.recycle()
        }
        return if (jpeg != null) {
            WallpaperImage(jpeg = jpeg, why = "")
        } else {
            without(NectarlinkServiceContract.WALLPAPER_WHY_NONE)
        }
    }

    private fun without(why: String) = WallpaperImage(jpeg = null, why = why)

    /** The built-in screen's full size in pixels. */
    private fun screenSize(context: Context): Pair<Int, Int> {
        val mode = runCatching {
            context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.mode
        }.getOrNull()
        if (mode != null && mode.physicalWidth > 0 && mode.physicalHeight > 0) {
            return mode.physicalWidth to mode.physicalHeight
        }
        val metrics = context.resources.displayMetrics
        return metrics.widthPixels to metrics.heightPixels
    }

    /** The wallpaper's own file, decoded no bigger than needed; null when it has none. */
    private fun fromFile(manager: WallpaperManager, width: Int, height: Int): Bitmap? {
        val file = manager.getWallpaperFile(WallpaperManager.FLAG_SYSTEM) ?: return null
        val options = BitmapFactory.Options()
        var seeked = false
        val decodedFromFirst = file.use { descriptor ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFileDescriptor(descriptor.fileDescriptor, null, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            options.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, width, height)
            // Some OEMs (Samsung One UI's LayeredWallpaperService) serve the wallpaper
            // over a pipe, where lseek fails with ESPIPE; a fresh descriptor is opened
            // below when that happens.
            seeked = runCatching { Os.lseek(descriptor.fileDescriptor, 0L, OsConstants.SEEK_SET) }.isSuccess
            if (seeked) BitmapFactory.decodeFileDescriptor(descriptor.fileDescriptor, null, options) else null
        }
        val reopened = if (seeked) {
            null
        } else {
            manager.getWallpaperFile(WallpaperManager.FLAG_SYSTEM)?.use { descriptor ->
                BitmapFactory.decodeFileDescriptor(descriptor.fileDescriptor, null, options)
            }
        }
        val decoded = decodedFromFirst ?: reopened ?: return null
        return fit(decoded, width, height, recycleSource = true)
    }

    /** The wallpaper as Android draws it (the built-in one has no file). */
    private fun fromDrawable(manager: WallpaperManager, width: Int, height: Int): Bitmap? {
        try {
            val drawable = manager.drawable ?: return null
            if (drawable is BitmapDrawable) {
                val bitmap = drawable.bitmap ?: return null
                return fit(bitmap, width, height, recycleSource = false)
            }
            val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: width
            val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: height
            val crop = cropRect(w, h, width, height)
            val cropWidth = crop[2] - crop[0]
            if (cropWidth <= 0) return null
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val scale = width.toFloat() / cropWidth
            canvas.scale(scale, scale)
            canvas.translate(-crop[0].toFloat(), -crop[1].toFloat())
            drawable.setBounds(0, 0, w, h)
            drawable.draw(canvas)
            return bitmap
        } finally {
            // WallpaperManager keeps the full-size bitmap it loaded; this process lives on.
            runCatching { manager.forgetLoadedWallpaper() }
        }
    }

    /** [source] cut to [width] by [height]'s shape from its middle, and scaled to it. */
    private fun fit(source: Bitmap, width: Int, height: Int, recycleSource: Boolean): Bitmap {
        val crop = cropRect(source.width, source.height, width, height)
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(
            source,
            Rect(crop[0], crop[1], crop[2], crop[3]),
            Rect(0, 0, width, height),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        if (recycleSource && source !== out) source.recycle()
        return out
    }

    private fun encode(bitmap: Bitmap, quality: Int, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream(maxBytes.coerceAtMost(64 * 1024))
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return out.toByteArray()
    }
}
