package com.mesflit.lyra.model

data class MediaItem(
    val videoId: String,
    val title: String,
    val author: String,
    val subtitle: String = "",
    val durationText: String = "",
    val thumbnailUrl: String = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
    val isMusic: Boolean = false,
    val isShort: Boolean = false
)

data class StreamFormat(
    val url: String,
    val qualityLabel: String,
    val mimeType: String,
    val bitrate: Int = 0,
    val isAudioOnly: Boolean = false,
    val isHls: Boolean = false
)

data class ResolvedStreams(
    val videoId: String,
    val title: String,
    val author: String,
    val description: String = "",
    val durationSec: Long = 0L,
    val thumbnailUrl: String = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
    val hlsUrl: String? = null,
    val videoFormats: List<StreamFormat> = emptyList(),
    val audioFormats: List<StreamFormat> = emptyList(),
    val sourceName: String = ""
) {
    fun pickBestVideo(preferredQuality: String): StreamFormat? {
        if (preferredQuality == "auto" && !hlsUrl.isNullOrBlank()) {
            return StreamFormat(
                url = hlsUrl,
                qualityLabel = "Auto (HLS)",
                mimeType = "application/x-mpegURL",
                isAudioOnly = false,
                isHls = true
            )
        }
        val exact = videoFormats.firstOrNull {
            it.qualityLabel.startsWith(preferredQuality, ignoreCase = true)
        }
        if (exact != null) return exact
        if (!hlsUrl.isNullOrBlank()) {
            return StreamFormat(
                url = hlsUrl,
                qualityLabel = "Auto (HLS)",
                mimeType = "application/x-mpegURL",
                isAudioOnly = false,
                isHls = true
            )
        }
        return videoFormats.maxByOrNull { it.bitrate }
    }

    fun pickBestAudio(): StreamFormat? {
        return audioFormats.firstOrNull { it.mimeType.contains("audio/mp4", ignoreCase = true) }
            ?: audioFormats.maxByOrNull { it.bitrate }
            ?: videoFormats.minByOrNull { it.bitrate }
    }
}

data class SponsorSegment(
    val startSec: Double,
    val endSec: Double,
    val category: String
)

data class AccountProfile(
    val signedIn: Boolean = false,
    val authMethod: String = "",
    val displayName: String = "",
    val handle: String = "",
    val avatarUrl: String = "",
    val strippedTrackersCount: Int = 0
)

data class PlayerSnapshot(
    val item: MediaItem? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isAudioOnly: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val activeQuality: String = "Auto",
    val playbackSpeed: Float = 1.0f,
    val isLooping: Boolean = false,
    val errorMessage: String? = null,
    val queueSize: Int = 0,
    val queueIndex: Int = -1
)
