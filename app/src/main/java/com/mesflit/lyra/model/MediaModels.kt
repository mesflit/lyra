package com.mesflit.lyra.model

data class MediaItem(
    val videoId: String,
    val title: String,
    val author: String,
    val subtitle: String = "",
    val durationText: String = "",
    val thumbnailUrl: String = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
    val channelAvatarUrl: String = "",
    val isMusic: Boolean = false,
    val isShort: Boolean = false,
    val playlistId: String = "",
    val browseId: String = ""
)

data class CaptionTrack(
    val label: String,
    val languageCode: String,
    val baseUrl: String
)

data class CaptionCue(
    val startMs: Long,
    val endMs: Long,
    val text: String
)

data class FeedChip(
    val title: String,
    val continuation: String = "",
    val browseId: String = "",
    val params: String = ""
)

data class FeedShelf(
    val title: String,
    val items: List<MediaItem>,
    val isCarousel: Boolean = true
)

data class YouTubeHomeResult(
    val items: List<MediaItem>,
    val chips: List<FeedChip> = emptyList(),
    val isPersonalized: Boolean = false
)

data class RemotePlaylist(
    val title: String,
    val subtitle: String = "",
    val browseId: String = "",
    val playlistId: String = "",
    val thumbnailUrl: String = ""
)

data class UserPlaylist(
    val id: String,
    val name: String,
    val items: List<MediaItem> = emptyList()
)

data class StreamFormat(
    val url: String,
    val qualityLabel: String,
    val mimeType: String,
    val bitrate: Int = 0,
    val height: Int = 0,
    val fps: Int = 30,
    val isAudioOnly: Boolean = false,
    val isVideoOnly: Boolean = false,
    val isHls: Boolean = false,
    val hlsVariantM3u8: String? = null,
    val userAgent: String = ""
)

data class CommentItem(
    val author: String,
    val text: String,
    val likes: String = "",
    val publishedTime: String = ""
)

data class ResolvedStreams(
    val videoId: String,
    val title: String,
    val author: String,
    val channelId: String = "",
    val description: String = "",
    val durationSec: Long = 0L,
    val thumbnailUrl: String = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
    val hlsUrl: String? = null,
    val hlsAudioUrl: String? = null,
    val userAgent: String = "",
    val videoFormats: List<StreamFormat> = emptyList(),
    val audioFormats: List<StreamFormat> = emptyList(),
    val sourceName: String = "",
    val playbackTrackingUrl: String = "",
    val watchtimeTrackingUrl: String = ""
) {
    fun pickBestVideo(preferredQuality: String): StreamFormat? {
        if (preferredQuality.equals("auto", ignoreCase = true)) {
            // Prefer verified adaptive HD (1080p/720p) merged with original-language audio & PO Token!
            if (videoFormats.isNotEmpty() && audioFormats.isNotEmpty()) {
                val hdPref = videoFormats.firstOrNull { it.height == 1080 }
                    ?: videoFormats.firstOrNull { it.height in 720..1080 }
                    ?: videoFormats.firstOrNull { it.height <= 1080 }
                    ?: videoFormats.firstOrNull()
                if (hdPref != null) return hdPref
            }
            if (!hlsUrl.isNullOrBlank()) {
                return StreamFormat(
                    url = hlsUrl,
                    qualityLabel = "Auto",
                    mimeType = "application/x-mpegURL",
                    isAudioOnly = false,
                    isHls = true,
                    userAgent = userAgent
                )
            }
            val anyFmt = videoFormats.firstOrNull()
            if (anyFmt != null) return anyFmt
        }

        val exact = videoFormats.firstOrNull {
            it.qualityLabel.equals(preferredQuality, ignoreCase = true) ||
                it.qualityLabel.startsWith(preferredQuality, ignoreCase = true)
        } ?: run {
            val baseTier = preferredQuality.removeSuffix("60").removeSuffix("50")
            if (baseTier != preferredQuality) {
                videoFormats.firstOrNull { it.qualityLabel.startsWith(baseTier, ignoreCase = true) }
            } else null
        } ?: run {
            val targetP = preferredQuality.filter { it.isDigit() }.toIntOrNull()
            if (targetP != null && targetP >= 144) {
                videoFormats.firstOrNull { it.height <= targetP } ?: videoFormats.lastOrNull()
            } else null
        }
        if (exact != null) return exact

        if (!hlsUrl.isNullOrBlank()) {
            return StreamFormat(
                url = hlsUrl,
                qualityLabel = "Auto",
                mimeType = "application/x-mpegURL",
                isAudioOnly = false,
                isHls = true,
                userAgent = userAgent
            )
        }
        return videoFormats.maxByOrNull { it.height * 1_000_000 + it.bitrate }
    }

    fun pickBestAudio(): StreamFormat? {
        // Direct adaptive audio (M4A AAC or WebM Opus) plays instantaneously in ExoPlayer with frame-accurate sync!
        val directM4a = audioFormats.firstOrNull { it.mimeType.contains("audio/mp4", ignoreCase = true) }
        val directBest = directM4a ?: audioFormats.firstOrNull()
        if (directBest != null) return directBest
        if (!hlsAudioUrl.isNullOrBlank()) {
            return StreamFormat(
                url = hlsAudioUrl,
                qualityLabel = "AAC",
                mimeType = "application/x-mpegURL",
                bitrate = 128_000,
                isAudioOnly = true,
                isHls = true,
                userAgent = userAgent
            )
        }
        if (!hlsUrl.isNullOrBlank()) {
            return StreamFormat(
                url = hlsUrl,
                qualityLabel = "HLS",
                mimeType = "application/x-mpegURL",
                bitrate = 128_000,
                isAudioOnly = true,
                isHls = true,
                userAgent = userAgent
            )
        }
        return videoFormats.minByOrNull { it.bitrate }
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
    val isShuffled: Boolean = false,
    val errorMessage: String? = null,
    val queueSize: Int = 0,
    val queueIndex: Int = -1
)
