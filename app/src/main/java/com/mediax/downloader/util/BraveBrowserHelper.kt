package com.mediax.downloader.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

sealed interface BraveLaunchResult {
    data object Opened : BraveLaunchResult
    data object NotInstalled : BraveLaunchResult
    data class Failed(val reason: String) : BraveLaunchResult
}

/**
 * Integrates MediaX with the external Brave Browser app (com.brave.browser)
 * for private browsing without bundling a heavy standalone browser engine.
 */
object BraveBrowserHelper {
    const val BRAVE_PACKAGE = "com.brave.browser"
    private const val BRAVE_PLAY_URL = "https://play.google.com/store/apps/details?id=$BRAVE_PACKAGE"
    private const val BRAVE_MARKET_URI = "market://details?id=$BRAVE_PACKAGE"
    private const val BRAVE_SEARCH_TEMPLATE = "https://search.brave.com/search?q=%s"
    private val DANGEROUS_SCHEMES = setOf("javascript", "file", "content", "vbscript", "blob", "data")

    fun isBraveInstalled(context: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    BRAVE_PACKAGE,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(BRAVE_PACKAGE, 0)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun getBraveVersion(context: Context): String? {
        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    BRAVE_PACKAGE,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(BRAVE_PACKAGE, 0)
            }
            info.versionName
        } catch (_: Exception) {
            null
        }
    }

    fun resolveSafeUrlOrSearch(rawInput: String): String? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return "https://search.brave.com"

        val schemePrefix = trimmed.substringBefore(':', missingDelimiterValue = "").lowercase()
        if (schemePrefix in DANGEROUS_SCHEMES) return null

        val lower = trimmed.lowercase()
        return when {
            lower.startsWith("https://") || lower.startsWith("http://") -> trimmed
            !trimmed.contains(' ') && trimmed.contains('.') -> "https://$trimmed"
            else -> {
                val encoded = URLEncoder.encode(trimmed, StandardCharsets.UTF_8.name())
                BRAVE_SEARCH_TEMPLATE.format(encoded)
            }
        }
    }

    fun openInBrave(context: Context, rawUrlOrQuery: String): BraveLaunchResult {
        val safeUrl = resolveSafeUrlOrSearch(rawUrlOrQuery)
            ?: return BraveLaunchResult.Failed("Unsafe URL scheme blocked")

        if (!isBraveInstalled(context)) {
            return BraveLaunchResult.NotInstalled
        }

        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
                setPackage(BRAVE_PACKAGE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            BraveLaunchResult.Opened
        } catch (e: Exception) {
            BraveLaunchResult.Failed(e.message ?: "Could not launch Brave Browser")
        }
    }

    fun openBraveInPlayStore(context: Context) {
        val marketIntent = Intent(Intent.ACTION_VIEW, Uri.parse(BRAVE_MARKET_URI)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launched = runCatching { context.startActivity(marketIntent) }.isSuccess
        if (!launched) {
            val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(BRAVE_PLAY_URL)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(webIntent) }
        }
    }

    fun openInDefaultBrowser(context: Context, rawUrlOrQuery: String): Boolean {
        val safeUrl = resolveSafeUrlOrSearch(rawUrlOrQuery) ?: return false
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.isSuccess
    }
}
