package com.example.subplayer

import android.app.Activity
import android.content.*
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.widget.*
import androidx.media3.ui.PlayerView

class MainActivity : Activity() {
    private var service: MediaOverlayService? = null
    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("s", MODE_PRIVATE) }
    private val video by lazy { findViewById<PlayerView>(R.id.video) }
    private var seeking = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = (binder as MediaOverlayService.LocalBinder).service
            video.player = service?.player
        }
        override fun onServiceDisconnected(name: ComponentName?) { service = null }
    }

    private val ticker = object : Runnable {
        override fun run() {
            service?.let { s ->
                val d = s.player.duration.coerceAtLeast(0)
                val p = s.player.currentPosition
                val bar = findViewById<SeekBar>(R.id.seek)
                bar.max = d.toInt()
                if (!seeking) bar.progress = p.toInt()
                findViewById<TextView>(R.id.time).text = "${fmt(p)} / ${fmt(d)}"
                findViewById<TextView>(R.id.status).text = "Subtitle lines: ${s.subtitleCount}"
                findViewById<Button>(R.id.overlay).text =
                    if (s.overlayOn) "Turn Overlay Off" else "Turn Overlay On"
            }
            handler.postDelayed(this, 300)
        }
    }

    private fun fmt(ms: Long) = "%d:%02d:%02d".format(ms / 3600000, ms / 60000 % 60, ms / 1000 % 60)

    private fun send(action: String, uri: Uri? = null) = startForegroundService(
        Intent(this, MediaOverlayService::class.java).setAction(action).setData(uri))

    private fun pick(code: Int) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        if (code == 1) i.putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("video/*", "audio/*"))
        startActivityForResult(i, code)
    }

    private fun slider(id: Int, key: String, def: Int) {
        val bar = findViewById<SeekBar>(id)
        bar.progress = prefs.getInt(key, def)
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, v: Int, user: Boolean) {
                if (!user) return
                prefs.edit().putInt(key, v).apply()
                service?.applySettings()
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(R.layout.activity_main)
        video.useController = false
        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 0)
        findViewById<Button>(R.id.pickMedia).setOnClickListener { pick(1) }
        findViewById<Button>(R.id.pickSub).setOnClickListener { pick(2) }
        findViewById<Button>(R.id.play).setOnClickListener { send("TOGGLE") }
        findViewById<Button>(R.id.overlay).setOnClickListener {
            if (Settings.canDrawOverlays(this)) send("OVERLAY") else {
                Toast.makeText(this, "Enable \"Display over other apps\", then try again", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
        }
        val mode = findViewById<RadioGroup>(R.id.mode)
        mode.check(if (prefs.getBoolean("floating", true)) R.id.floating else R.id.movie)
        mode.setOnCheckedChangeListener { _, id ->
            prefs.edit().putBoolean("floating", id == R.id.floating).apply()
            service?.applySettings()
        }
        slider(R.id.alpha, "alpha", 60)
        slider(R.id.font, "font", 8)
        slider(R.id.offset, "offset", 40)
        findViewById<SeekBar>(R.id.seek).setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, v: Int, user: Boolean) {}
            override fun onStartTrackingTouch(s: SeekBar) { seeking = true }
            override fun onStopTrackingTouch(s: SeekBar) {
                service?.player?.seekTo(s.progress.toLong())
                seeking = false
            }
        })
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (resultCode == RESULT_OK) send(if (requestCode == 1) "LOAD" else "SUB", uri)
    }

    override fun onStart() {
        super.onStart()
        bindService(Intent(this, MediaOverlayService::class.java), connection, BIND_AUTO_CREATE)
        handler.post(ticker)
    }

    override fun onStop() {
        handler.removeCallbacks(ticker)
        video.player = null
        unbindService(connection)
        service = null
        super.onStop()
    }
}
