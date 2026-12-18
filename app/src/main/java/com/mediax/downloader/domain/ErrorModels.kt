package com.mediax.downloader.domain

enum class MediaXErrorType(
    val title: String,
    val defaultMessage: String,
    val recoverySuggestion: String
) {
    VIDEO_NOT_FOUND(
        title = "Video Not Found",
        defaultMessage = "No downloadable video stream was found at this URL.",
        recoverySuggestion = "Verify the URL points to an active video page or playlist, not an expired or deleted post."
    ),
    IMAGE_ONLY_WEBPAGE(
        title = "Image-Only Webpage",
        defaultMessage = "This webpage appears to contain images or static HTML without any video or audio streams.",
        recoverySuggestion = "Paste a direct video, playlist, or media page URL supported by yt-dlp."
    ),
    UNSUPPORTED_WEBSITE(
        title = "Unsupported Website",
        defaultMessage = "yt-dlp does not recognize a supported media extractor for this URL.",
        recoverySuggestion = "Check if yt-dlp needs an update in Engine Manager or verify the direct media URL."
    ),
    YTDLP_EXECUTION_FAILURE(
        title = "yt-dlp Execution Failure",
        defaultMessage = "yt-dlp exited with an error while inspecting or downloading the media.",
        recoverySuggestion = "Run a yt-dlp health check or update yt-dlp in Engine Manager, or inspect logs in Advanced Mode."
    ),
    TERMUX_DISCONNECTED(
        title = "Termux Disconnected",
        defaultMessage = "Termux is not installed or could not be reached via RUN_COMMAND.",
        recoverySuggestion = "Install Termux (F-Droid/GitHub release) and ensure allow-external-apps=true is set in ~/.termux/termux.properties."
    ),
    RUN_COMMAND_PERMISSION_MISSING(
        title = "Termux Permission Missing",
        defaultMessage = "MediaX lacks the com.termux.permission.RUN_COMMAND permission.",
        recoverySuggestion = "Grant Termux RUN_COMMAND permission from the prompt or Android App Info permissions."
    ),
    FFMPEG_UNAVAILABLE(
        title = "FFmpeg Unavailable",
        defaultMessage = "FFmpeg is required to merge separate video/audio streams or convert audio containers.",
        recoverySuggestion = "Install or repair FFmpeg in Engine Manager (pkg install ffmpeg in Termux)."
    ),
    FFPROBE_UNAVAILABLE(
        title = "FFprobe Unavailable",
        defaultMessage = "FFprobe is required to verify final media containers and stream integrity.",
        recoverySuggestion = "Install or repair FFmpeg/FFprobe in Engine Manager (pkg install ffmpeg in Termux)."
    ),
    RESOLUTION_UNAVAILABLE(
        title = "Resolution Unavailable",
        defaultMessage = "The requested resolution is not offered by the source media.",
        recoverySuggestion = "Choose one of the available resolutions extracted by yt-dlp or select Best Available."
    ),
    AUTHENTICATION_REQUIRED(
        title = "Authentication Required",
        defaultMessage = "This media requires sign-in, session cookies, or private account access.",
        recoverySuggestion = "MediaX never bypasses authentication gates. Use publicly accessible media URLs."
    ),
    DRM_PROTECTED_MEDIA(
        title = "DRM-Protected Media",
        defaultMessage = "This stream uses DRM protection (e.g., Widevine/PlayReady) and cannot be downloaded.",
        recoverySuggestion = "DRM-protected content cannot be extracted or downloaded."
    ),
    NETWORK_FAILURE(
        title = "Network Failure",
        defaultMessage = "Could not connect to the remote host or transfer timed out.",
        recoverySuggestion = "Check your internet connection and retry the operation."
    ),
    INSUFFICIENT_STORAGE(
        title = "Insufficient Storage",
        defaultMessage = "Not enough free internal storage space inside MediaX private storage.",
        recoverySuggestion = "Free up space in Media Library by deleting old downloads or exporting them to Gallery."
    ),
    FILE_VERIFICATION_FAILURE(
        title = "File Verification Failed",
        defaultMessage = "The downloaded file is missing, empty, or failed FFprobe stream verification.",
        recoverySuggestion = "Retry the download or verify FFmpeg/FFprobe health in Engine Manager."
    ),
    INVALID_URL(
        title = "Invalid URL",
        defaultMessage = "The entered text is not a valid HTTP/HTTPS media URL.",
        recoverySuggestion = "Paste a complete URL starting with http:// or https://."
    )
}

data class MediaXError(
    val type: MediaXErrorType,
    val message: String = type.defaultMessage,
    val recoveryAction: String = type.recoverySuggestion,
    val technicalDetails: String? = null
)
