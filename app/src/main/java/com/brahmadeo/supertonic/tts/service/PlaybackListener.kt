package com.brahmadeo.supertonic.tts.service

/** Events of [PlaybackService], always called on the main thread. */
interface PlaybackListener {
    fun onStateChanged(isPlaying: Boolean, hasContent: Boolean, isSynthesizing: Boolean) {}
    fun onProgress(current: Int, total: Int) {}
    fun onPlaybackStopped() {}
    fun onExportComplete(success: Boolean, path: String) {}
    fun onChapterChanged(newText: String, chapterHref: String?, pageIndex: Int) {}
    fun onTransitioningChanged(isTransitioning: Boolean) {}
    fun onSleepTimerUpdated(secondsRemaining: Int) {}
    fun onSpeedChanged(speed: Float) {}
}
