package app.shiori.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.WindowManager
import androidx.core.content.IntentCompat
import app.shiori.LOG_TAG
import app.shiori.MainActivity
import app.shiori.container
import app.shiori.R
import app.shiori.prefs.AppPrefs
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

class CaptureService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var held: Image? = null
    private var callback: MediaProjection.Callback? = null
    private var width = 0
    private var height = 0
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var imageThread: HandlerThread? = null

    /** Records the game's sound while the "Record game audio" setting is on; read by the overlay when it makes a card. */
    val gameAudio by lazy { GameAudio(container.voiceClips) }
    private val prefs: SharedPreferences by lazy { container.prefs }
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == AppPrefs.GAME_AUDIO) syncGameAudio()
    }
    private var microphoneForeground = false

    @Volatile private var state: CaptureState = CaptureState.NoConsent

    val hasProjection: Boolean get() = state !== CaptureState.NoConsent

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Log.i(LOG_TAG, "stop requested")
            stopSelf()
            return START_NOT_STICKY
        }
        // startForeground must come before getMediaProjection.
        if (!enterForeground(audioWanted())) enterForeground(false)
        val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
        val data: Intent? = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_DATA, Intent::class.java) }
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        setUp(code, data)
        return START_NOT_STICKY
    }

    private fun audioWanted(): Boolean =
        prefs.getBoolean(AppPrefs.GAME_AUDIO, false) && checkSelfPermission(RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /**
     * (Re)declares the foreground service with the types it needs now; the microphone type is only declared while game
     * audio records. False when the system refused the type.
     */
    private fun enterForeground(microphone: Boolean): Boolean {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Session", NotificationManager.IMPORTANCE_LOW)
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_sports_esports)
            .setContentTitle("Shiori")
            .setContentText("Session running")
            .setOngoing(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 1,
                    Intent(this, MainActivity::class.java)
                        .putExtra(MainActivity.EXTRA_OPEN_PLAY, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .addAction(
                Notification.Action.Builder(
                    null, "Stop",
                    PendingIntent.getService(
                        this, 0,
                        Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                ).build()
            )
            .build()
        val types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
            (if (microphone) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        return try {
            startForeground(1, n, types)
            microphoneForeground = microphone
            true
        } catch (e: SecurityException) {
            Log.w(LOG_TAG, "foreground type refused", e); false
        } catch (e: IllegalStateException) {
            Log.w(LOG_TAG, "foreground type not allowed now", e); false
        }
    }

    /** Starts or stops the game-audio recorder to match the setting and permission. Main thread. */
    private fun syncGameAudio() {
        val mp = projection ?: return
        val want = audioWanted()
        if (want && !gameAudio.recording) {
            if (!microphoneForeground && !enterForeground(true)) return
            if (!gameAudio.start(mp)) enterForeground(false)
        } else if (!want && gameAudio.recording) {
            gameAudio.stop()
            enterForeground(false)
        }
    }

    private fun setUp(code: Int, data: Intent) {
        release()
        val backlog = container.backlog
        gameAudio.onStopping = backlog::flushAudio
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = mpm.getMediaProjection(code, data)
        if (mp == null) { Log.w(LOG_TAG, "no projection"); stopSelf(); return }
        val dm = resources.displayMetrics
        val bounds = getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        width = bounds.width()
        height = bounds.height()
        val cb = object : MediaProjection.Callback() {
            override fun onStop() {
                Log.i(LOG_TAG, "projection stopped")
                main.post {
                    state = state.next(CaptureEvent.ProjectionStopped)
                    release()
                    stopSelf()
                }
            }
        }
        callback = cb
        mp.registerCallback(cb, main)
        val r = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        val thread = HandlerThread("shiori-capture").also { it.start() }
        imageThread = thread
        r.setOnImageAvailableListener({ onImage(it) }, Handler(thread.looper))
        // No surface between presses: the display costs nothing until captureFrame attaches the reader.
        display = mp.createVirtualDisplay(
            "shiori", width, height, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, null, null, null
        )
        projection = mp
        reader = r
        instance = this
        state = state.next(CaptureEvent.ConsentGranted)
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        syncGameAudio()
        Log.i(LOG_TAG, "capture ready ${width}x$height")
        listener?.onSessionStarted()
    }

    private fun release() {
        val wasRunning = projection != null
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        gameAudio.stop()
        display?.release(); display = null
        synchronized(lock) { held?.close(); held = null }
        reader?.close(); reader = null
        imageThread?.quitSafely(); imageThread = null
        callback?.let { projection?.unregisterCallback(it) }; callback = null
        projection?.stop(); projection = null
        state = CaptureState.NoConsent
        if (instance === this) instance = null
        if (wasRunning) {
            application.container.translation.clearContext()
            listener?.onSessionStopped()
        }
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    // Capture thread: keeps only the newest Image open, without copying pixels.
    private fun onImage(r: ImageReader) {
        val img = try {
            r.acquireLatestImage()
        } catch (e: Exception) {
            Log.w(LOG_TAG, "acquiring the latest frame failed", e)
            null
        } ?: return
        synchronized(lock) {
            held?.close()
            held = img
        }
    }

    private fun hasHeld(): Boolean = synchronized(lock) { held != null }

    /** Closes any queued images so the next one is fresh. */
    private fun drain() {
        synchronized(lock) { held?.close(); held = null }
        val r = reader ?: return
        try {
            while (true) { r.acquireLatestImage()?.close() ?: break }
        } catch (e: Exception) { /* nothing queued */ }
    }

    private fun copyHeld(): Bitmap? = synchronized(lock) {
        val img = held ?: return null
        val plane = img.planes[0]
        val padded = plane.rowStride / plane.pixelStride
        val full = Bitmap.createBitmap(padded, height, Bitmap.Config.ARGB_8888)
        full.copyPixelsFromBuffer(plane.buffer.duplicate().apply { rewind() })
        if (padded == width) full
        else Bitmap.createBitmap(full, 0, 0, width, height).also { full.recycle() }
    }

    /** A fresh frame at full display resolution, or null on no consent, a capture already running, or timeout. */
    suspend fun captureFrame(): Bitmap? {
        synchronized(lock) {
            if (state !== CaptureState.Ready) return null
            state = state.next(CaptureEvent.CaptureRequested)
        }
        val t0 = System.nanoTime()
        try {
            val d = display
            val r = reader
            if (d == null || r == null) return null
            drain()
            d.surface = r.surface
            val got = try {
                withTimeoutOrNull(FRAME_TIMEOUT_MS) {
                    while (!hasHeld()) delay(10)
                    true
                } ?: false
            } finally {
                try { d.surface = null } catch (e: Exception) { Log.w(LOG_TAG, "detach failed", e) }
            }
            val bmp = if (got) copyHeld() else null
            synchronized(lock) { held?.close(); held = null }
            val ms = (System.nanoTime() - t0) / 1_000_000
            Log.i(LOG_TAG, "frame ${bmp?.let { "${it.width}x${it.height}" } ?: "timeout"} in $ms ms")
            return bmp
        } finally {
            synchronized(lock) {
                if (state === CaptureState.Capturing) state = state.next(CaptureEvent.FrameDelivered)
            }
        }
    }

    companion object {
        private const val CHANNEL = "session"
        private const val FRAME_TIMEOUT_MS = 500L
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"

        const val ACTION_STOP = "app.shiori.STOP"
        private const val RECORD_AUDIO = "android.permission.RECORD_AUDIO"

        @Volatile var instance: CaptureService? = null

        /** Told when the capture session becomes ready and when it ends (set by the accessibility service). */
        @Volatile var listener: Listener? = null

        interface Listener {
            fun onSessionStarted()
            fun onSessionStopped()
        }

        /** Ends the session: projection, foreground service and notification. */
        fun stop(context: Context) {
            context.stopService(Intent(context, CaptureService::class.java))
        }

        fun start(context: Context, resultCode: Int, data: Intent) {
            context.startForegroundService(
                Intent(context, CaptureService::class.java)
                    .putExtra(EXTRA_CODE, resultCode)
                    .putExtra(EXTRA_DATA, data)
            )
        }
    }
}
