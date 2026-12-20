package com.mediax.downloader.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.example.MainActivity
import com.example.R
import com.mediax.downloader.MediaXApplication

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel(this)

        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .setChannelId(MEDIA_CHANNEL_ID)
            .setChannelName(R.string.notification_channel_playback)
            .setNotificationId(MEDIA_NOTIFICATION_ID)
            .build()
            .apply {
                setSmallIcon(R.drawable.ic_stat_mediax)
            }
        setMediaNotificationProvider(notificationProvider)

        val sharedPlayer = (application as MediaXApplication).container.playbackController.player

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_PLAYER, true)
        }
        val sessionActivityIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val session = MediaSession.Builder(this, sharedPlayer)
            .setId("mediax_playback_session")
            .setSessionActivity(sessionActivityIntent)
            .build()
        mediaSession = session
        addSession(session)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val result = super.onStartCommand(intent, flags, startId)
        val session = mediaSession
        if (session != null && intent?.action == ACTION_START_PLAYBACK && session.player.mediaItemCount > 0) {
            runCatching {
                onUpdateNotification(session, session.player.playWhenReady)
            }
        }
        return result
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null ||
            !player.playWhenReady ||
            player.mediaItemCount == 0 ||
            player.playbackState == Player.STATE_ENDED
        ) {
            stopSelf()
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onDestroy() {
        mediaSession?.let { session ->
            // Release only the session; AppContainer.playbackController owns the shared ExoPlayer instance.
            removeSession(session)
            session.release()
            mediaSession = null
        }
        super.onDestroy()
    }

    companion object {
        const val MEDIA_CHANNEL_ID = "mediax_playback_controls"
        const val MEDIA_NOTIFICATION_ID = 4107
        const val ACTION_START_PLAYBACK = "com.mediax.downloader.ACTION_START_PLAYBACK"
        const val EXTRA_OPEN_PLAYER = "extra_open_active_player"

        fun ensureNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    ?: return
                val existing = manager.getNotificationChannel(MEDIA_CHANNEL_ID)
                if (existing == null) {
                    val channel = NotificationChannel(
                        MEDIA_CHANNEL_ID,
                        context.getString(R.string.notification_channel_playback),
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = "MediaX lock-screen and notification shade playback controls"
                        setShowBadge(false)
                        lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                    }
                    manager.createNotificationChannel(channel)
                }
            }
        }

        fun ensureStartedForPlayback(context: Context) {
            runCatching {
                ensureNotificationChannel(context)
                val intent = Intent(context, PlaybackService::class.java).apply {
                    action = ACTION_START_PLAYBACK
                }
                context.startService(intent)
            }
        }
    }
}
