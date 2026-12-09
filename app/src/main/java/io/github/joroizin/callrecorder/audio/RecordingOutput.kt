package io.github.joroizin.callrecorder.audio

import android.os.ParcelFileDescriptor
import java.io.File

/**
 * Where one recording's audio is written: a private file, or an open document in the folder the
 * user chose. The document is created by the store before recording starts, already opened for
 * writing through the folder's grant.
 */
class RecordingOutput(
    private val file: File? = null,
    private val document: ParcelFileDescriptor? = null,
) {
    init {
        require(file != null || document != null) { "a recording needs a file or a document" }
    }

    /** Creates the encoder/muxer for this destination once the audio format is known. */
    fun writer(sampleRate: Int, bitrate: Int, channels: Int = 1): M4aWriter =
        file?.let { M4aWriter(it, sampleRate, bitrate, channels) }
            ?: M4aWriter(document!!, sampleRate, bitrate, channels)

    /** Closes the destination when no writer was ever created from it. */
    fun close() {
        runCatching { document?.close() }
    }
}
