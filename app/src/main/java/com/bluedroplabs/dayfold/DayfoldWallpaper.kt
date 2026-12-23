package com.bluedroplabs.dayfold

import android.animation.ValueAnimator
import android.app.WallpaperManager
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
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
        private var requested: String? = null
        private var displayed: Bitmap? = null
        private var fade: ValueAnimator? = null
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val config = ViewConfiguration.get(this@DayfoldWallpaper)
        private val taps = TapPairs(ViewConfiguration.getDoubleTapTimeout(), config.scaledDoubleTapSlop)
        private var down: PointF? = null
        private var tapEnabled = false

        override fun onCreate(holder: SurfaceHolder) {
            super.onCreate(holder)
            preview = isPreview
            if (!preview && active++ == 0) {
                // The protected USER_PRESENT event can come from the separate System UI UID.
                val filter = IntentFilter(Intent.ACTION_USER_PRESENT)
                if (Build.VERSION.SDK_INT >= 33) registerReceiver(unlock, filter, RECEIVER_EXPORTED)
                else registerReceiver(unlock, filter)
            }
            library.prefs.registerOnSharedPreferenceChangeListener(this)
            updateTouches()
        }

        private fun updateTouches() {
            tapEnabled = !preview && library.prefs.getBoolean("doubleTap", true)
            setTouchEventsEnabled(tapEnabled)
            taps.reset()
            down = null
        }

        override fun onTouchEvent(event: MotionEvent) {
            if (!tapEnabled || !isVisible) return
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> down = PointF(event.x, event.y)
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    val point = down ?: return
                    if (kotlin.math.hypot(point.x - event.x, point.y - event.y) > config.scaledTouchSlop ||
                        event.eventTime - event.downTime >= ViewConfiguration.getLongPressTimeout()) {
                        down = null
                        taps.reset()
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        down = null
                        if (taps.accept(false, event.eventTime, event.x, event.y)) library.advance()
                    }
                }
                else -> { down = null; taps.reset() }
            }
        }

        override fun onCommand(action: String?, x: Int, y: Int, z: Int, extras: Bundle?, resultRequested: Boolean): Bundle? {
            if (tapEnabled && isVisible && action == WallpaperManager.COMMAND_TAP &&
                taps.accept(true, SystemClock.uptimeMillis(), x.toFloat(), y.toFloat())) library.advance()
            return super.onCommand(action, x, y, z, extras, resultRequested)
        }

        override fun onDestroy() {
            release()
            scope.cancel()
            library.prefs.unregisterOnSharedPreferenceChangeListener(this)
            if (!preview && --active == 0) unregisterReceiver(unlock)
            super.onDestroy()
        }

        override fun onSharedPreferenceChanged(prefs: SharedPreferences, key: String?) {
            if (key == null || key == "doubleTap") updateTouches()
            refresh()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            if (visible) refresh() else {
                taps.reset()
                down = null
                timer?.cancel()
                fade?.end()
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            ready = true
            requested = null
            refresh()
        }

        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder) {
            if (ready) paintFrame(displayed)
            refresh()
        }

        private fun release() {
            ready = false
            drawing?.cancel()
            timer?.cancel()
            fade?.cancel()
            fade = null
            displayed = null
            requested = null
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) = release()

        private fun refresh() {
            timer?.cancel()
            if (!ready) return
            val state = library.read()
            if (isVisible && !preview) {
                val scheduled = state.selection.scheduled
                val timed = state.timer && state.files.size > 1
                if (scheduled || timed) timer = scope.launch {
                    val due = state.changed + state.period - System.currentTimeMillis()
                    val nextSlide = if (!timed) Long.MAX_VALUE else if (due > state.period) 1L else due.coerceAtLeast(1L)
                    val checkTime = if (scheduled) state.hours.untilNextMinute() else Long.MAX_VALUE
                    delay(minOf(nextSlide, checkTime))
                    if (timed) library.advance(timed = true)
                    if (isActive) refresh()
                }
            }
            if (!isVisible && requested != null && state.current != null) return
            val path = state.current.orEmpty()
            if (path == requested) return
            requested = path
            drawing?.cancel()
            val frame = Rect(surfaceHolder.surfaceFrame)
            drawing = scope.launch {
                val bitmap = if (path.isEmpty()) null else withContext(Dispatchers.IO) {
                    decodePhoto(File(library.folder, path), frame.width(), frame.height())
                }
                if (ready && requested == path) transition(bitmap)
            }
        }

        private fun transition(next: Bitmap?) {
            fade?.cancel()
            fade = null
            val previous = displayed
            displayed = next
            if (previous == null || next == null || !isVisible || !ValueAnimator.areAnimatorsEnabled()) {
                paintFrame(next)
                return
            }
            fade = ValueAnimator.ofInt(0, 255).apply {
                duration = FADE_MS.toLong()
                addUpdateListener {
                    val alpha = it.animatedValue as Int
                    if (alpha == 255) {
                        paintFrame(next)
                        fade = null
                    } else paintFrame(previous, next, alpha)
                }
                start()
            }
        }

        private fun paintFrame(base: Bitmap?, overlay: Bitmap? = null, alpha: Int = 255) {
            if (!ready || !surfaceHolder.surface.isValid) return
            val canvas = try {
                surfaceHolder.lockHardwareCanvas()
            } catch (_: IllegalStateException) {
                surfaceHolder.lockCanvas() ?: return
            }
            try {
                canvas.drawColor(0xff29283e.toInt())
                if (base != null) canvas.cover(base, 255)
                if (overlay != null) canvas.cover(overlay, alpha)
            } finally {
                surfaceHolder.unlockCanvasAndPost(canvas)
            }
        }

        private fun Canvas.cover(bitmap: Bitmap, alpha: Int) {
            val scale = maxOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
            val x = (width - bitmap.width * scale) / 2
            val y = (height - bitmap.height * scale) / 2
            paint.alpha = alpha
            drawBitmap(bitmap, null, RectF(x, y, width - x, height - y), paint)
        }
    }
}
