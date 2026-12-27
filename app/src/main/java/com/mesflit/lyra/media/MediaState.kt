package com.mesflit.lyra.media

data class MediaState(
    val videoId: String = "",
    val title: String = "",
    val artist: String = "",
    val artworkUrl: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isMusic: Boolean = false
)
