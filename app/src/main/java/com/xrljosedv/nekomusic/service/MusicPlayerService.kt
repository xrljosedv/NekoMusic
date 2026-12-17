package com.xrljosedv.nekomusic.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.audiofx.Equalizer
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat as MediaNotificationCompat
import androidx.media.session.MediaButtonReceiver
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.xrljosedv.nekomusic.MainActivity
import com.xrljosedv.nekomusic.R
import com.xrljosedv.nekomusic.data.AuthStorage
import com.xrljosedv.nekomusic.data.MusicApiEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class MusicPlayerService : Service() {

    companion object {
        const val CHANNEL_ID = "nekomusic_playback_channel_v2"
        const val NOTIFICATION_ID = 1042
        const val ACTION_PLAY_PAUSE = "com.xrljosedv.nekomusic.PLAY_PAUSE"
        const val ACTION_NEXT = "com.xrljosedv.nekomusic.NEXT"
        const val ACTION_PREV = "com.xrljosedv.nekomusic.PREV"
        const val ACTION_STOP = "com.xrljosedv.nekomusic.STOP"
    }

    inner class LocalBinder : Binder() {
        fun getService(): MusicPlayerService = this@MusicPlayerService
    }

    private val binder = LocalBinder()
    private lateinit var player: ExoPlayer
    private lateinit var authStorage: AuthStorage
    private lateinit var mediaSession: MediaSessionCompat
    private var wakeLock: PowerManager.WakeLock? = null
    private var equalizer: Equalizer? = null

    private val artworkClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var resolveJob: Job? = null
    private var artworkJob: Job? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var queue: MutableList<JSONObject> = mutableListOf()
    private var currentIndex: Int = -1
    private var currentTrack: JSONObject? = null
    private var currentArtwork: Bitmap? = null
    private var currentArtworkUrl: String = ""
    private var isResolving: Boolean = false
    private var usedFallback: Boolean = false
    private var shuffleEnabled: Boolean = false
    private var repeatModeState: Int = 0
    private var playbackSpeed: Float = 1.0f
    private var eqPreset: String = "normal"
    private var sleepEndTimeMs: Long = 0L

    var onStateChanged: ((JSONObject) -> Unit)? = null

    private val progressRunnable = object : Runnable {
        override fun run() {
            if (sleepEndTimeMs > 0L && System.currentTimeMillis() >= sleepEndTimeMs) {
                sleepEndTimeMs = 0L
                if (::player.isInitialized && player.isPlaying) {
                    player.pause()
                }
            }
            updateMediaSessionPlaybackState()
            emitState()
            if (::player.isInitialized && (player.isPlaying || isResolving)) {
                mainHandler.postDelayed(this, 350)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        authStorage = AuthStorage(this)
        eqPreset = authStorage.getSettings().optString("eqPreset", "normal")
        createNotificationChannel()

        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NekoMusic::AudioWakeLock")?.apply {
            setReferenceCounted(false)
        }

        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        player = ExoPlayer.Builder(this)
            .setAudioAttributes(attrs, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        setupMediaSession()

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    acquireWakeLockSafe()
                    startForegroundSafe()
                    mainHandler.removeCallbacks(progressRunnable)
                    mainHandler.post(progressRunnable)
                } else {
                    releaseWakeLockSafe()
                    updateNotification()
                }
                updateMediaSessionPlaybackState()
                emitState()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    applyEqualizerPreset(eqPreset)
                    updateMediaSessionMetadata()
                    updateMediaSessionPlaybackState()
                    updateNotification()
                } else if (playbackState == Player.STATE_ENDED) {
                    handleTrackEnded()
                }
                emitState()
            }

            override fun onPlayerError(error: PlaybackException) {
                val track = currentTrack
                val fallback = track?.optString("fallbackUrl") ?: ""
                if (!usedFallback && fallback.startsWith("http")) {
                    usedFallback = true
                    playUrlInternal(fallback)
                } else {
                    isResolving = false
                    updateMediaSessionPlaybackState()
                    emitState()
                }
            }
        })
    }

    private fun setupMediaSession() {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivityPending = PendingIntent.getActivity(
            this, 10, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession = MediaSessionCompat(this, "NekoMusicSession").apply {
            setSessionActivity(sessionActivityPending)
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    if (!player.isPlaying) togglePlayPause()
                }

                override fun onPause() {
                    if (player.isPlaying) togglePlayPause()
                }

                override fun onSkipToNext() {
                    playNext()
                }

                override fun onSkipToPrevious() {
                    playPrev()
                }

                override fun onSeekTo(pos: Long) {
                    seekTo(pos)
                }

                override fun onStop() {
                    stopPlaybackAndNotification()
                }
            })
            isActive = true
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null) {
            MediaButtonReceiver.handleIntent(mediaSession, intent)
        }
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> togglePlayPause()
            ACTION_NEXT -> playNext()
            ACTION_PREV -> playPrev()
            ACTION_STOP -> stopPlaybackAndNotification()
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (::player.isInitialized && player.isPlaying) {
            startForegroundSafe()
        }
    }

    private fun stopPlaybackAndNotification() {
        if (::player.isInitialized) {
            player.pause()
        }
        releaseWakeLockSafe()
        stopForeground(STOP_FOREGROUND_REMOVE)
        updateMediaSessionPlaybackState()
        emitState()
    }

    fun playTrackWithQueue(trackJson: String, queueJson: String, index: Int) {
        try {
            val arr = JSONArray(queueJson)
            val newQueue = mutableListOf<JSONObject>()
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { newQueue.add(it) }
            }
            if (newQueue.isNotEmpty()) {
                queue = newQueue
                currentIndex = index.coerceIn(0, queue.lastIndex)
                playByIndex(currentIndex)
            } else {
                val single = JSONObject(trackJson)
                queue = mutableListOf(single)
                currentIndex = 0
                playByIndex(0)
            }
        } catch (_: Exception) {
        }
    }

    private fun playByIndex(index: Int) {
        if (queue.isEmpty() || index !in queue.indices) return
        currentIndex = index
        val track = queue[index]
        currentTrack = track
        usedFallback = false
        isResolving = true
        updateMediaSessionMetadata()
        updateMediaSessionPlaybackState()
        emitState()
        startForegroundSafe()
        loadArtworkAsync(track.optString("cover").ifEmpty { track.optString("coverSmall") })

        resolveJob?.cancel()
        resolveJob = serviceScope.launch {
            val customApi = authStorage.getSettings().optString("customApiUrl")
            val resolvedUrl = withContext(Dispatchers.IO) {
                MusicApiEngine.resolveFullStream(
                    title = track.optString("title"),
                    artist = track.optString("artist"),
                    directStream = track.optString("directStream"),
                    fallbackUrl = track.optString("fallbackUrl"),
                    customApiUrl = customApi
                )
            }
            isResolving = false
            if (resolvedUrl.startsWith("http")) {
                if (resolvedUrl == track.optString("fallbackUrl")) {
                    usedFallback = true
                }
                playUrlInternal(resolvedUrl)
            } else {
                updateMediaSessionPlaybackState()
                emitState()
            }
        }
    }

    private fun loadArtworkAsync(url: String) {
        if (url.isEmpty() || url == currentArtworkUrl) return
        currentArtworkUrl = url
        artworkJob?.cancel()
        artworkJob = serviceScope.launch(Dispatchers.IO) {
            val bmp = try {
                val req = Request.Builder().url(url).build()
                artworkClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) null else resp.body?.byteStream()?.let { BitmapFactory.decodeStream(it) }
                }
            } catch (_: Exception) {
                null
            }
            if (bmp != null) {
                withContext(Dispatchers.Main) {
                    currentArtwork = bmp
                    updateMediaSessionMetadata()
                    updateNotification()
                }
            }
        }
    }

    private fun playUrlInternal(url: String) {
        player.stop()
        player.setMediaItem(MediaItem.fromUri(url))
        player.playbackParameters = PlaybackParameters(playbackSpeed)
        player.prepare()
        player.playWhenReady = true
        acquireWakeLockSafe()
        startForegroundSafe()
        updateMediaSessionMetadata()
        updateMediaSessionPlaybackState()
        mainHandler.removeCallbacks(progressRunnable)
        mainHandler.post(progressRunnable)
    }

    fun togglePlayPause() {
        if (!::player.isInitialized) return
        if (player.isPlaying) {
            player.pause()
        } else if (player.mediaItemCount > 0) {
            player.play()
        } else if (currentTrack != null && currentIndex in queue.indices) {
            playByIndex(currentIndex)
        }
        updateMediaSessionPlaybackState()
        updateNotification()
        emitState()
    }

    fun seekTo(ms: Long) {
        if (!::player.isInitialized) return
        player.seekTo(ms.coerceAtLeast(0L))
        updateMediaSessionPlaybackState()
        emitState()
    }

    fun playNext() {
        if (queue.isEmpty()) return
        val nextIndex = if (shuffleEnabled && queue.size > 1) {
            var candidate = Random.nextInt(queue.size)
            if (candidate == currentIndex) candidate = (currentIndex + 1) % queue.size
            candidate
        } else {
            (currentIndex + 1) % queue.size
        }
        playByIndex(nextIndex)
    }

    fun playPrev() {
        if (queue.isEmpty()) return
        if (::player.isInitialized && player.currentPosition > 3500L) {
            player.seekTo(0L)
            updateMediaSessionPlaybackState()
            emitState()
            return
        }
        val prevIndex = if (currentIndex - 1 < 0) queue.lastIndex else currentIndex - 1
        playByIndex(prevIndex)
    }

    fun setShuffle(enabled: Boolean) {
        shuffleEnabled = enabled
        emitState()
    }

    fun setRepeatMode(mode: Int) {
        repeatModeState = mode.coerceIn(0, 2)
        emitState()
    }

    fun setPlaybackSpeed(speed: Float) {
        playbackSpeed = speed.coerceIn(0.75f, 1.5f)
        if (::player.isInitialized) {
            player.playbackParameters = PlaybackParameters(playbackSpeed)
        }
        updateMediaSessionPlaybackState()
        emitState()
    }

    fun setSleepTimerMinutes(minutes: Int) {
        sleepEndTimeMs = if (minutes > 0) {
            System.currentTimeMillis() + minutes * 60_000L
        } else {
            0L
        }
        emitState()
    }

    fun applyEqualizerPreset(preset: String) {
        eqPreset = preset
        try {
            if (!::player.isInitialized) return
            val sessionId = player.audioSessionId
            if (sessionId == C.AUDIO_SESSION_ID_UNSET || sessionId <= 0) return

            if (equalizer == null) {
                equalizer = Equalizer(0, sessionId)
            }
            val eq = equalizer ?: return
            eq.enabled = preset != "normal"
            val bands = eq.numberOfBands.toInt()
            if (bands <= 0) return
            val range = eq.bandLevelRange
            val minLvl = range[0].toInt()
            val maxLvl = range[1].toInt()

            val curve: List<Float> = when (preset) {
                "bass" -> listOf(0.85f, 0.55f, 0.05f, 0.15f, 0.25f)
                "rock" -> listOf(0.55f, 0.2f, -0.15f, 0.35f, 0.65f)
                "vocal" -> listOf(-0.2f, 0.15f, 0.65f, 0.55f, 0.15f)
                "pop" -> listOf(0.25f, 0.45f, 0.25f, 0.4f, 0.35f)
                "night" -> listOf(0.5f, 0.3f, 0.1f, -0.15f, -0.25f)
                else -> listOf(0f, 0f, 0f, 0f, 0f)
            }

            for (b in 0 until bands) {
                val factor = curve[b.coerceAtMost(curve.lastIndex)]
                val target = if (factor >= 0f) (maxLvl * factor).toInt() else (minLvl * (-factor)).toInt()
                eq.setBandLevel(b.toShort(), target.coerceIn(minLvl, maxLvl).toShort())
            }
        } catch (_: Exception) {
        }
        emitState()
    }

    private fun handleTrackEnded() {
        when (repeatModeState) {
            2 -> {
                player.seekTo(0L)
                player.play()
            }
            1 -> playNext()
            else -> {
                if (currentIndex + 1 < queue.size) {
                    playNext()
                }
            }
        }
    }

    private fun updateMediaSessionMetadata() {
        val track = currentTrack ?: return
        val dur = if (::player.isInitialized && player.duration > 0) {
            player.duration
        } else {
            track.optInt("durationSec", 180) * 1000L
        }
        val builder = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, track.optString("title", "NekoMusic"))
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, track.optString("artist", "NekoMusic"))
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, track.optString("album", "NekoMusic Hi-Fi"))
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, dur)

        currentArtwork?.let {
            builder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, it)
        }
        mediaSession.setMetadata(builder.build())
    }

    private fun updateMediaSessionPlaybackState() {
        val pos = if (::player.isInitialized) player.currentPosition.coerceAtLeast(0L) else 0L
        val stateCode = when {
            isResolving -> PlaybackStateCompat.STATE_BUFFERING
            ::player.isInitialized && player.isPlaying -> PlaybackStateCompat.STATE_PLAYING
            ::player.isInitialized && player.playbackState == Player.STATE_BUFFERING -> PlaybackStateCompat.STATE_BUFFERING
            else -> PlaybackStateCompat.STATE_PAUSED
        }
        val actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_SEEK_TO or
            PlaybackStateCompat.ACTION_STOP

        val playbackState = PlaybackStateCompat.Builder()
            .setActions(actions)
            .setState(stateCode, pos, if (stateCode == PlaybackStateCompat.STATE_PLAYING) playbackSpeed else 0f)
            .build()
        mediaSession.setPlaybackState(playbackState)
    }

    fun getCurrentState(): JSONObject {
        val pos = if (::player.isInitialized) player.currentPosition.coerceAtLeast(0L) else 0L
        val dur = if (::player.isInitialized && player.duration > 0) {
            player.duration
        } else {
            (currentTrack?.optInt("durationSec", 0) ?: 0) * 1000L
        }
        val playing = ::player.isInitialized && player.isPlaying
        val buffering = isResolving || (::player.isInitialized && player.playbackState == Player.STATE_BUFFERING)
        val sleepLeftMin = if (sleepEndTimeMs > System.currentTimeMillis()) {
            ((sleepEndTimeMs - System.currentTimeMillis() + 59_999L) / 60_000L).toInt()
        } else {
            0
        }

        return JSONObject()
            .put("isPlaying", playing)
            .put("isBuffering", buffering)
            .put("positionMs", pos)
            .put("durationMs", dur)
            .put("index", currentIndex)
            .put("queueSize", queue.size)
            .put("shuffle", shuffleEnabled)
            .put("repeatMode", repeatModeState)
            .put("speed", playbackSpeed.toDouble())
            .put("eqPreset", eqPreset)
            .put("sleepMinutesLeft", sleepLeftMin)
            .put("track", currentTrack ?: JSONObject.NULL)
    }

    private fun emitState() {
        onStateChanged?.invoke(getCurrentState())
    }

    private fun acquireWakeLockSafe() {
        try {
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(4 * 60 * 60 * 1000L)
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLockSafe() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "NekoMusic Reproducción en Segundo Plano",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Controles multimedia de NekoMusic en barra de notificaciones y pantalla de bloqueo"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val track = currentTrack
        val title = track?.optString("title") ?: "NekoMusic"
        val artist = track?.optString("artist") ?: "José Elber • @xrljosedv"
        val album = track?.optString("album") ?: "NekoMusic Hi-Fi"
        val playing = ::player.isInitialized && player.isPlaying

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val prevPending = serviceActionPending(ACTION_PREV, 1)
        val playPausePending = serviceActionPending(ACTION_PLAY_PAUSE, 2)
        val nextPending = serviceActionPending(ACTION_NEXT, 3)
        val stopPending = serviceActionPending(ACTION_STOP, 4)

        val mediaStyle = MediaNotificationCompat.MediaStyle()
            .setMediaSession(mediaSession.sessionToken)
            .setShowActionsInCompactView(0, 1, 2)

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_music_note)
            .setContentTitle(title)
            .setContentText(artist)
            .setSubText(album)
            .setContentIntent(openPending)
            .setDeleteIntent(stopPending)
            .setOngoing(playing)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setStyle(mediaStyle)
            .addAction(android.R.drawable.ic_media_previous, "Anterior", prevPending)
            .addAction(
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (playing) "Pausar" else "Reproducir",
                playPausePending
            )
            .addAction(android.R.drawable.ic_media_next, "Siguiente", nextPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cerrar", stopPending)

        currentArtwork?.let { builder.setLargeIcon(it) }
        return builder.build()
    }

    private fun serviceActionPending(action: String, reqCode: Int): PendingIntent {
        val intent = Intent(this, MusicPlayerService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this, reqCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun startForegroundSafe() {
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {
        }
    }

    private fun updateNotification() {
        if (currentTrack == null) return
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIFICATION_ID, buildNotification())
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(progressRunnable)
        resolveJob?.cancel()
        artworkJob?.cancel()
        serviceScope.cancel()
        releaseWakeLockSafe()
        try { equalizer?.release() } catch (_: Exception) {}
        equalizer = null
        if (::mediaSession.isInitialized) {
            mediaSession.isActive = false
            mediaSession.release()
        }
        if (::player.isInitialized) {
            player.release()
        }
        super.onDestroy()
    }
}
