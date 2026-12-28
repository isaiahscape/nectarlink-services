// SPDX-License-Identifier: GPL-3.0-or-later
package app.nectarlink.services.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Binder
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import kotlin.concurrent.thread

/**
 * The phone's own sound, captured from the remote submix.
 *
 * The submix records at its own volume, low by default. It is kept at full
 * volume on its own, never with volume keys: on some phones those raised the
 * speaker or ringer to the top instead (thtbee/nectarlink#1550).
 */
@SuppressLint("MissingPermission", "PrivateApi", "DiscouragedPrivateApi")
class DeviceAudioStreamer {
    fun openStream(): ParcelFileDescriptor? {
        var way: SubmixWay? = null
        val recorder = startSubmixRecorder(
            ways = SubmixWay.entries,
            open = ::openWay,
            start = { it.startRecording() },
            release = { it.release() },
            onAllFailed = { Log.w(TAG, "device audio unavailable", it) },
            onStarted = { way = it },
        ) ?: return null
        // Which way recorded, so a report of quiet sound on the PC shows it.
        Log.i(TAG, "recording the submix with $way")
        val pipe = runCatching { ParcelFileDescriptor.createPipe() }.getOrElse {
            Log.w(TAG, "no pipe for device audio", it)
            runCatching { recorder.stop() }
            recorder.release()
            return null
        }
        val fullVolume = if (way?.fixedVolume == false) holdSubmixFullVolume() else null
        thread(isDaemon = true, name = "nl-device-audio") {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { out ->
                    val buf = ByteArray(FRAME_BYTES)
                    while (true) {
                        val n = recorder.read(buf, 0, buf.size)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        out.flush()
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "device audio stream closed: ${e.message}")
            } finally {
                fullVolume?.let { runCatching { forceSubmixFullVolume(false, it) } }
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
            }
        }
        return pipe[0]
    }

    private fun openWay(way: SubmixWay): AudioRecord? = runCatching {
        val minBuf = maxOf(
            AudioRecord.getMinBufferSize(RATE, CHANNEL_MASK, ENCODING),
            FRAME_BYTES * 4,
        )
        val rec = when (way) {
            SubmixWay.ATTRS_FIXED_VOLUME, SubmixWay.ATTRS_PLAIN -> {
                val format = AudioFormat.Builder()
                    .setSampleRate(RATE)
                    .setChannelMask(CHANNEL_MASK)
                    .setEncoding(ENCODING)
                    .build()
                val builder = AudioRecord.Builder()
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(minBuf)
                builder.javaClass.getMethod("setAudioAttributes", AudioAttributes::class.java)
                    .invoke(builder, submixAttributes(way.fixedVolume))
                builder.build()
            }
            SubmixWay.LEGACY_SOURCE -> AudioRecord(
                MediaRecorder.AudioSource.REMOTE_SUBMIX,
                RATE,
                CHANNEL_MASK,
                ENCODING,
                minBuf,
            )
        }
        if (rec.state == AudioRecord.STATE_INITIALIZED) {
            rec
        } else {
            rec.release()
            null
        }
    }.onFailure { Log.d(TAG, "no recorder with $way: $it") }.getOrNull()

    private fun submixAttributes(fixedVolume: Boolean): AudioAttributes {
        val builder = AudioAttributes.Builder()
        builder.javaClass.getMethod("setInternalCapturePreset", Int::class.javaPrimitiveType)
            .invoke(builder, MediaRecorder.AudioSource.REMOTE_SUBMIX)
        if (fixedVolume) {
            builder.javaClass.getMethod("addTag", String::class.java).invoke(builder, SUBMIX_FIXED_VOLUME_TAG)
        }
        return builder.build()
    }

    /**
     * Keeps the submix alone at full volume while recording, the way
     * `AudioRecord` does for [SUBMIX_FIXED_VOLUME_TAG]. The audio service lets
     * go when told or when this process ends. The token to let go with, or
     * null when the call couldn't be made.
     */
    private fun holdSubmixFullVolume(): IBinder? {
        val token = Binder()
        return runCatching {
            forceSubmixFullVolume(true, token)
            token
        }.onFailure { Log.w(TAG, "can't keep the submix at full volume", it) }.getOrNull()
    }

    private fun forceSubmixFullVolume(on: Boolean, token: IBinder) {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java).invoke(null, "audio") as IBinder
        val audio = Class.forName("android.media.IAudioService\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
        audio.javaClass
            .getMethod("forceRemoteSubmixFullVolume", Boolean::class.javaPrimitiveType, IBinder::class.java)
            .invoke(audio, on, token)
    }

    companion object {
        private const val TAG = "DeviceAudioStreamer"
        private const val RATE = 48_000
        private const val CHANNEL_MASK = AudioFormat.CHANNEL_IN_STEREO
        private const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        private const val FRAME_BYTES = (RATE / 100) * 2 * 2

        /** `AudioRecord.SUBMIX_FIXED_VOLUME`: `AudioRecord` holds the submix at full volume while recording. */
        private const val SUBMIX_FIXED_VOLUME_TAG = "fixedVolume"
    }
}
