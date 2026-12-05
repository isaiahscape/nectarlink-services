// SPDX-License-Identifier: GPL-3.0-or-later
package app.nectarlink.services

import android.os.Parcel
import android.os.Parcelable

/**
 * The phone's home-screen wallpaper as NectarLink's `wallpaper.image` message wants it:
 * either a small [jpeg], or [why] there is none (one of the `WALLPAPER_WHY_*` reasons in
 * `NectarlinkServiceContract`). Never both.
 */
class WallpaperImage(
    val jpeg: ByteArray?,
    val why: String,
) : Parcelable {
    val hasPicture: Boolean
        get() = jpeg != null && jpeg.isNotEmpty()

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeByteArray(jpeg)
        dest.writeString(why)
    }

    override fun toString(): String =
        if (hasPicture) "WallpaperImage(jpeg=${jpeg?.size} bytes)" else "WallpaperImage(why=$why)"

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<WallpaperImage> = object : Parcelable.Creator<WallpaperImage> {
            override fun createFromParcel(source: Parcel): WallpaperImage = WallpaperImage(
                jpeg = source.createByteArray(),
                why = source.readString().orEmpty(),
            )

            override fun newArray(size: Int): Array<WallpaperImage?> = arrayOfNulls(size)
        }
    }
}
