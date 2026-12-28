// SPDX-License-Identifier: GPL-3.0-or-later
package app.nectarlink.services.audio

/** Ways [DeviceAudioStreamer] tries to open a `REMOTE_SUBMIX` recorder, in order. */
internal enum class SubmixWay(
    /** `AudioRecord` keeps the submix at full volume itself. */
    val fixedVolume: Boolean,
) {
    /** `REMOTE_SUBMIX` attributes with the `fixedVolume` tag. */
    ATTRS_FIXED_VOLUME(fixedVolume = true),

    /** `REMOTE_SUBMIX` attributes without it. */
    ATTRS_PLAIN(fixedVolume = false),

    /** The old `AudioRecord(REMOTE_SUBMIX, ...)` constructor. */
    LEGACY_SOURCE(fixedVolume = false),
}

/**
 * Tries each [SubmixWay] in [ways] until one opens and starts recording, and
 * says which one did ([onStarted]). Releases any recorder whose start fails so
 * no submix handle leaks.
 */
internal fun <R : Any> startSubmixRecorder(
    ways: List<SubmixWay>,
    open: (SubmixWay) -> R?,
    start: (R) -> Unit,
    release: (R) -> Unit,
    onAllFailed: (RuntimeException?) -> Unit = {},
    onStarted: (SubmixWay) -> Unit = {},
): R? {
    var failure: RuntimeException? = null
    for (way in ways) {
        val rec = open(way) ?: continue
        try {
            start(rec)
            onStarted(way)
            return rec
        } catch (e: RuntimeException) {
            failure = e
            runCatching { release(rec) }
        }
    }
    onAllFailed(failure)
    return null
}
