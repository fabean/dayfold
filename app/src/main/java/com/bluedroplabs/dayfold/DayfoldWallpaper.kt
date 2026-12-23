package com.bluedroplabs.dayfold

import android.content.*
import android.graphics.*
import android.os.Build
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import kotlinx.coroutines.*
import java.io.File

// Bound bitmap memory even for unusually large previews on self-hosted servers.
fun decodePhoto(file: File, width: Int, height: Int): Bitmap? {
    val opt = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, opt)
    if (opt.outWidth <= 0 || opt.outHeight <= 0) return null
    opt.inSampleSize = 1
    var w = opt.outWidth
    var h = opt.outHeight
    while ((w > width * 2 && h > height * 2) || w.toLong() * h > 10_000_000) {
        opt.inSampleSize *= 2
        w /= 2
        h /= 2
    }
    opt.inJustDecodeBounds = false
    return BitmapFactory.decodeFile(file.path, opt)
}

class DayfoldWallpaper : WallpaperService() {
    private val library by lazy { Library(this) }
    private var active = 0
    private val unlock = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_USER_PRESENT && active > 0 && library.read().unlock)
                library.advance()
        }
    }

    override fun onCreateEngine(): Engine = Slides()

    private inner class Slides : Engine(), SharedPreferences.OnSharedPreferenceChangeListener {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private var drawing: Job? = null
        private var timer: Job? = null
        private var ready = false
        private var preview = false
        private var rendered: String? = null

        override fun onCreate(holder: SurfaceHolder) {
            super.onCreate(holder)
            preview = isPreview
            // System previews and additional displays must never advance the album twice.
            if (!preview && active++ == 0) {
                // The protected USER_PRESENT event can come from the separate System UI UID.
                val filter = IntentFilter(Intent.ACTION_USER_PRESENT)
                if (Build.VERSION.SDK_INT >= 33) registerReceiver(unlock, filter, RECEIVER_EXPORTED)
                else registerReceiver(unlock, filter)
            }
            library.prefs.registerOnSharedPreferenceChangeListener(this)
        }

        override fun onDestroy() {
            scope.cancel()
            library.prefs.unregisterOnSharedPreferenceChangeListener(this)
            if (!preview && --active == 0) unregisterReceiver(unlock)
            super.onDestroy()
        }

        override fun onSharedPreferenceChanged(prefs: SharedPreferences, key: String?) {
            refresh()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            if (visible) refresh() else timer?.cancel()
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            ready = true
            rendered = null
            refresh()
        }

        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder) {
            rendered = null
            refresh()
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            ready = false
            drawing?.cancel()
            timer?.cancel()
            rendered = null
        }

        private fun refresh() {
            timer?.cancel()
            if (!ready) return
            val state = library.read()
            if (isVisible && !preview && state.timer && state.files.size > 1) {
                timer = scope.launch {
                    val due = state.changed + state.period - System.currentTimeMillis()
                    delay(if (due > state.period) 1L else due.coerceAtLeast(1L))
                    library.advance(timed = true)
                    if (isActive) refresh()
                }
            }
            if (!isVisible && rendered != null && state.current != null) return
            val path = state.current.orEmpty()
            if (path == rendered) return
            drawing?.cancel()
            val frame = surfaceHolder.surfaceFrame
            val width = frame.width()
            val height = frame.height()
            drawing = scope.launch {
                val bitmap = if (path.isEmpty()) null else withContext(Dispatchers.IO) {
                    decodePhoto(File(library.folder, path), width, height)
                }
                if (!ready || !surfaceHolder.surface.isValid) return@launch
                val canvas = surfaceHolder.lockCanvas() ?: return@launch
                try {
                    canvas.drawColor(0xff29283e.toInt())
                    if (bitmap != null) {
                        val scale = maxOf(canvas.width.toFloat() / bitmap.width, canvas.height.toFloat() / bitmap.height)
                        val x = (canvas.width - bitmap.width * scale) / 2
                        val y = (canvas.height - bitmap.height * scale) / 2
                        canvas.drawBitmap(bitmap, null, RectF(x, y, canvas.width - x, canvas.height - y),
                            Paint(Paint.FILTER_BITMAP_FLAG))
                    }
                    rendered = path
                } finally {
                    surfaceHolder.unlockCanvasAndPost(canvas)
                    bitmap?.recycle()
                }
            }
        }
    }
}
