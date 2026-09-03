package dev.patchline.recorder.recording

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import java.io.File

data class PlaybackState(
    val isPlaying: Boolean = false,
    val positionMs: Int = 0,
    val durationMs: Int = 0,
)

class AudioPlaybackController(private val context: Context) {
    private var player: MediaPlayer? = null
    var state: PlaybackState = PlaybackState()
        private set(value) {
            field = value
            onStateChanged?.invoke(value)
        }
    var onStateChanged: ((PlaybackState) -> Unit)? = null

    fun prepare(file: File) = prepare(Uri.fromFile(file))

    fun prepare(uri: Uri) {
        release()
        player = MediaPlayer.create(context, uri)?.also { mediaPlayer ->
            mediaPlayer.setOnCompletionListener {
                state = state.copy(isPlaying = false, positionMs = state.durationMs)
            }
            state = PlaybackState(durationMs = mediaPlayer.duration.coerceAtLeast(0))
        } ?: error("This recording could not be opened for playback.")
    }

    fun toggle() {
        val mediaPlayer = player ?: return
        if (!mediaPlayer.isPlaying && state.durationMs > 0 && state.positionMs >= state.durationMs) {
            mediaPlayer.seekTo(0)
        }
        if (mediaPlayer.isPlaying) mediaPlayer.pause() else mediaPlayer.start()
        state = state.copy(isPlaying = mediaPlayer.isPlaying, positionMs = mediaPlayer.currentPosition)
    }

    fun seekTo(positionMs: Int) {
        player?.seekTo(positionMs.coerceIn(0, state.durationMs))
        state = state.copy(positionMs = positionMs.coerceIn(0, state.durationMs))
    }

    fun refreshPosition() {
        val mediaPlayer = player ?: return
        state = state.copy(isPlaying = mediaPlayer.isPlaying, positionMs = mediaPlayer.currentPosition)
    }

    fun release() {
        player?.release()
        player = null
        state = PlaybackState()
    }
}
