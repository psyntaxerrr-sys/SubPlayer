package com.example.subplayer

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.*
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer

class MediaOverlayService : Service() {
    inner class LocalBinder : Binder() { val service get() = this@MediaOverlayService }

    lateinit var player: ExoPlayer
        private set
    var overlayOn = false
        private set
    var subtitleCount = 0
        private set
    private var cues = emptyList<Cue>()
    private var view: View? = null
    private lateinit var lp: WindowManager.LayoutParams
    private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private val prefs by lazy { getSharedPreferences("s", MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())
    private val floating get() = prefs.getBoolean("floating", true)

    private val ticker = object : Runnable {
        override fun run() {
            view?.findViewById<TextView>(R.id.text)?.let {
                var s = SubtitleParser.textAt(cues, player.currentPosition)
                if (cues.isEmpty() && floating) s = "Subtitles"
                if (it.text.toString() != s) it.text = s
            }
            handler.postDelayed(this, 100)
        }
    }

    override fun onBind(intent: Intent?): IBinder = LocalBinder()

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("play", "Playback", NotificationManager.IMPORTANCE_LOW))
        player = ExoPlayer.Builder(this).build()
        player.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        player.setHandleAudioBecomingNoisy(true)
        player.setWakeMode(C.WAKE_MODE_LOCAL)
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                getSystemService(NotificationManager::class.java).notify(1, notification())
            }
            override fun onPlayerError(error: PlaybackException) = toast("Cannot play this file")
        })
        handler.post(ticker)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(1, notification())
        when (intent?.action) {
            "LOAD" -> intent.data?.let {
                player.setMediaItem(MediaItem.fromUri(it))
                player.prepare()
                player.play()
            }
            "SUB" -> intent.data?.let { loadSubtitle(it) }
            "TOGGLE" -> toggle()
            "BACK" -> player.seekTo(maxOf(0, player.currentPosition - 10000))
            "FWD" -> player.seekTo(player.currentPosition + 10000)
            "OVERLAY" -> if (overlayOn) hideOverlay() else showOverlay()
            "CLOSE" -> {
                player.stop()
                player.clearMediaItems()
                hideOverlay()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun toggle() {
        if (player.isPlaying) player.pause() else {
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
        }
    }

    private fun loadSubtitle(uri: Uri) {
        cues = try {
            SubtitleParser.parse(contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() })
        } catch (e: Exception) { emptyList() }
        subtitleCount = cues.size
        toast(if (cues.isEmpty()) "No subtitles found in file" else "Loaded ${cues.size} lines")
    }

    private fun action(name: String, code: Int) = PendingIntent.getService(this, code,
        Intent(this, javaClass).setAction(name), PendingIntent.FLAG_IMMUTABLE)

    private fun notification(): Notification {
        fun a(icon: Int, title: String, name: String, code: Int) = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, icon), title, action(name, code)).build()
        val playing = player.isPlaying
        return Notification.Builder(this, "play")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("SubPlayer")
            .setContentText(if (playing) "Playing" else "Paused")
            .setContentIntent(PendingIntent.getActivity(this, 0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE))
            .setOnlyAlertOnce(true)
            .addAction(a(android.R.drawable.ic_media_rew, "-10s", "BACK", 1))
            .addAction(a(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (playing) "Pause" else "Play", "TOGGLE", 2))
            .addAction(a(android.R.drawable.ic_media_ff, "+10s", "FWD", 3))
            .addAction(a(android.R.drawable.ic_menu_close_clear_cancel, "Close", "CLOSE", 4))
            .setStyle(Notification.MediaStyle().setShowActionsInCompactView(0, 1, 3))
            .build()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun showOverlay() {
        if (!Settings.canDrawOverlays(this)) return toast("Overlay permission needed")
        val v = LayoutInflater.from(this).inflate(R.layout.overlay_subtitle, null)
        lp = WindowManager.LayoutParams(-2, -2,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, 0, PixelFormat.TRANSLUCENT)
        view = v
        configure()
        wm.addView(v, lp)
        overlayOn = true
        var x = 0; var y = 0; var w = 0; var h = 0
        var downX = 0f; var downY = 0f
        fun drag(target: View, resize: Boolean) = target.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x = lp.x; y = lp.y; w = lp.width; h = lp.height
                    downX = e.rawX; downY = e.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - downX).toInt()
                    val dy = (e.rawY - downY).toInt()
                    if (resize) { lp.width = w + dx; lp.height = h + dy }
                    else { lp.x = x + dx; lp.y = y + dy }
                    clamp()
                    wm.updateViewLayout(v, lp)
                }
                MotionEvent.ACTION_UP -> prefs.edit().putInt("x", lp.x).putInt("y", lp.y)
                    .putInt("w", lp.width).putInt("h", lp.height).apply()
            }
            true
        }
        drag(v, false)
        drag(v.findViewById(R.id.handle), true)
    }

    private fun clamp() {
        val m = resources.displayMetrics
        lp.width = lp.width.coerceIn(dp(120), m.widthPixels)
        lp.height = lp.height.coerceIn(dp(48), m.heightPixels / 2)
        lp.x = lp.x.coerceIn(0, m.widthPixels - lp.width)
        lp.y = lp.y.coerceIn(0, maxOf(0, m.heightPixels - lp.height))
    }

    private fun configure() {
        val v = view ?: return
        val text = v.findViewById<TextView>(R.id.text)
        text.textSize = (prefs.getInt("font", 8) + 12).toFloat()
        v.findViewById<View>(R.id.handle).visibility = if (floating) View.VISIBLE else View.GONE
        val base = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (floating) {
            lp.flags = base
            lp.alpha = 1f
            lp.gravity = Gravity.TOP or Gravity.START
            lp.width = prefs.getInt("w", dp(300))
            lp.height = prefs.getInt("h", dp(100))
            lp.x = prefs.getInt("x", dp(20))
            lp.y = prefs.getInt("y", dp(100))
            v.setBackgroundColor(Color.argb(prefs.getInt("alpha", 60) * 255 / 100, 0, 0, 0))
            clamp()
        } else {
            lp.flags = base or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            // Android 12+ blocks touches passing through overlays more opaque than 0.8
            lp.alpha = 0.8f
            lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            lp.width = -1
            lp.height = -2
            lp.x = 0
            lp.y = minOf(dp(prefs.getInt("offset", 40)), resources.displayMetrics.heightPixels - dp(100))
            v.setBackgroundColor(Color.TRANSPARENT)
        }
    }

    fun applySettings() {
        val v = view ?: return
        configure()
        wm.updateViewLayout(v, lp)
    }

    private fun hideOverlay() {
        view?.let { wm.removeView(it) }
        view = null
        overlayOn = false
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        handler.post { applySettings() }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        hideOverlay()
        player.release()
        super.onDestroy()
    }
}
