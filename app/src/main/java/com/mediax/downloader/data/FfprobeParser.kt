package com.mediax.downloader.data

import org.json.JSONObject

data class FfprobeVerificationResult(
    val isValid: Boolean,
    val durationSeconds: Long,
    val width: Int?,
    val height: Int?,
    val videoCodec: String?,
    val audioCodec: String?,
    val formatName: String?
)

object FfprobeParser {
    fun parse(jsonText: String?): FfprobeVerificationResult? {
        if (jsonText.isNullOrBlank()) return null
        return try {
            val root = JSONObject(jsonText)
            val format = root.optJSONObject("format")
            val duration = format?.optString("duration")?.toDoubleOrNull()?.toLong() ?: 0L
            val formatName = format?.optString("format_name")?.takeIf { it.isNotBlank() }

            val streams = root.optJSONArray("streams")
            var videoCodec: String? = null
            var audioCodec: String? = null
            var width: Int? = null
            var height: Int? = null

            if (streams != null) {
                for (i in 0 until streams.length()) {
                    val s = streams.optJSONObject(i) ?: continue
                    val type = s.optString("codec_type")
                    val codec = s.optString("codec_name").takeIf { it.isNotBlank() }
                    if (type == "video" && videoCodec == null) {
                        videoCodec = codec
                        width = s.optInt("width").takeIf { it > 0 }
                        height = s.optInt("height").takeIf { it > 0 }
                    } else if (type == "audio" && audioCodec == null) {
                        audioCodec = codec
                    }
                }
            }

            val isValid = videoCodec != null || audioCodec != null
            FfprobeVerificationResult(
                isValid = isValid,
                durationSeconds = duration,
                width = width,
                height = height,
                videoCodec = videoCodec,
                audioCodec = audioCodec,
                formatName = formatName
            )
        } catch (_: Exception) {
            null
        }
    }
}
