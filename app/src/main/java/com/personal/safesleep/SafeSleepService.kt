package com.personal.safesleep

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.*
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.view.KeyEvent
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

class SafeSleepService : Service() {

    companion object {
        const val ACTION_START = "ACTION_START"
        const val ACTION_RESUME = "ACTION_RESUME"
        const val ACTION_STOP = "ACTION_STOP"
        const val ACTION_TEST_ALERT = "ACTION_TEST_ALERT"

        const val EXTRA_URI = "EXTRA_URI"
        const val PREFS = "safesleep_prefs"
        const val THRESHOLD = "threshold_db"
        const val DURATION = "duration_sec"

        const val AUTO_ALERTS = "automatic_alerts"
        const val DEFAULT_AUTO_ALERTS = true

        const val CHANNEL_SERVICE = "safesleep_service"
        const val CHANNEL_ALERT = "safesleep_emergency_alert"

        val outputPaused = MutableStateFlow(false)
        val isRunning = MutableStateFlow(false)
        val currentDb = MutableStateFlow(-90f)
        val phase = MutableStateFlow(PlaybackPhase.NORMAL)
    }

    private var mediaSession: MediaSession? = null
    private var player: ExoPlayer? = null
    private var audioRecord: AudioRecord? = null
    private val serviceScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private var monitorJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val uriStr = intent.getStringExtra(EXTRA_URI)
                if (uriStr != null) {
                    startGuard(Uri.parse(uriStr))
                }
            }
            ACTION_RESUME -> if (outputPaused.value) player?.play()
            ACTION_STOP -> stopGuard()
            ACTION_TEST_ALERT -> fireZeppAlert("Test Alert: Zepp watch connection verified!")
        }
        return START_NOT_STICKY
    }

    private fun startGuard(audioUri: Uri) {
        phase.value = PlaybackPhase.NORMAL
        isRunning.value = true

        val notification = buildServiceNotification("Monitoring room noise")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                101,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(101, notification)
        }

        if (mediaSession == null) createMediaSession()

        // 1. Start Gapless White Noise Playback (preserves Bluetooth A2DP stereo)
        player?.release()
        outputPaused.value = false
        player = ExoPlayer.Builder(this).setHandleAudioBecomingNoisy(true).build().apply {
            addListener(object : Player.Listener {
                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    outputPaused.value = !playWhenReady
                    updatePlaybackState(playWhenReady)
                    val status = if (playWhenReady) "Monitoring room noise"
                        else "Audio paused — monitoring continues."
                    getSystemService(NotificationManager::class.java)
                        .notify(101, buildServiceNotification(status))
                }
            })
            setMediaItem(MediaItem.fromUri(audioUri))
            repeatMode = Player.REPEAT_MODE_ONE
            prepare()
            play()
        }

        watchOutput()

        // 2. Start Pixel Built-In Microphone Listener
        startMicMonitoring()
    }

    private fun createMediaSession() {
        mediaSession = MediaSession(this, "SafeSleep").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onSkipToNext() {
                    player?.let { it.playWhenReady = !it.playWhenReady }
                }

                override fun onPlay() { player?.play() }
                override fun onPause() { player?.pause() }

                @Suppress("DEPRECATION")
                override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                    val key = mediaButtonIntent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)
                    if (key?.keyCode != KeyEvent.KEYCODE_MEDIA_NEXT) {
                        return super.onMediaButtonEvent(mediaButtonIntent)
                    }
                    // Consume key-up and repeats so a held button toggles only once.
                    if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) onSkipToNext()
                    return true
                }
            })
            isActive = true
        }
    }

    private fun updatePlaybackState(playing: Boolean) {
        val state = if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        mediaSession?.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE)
            .setState(state, PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (playing) 1f else 0f)
            .build())
    }

    @SuppressLint("MissingPermission")
    private fun startMicMonitoring() {
        monitorJob?.cancel()
        audioRecord?.release()

        val sampleRate = 16000
        val bufferSize = max(
            AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT),
            2048
        )

        audioRecord = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize
        )

        // Lock strictly to Pixel 9a's internal bottom mic (ignores Bluetooth headset mic)
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val builtInMic = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
        if (builtInMic != null) {
            audioRecord?.setPreferredDevice(builtInMic)
        }

        val recorder = requireNotNull(audioRecord)
        recorder.startRecording()

        monitorJob = serviceScope.launch {
            val buffer = ShortArray(1024)
            val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
            val detector = NoiseDetector(sampleRate)

            while (isActive && isRunning.value) {
                val readCount = recorder.read(buffer, 0, buffer.size)
                ensureActive()
                if (readCount > 0) {
                    var sumSquares = 0.0
                    for (i in 0 until readCount) {
                        val sample = buffer[i].toDouble()
                        sumSquares += sample * sample
                    }
                    val rms = sqrt(sumSquares / readCount)
                    val db = if (rms > 1.0) (20.0 * log10(rms / 32767.0)).toFloat() else -90f
                    currentDb.value = db

                    val threshold = prefs.getFloat(THRESHOLD, -25f)
                    val duration = prefs.getFloat(DURATION, 1.5f)
                    val previous = detector.phase
                    val alert = detector.update(db, readCount, threshold, duration)
                    if (previous != detector.phase || previous == PlaybackPhase.FADING_IN ||
                        previous == PlaybackPhase.FADING_OUT) {
                        withContext(Dispatchers.Main) {
                            player?.volume = detector.volume
                            phase.value = detector.phase
                            if (alert && prefs.getBoolean(AUTO_ALERTS, DEFAULT_AUTO_ALERTS)) {
                                fireZeppAlert("Loud noise detected (${db.toInt()} dBFS). Fading white noise.")
                            }
                        }
                    }
                }
            }
        }
    }

    private var stopWatching: (() -> Unit)? = null

    private fun watchOutput() {
        stopWatching?.invoke()
        val audio = getSystemService(AudioManager::class.java)
        val router = getSystemService(MediaRouter::class.java)
        val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()

        fun outputs(): Set<Int> = if (Build.VERSION.SDK_INT >= 33) {
            audio.getAudioDevicesForAttributes(media).map { it.id }.toSet()
        } else {
            audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.id }.toSet()
        }

        var previous = outputs()
        fun checkOutput() {
            val current = outputs()
            if (current != previous) player?.pause()
            previous = current
        }

        val devices = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<AudioDeviceInfo>) = checkOutput()
            override fun onAudioDevicesRemoved(removed: Array<AudioDeviceInfo>) = checkOutput()
        }
        // A user can switch between devices that are already connected.
        val routes = object : MediaRouter.SimpleCallback() {
            override fun onRouteSelected(router: MediaRouter, type: Int, info: MediaRouter.RouteInfo) {
                previous = outputs()
                player?.pause()
            }

            override fun onRouteChanged(router: MediaRouter, info: MediaRouter.RouteInfo) = checkOutput()
        }
        audio.registerAudioDeviceCallback(devices, null)
        router.addCallback(MediaRouter.ROUTE_TYPE_LIVE_AUDIO, routes)
        stopWatching = {
            audio.unregisterAudioDeviceCallback(devices)
            router.removeCallback(routes)
        }
    }

    private fun stopGuard() {
        stopWatching?.invoke()
        stopWatching = null
        outputPaused.value = false
        phase.value = PlaybackPhase.NORMAL
        isRunning.value = false
        currentDb.value = -90f
        monitorJob?.cancel()

        mediaSession?.release()
        mediaSession = null
        player?.stop()
        player?.release()
        player = null

        try {
            audioRecord?.stop()
            audioRecord?.release()
        } catch (_: Exception) {}
        audioRecord = null

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun fireZeppAlert(message: String) {
        val openAppIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )

        val alertNotification = NotificationCompat.Builder(this, CHANNEL_ALERT)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("SafeSleep Emergency Alert")
            .setContentText(message)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setContentIntent(openAppIntent)
            .setAutoCancel(true)
            .build()

        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(202, alertNotification)
    }

    private fun buildServiceNotification(text: String): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_SERVICE)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("SafeSleep Guard Active")
            .setContentText(text)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .build()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val serviceChannel = NotificationChannel(
                CHANNEL_SERVICE,
                "Background Sleep Guard",
                NotificationManager.IMPORTANCE_LOW
            )
            val alertChannel = NotificationChannel(
                CHANNEL_ALERT,
                "Emergency Sound Alerts (Zepp)",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                enableVibration(true)
                setBypassDnd(true)
            }
            manager.createNotificationChannel(serviceChannel)
            manager.createNotificationChannel(alertChannel)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopGuard()
        serviceScope.cancel()
        super.onDestroy()
    }
}

