package io.github.rudolfhk.audiosaver.ui

import io.github.rudolfhk.audiosaver.core.pipeline.DownloadOptions
import io.github.rudolfhk.audiosaver.core.pipeline.Processing
import io.github.rudolfhk.audiosaver.core.video.VideoQuality
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Audio, video or both, and the video quality: one choice for single links, mixes and the share
 * sheet, remembered between launches.
 */
class FormatChoice(private val prefs: FormatPreferences) {
    private val _audio = MutableStateFlow(prefs.audio)
    val audio: StateFlow<Boolean> = _audio.asStateFlow()

    private val _video = MutableStateFlow(prefs.video)
    val video: StateFlow<Boolean> = _video.asStateFlow()

    private val _quality = MutableStateFlow(prefs.quality)
    val quality: StateFlow<VideoQuality> = _quality.asStateFlow()

    fun setAudio(value: Boolean) {
        _audio.value = value
        prefs.audio = value
    }

    fun setVideo(value: Boolean) {
        _video.value = value
        prefs.video = value
    }

    fun setQuality(value: VideoQuality) {
        _quality.value = value
        prefs.quality = value
    }

    /** The video quality when the video is ticked, else null. */
    val videoQuality: VideoQuality? get() = _quality.value.takeIf { _video.value }

    /** Null when neither audio nor video is ticked: the download button is disabled then. */
    fun options(processing: Processing): DownloadOptions? {
        val video = videoQuality
        if (!_audio.value && video == null) return null
        return DownloadOptions(saveAudio = _audio.value, video = video, processing = processing)
    }
}
