package app.phonedive

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

/**
 * Shared optional MediaProjection screen stream for all non-WebRTC providers.
 *
 * Android 10 has no accessibility screenshot, so this is the only way to see the screen there -
 * but cheap phones (1-2 GB RAM) freeze on a full-resolution 60 fps mirror. On API 29 the stream is
 * therefore tiny (long edge 640) and rate-limited to one frame per second, and every frame is
 * copied into two reused bitmaps instead of allocating new ones.
 */
class MediaProjectionStream(private val context: Context) {
    @Volatile private var projection: MediaProjection? = null
    @Volatile private var virtualDisplay: VirtualDisplay? = null
    @Volatile private var imageReader: ImageReader? = null
    @Volatile private var thread: HandlerThread? = null
    @Volatile private var lastFrameAtMs: Long = 0L

    /** When the frame currently held was produced, in uptime ms. 0 when there is no frame. */
    val frameAtMs: Long get() = lastFrameAtMs
    private var cachedFrame: Bitmap? = null
    private var fullBuf: Bitmap? = null
    private var frameBuf: Bitmap? = null
    private val paint = Paint()
    private val stopped = AtomicBoolean(true)
    private val lock = Any()

    /**
     * Asked before a frame is published. The screen reader answers "yes" while a private app is in
     * front, so its content is never cached and cannot survive for up to a frame after the user
     * leaves it - which is exactly the hole the old check at capture time left open.
     */
    @Volatile var frameBlocked: () -> Boolean = { false }
    @Volatile private var blockedCheckedAt = 0L
    @Volatile private var blockedCached = false
    /** When "a private app is in front" was last answered. No frame older than this is ever handed out. */
    @Volatile private var lastBlockedAt = 0L

    /** The predicate walks accessibility windows, so it is asked at most four times a second. */
    private fun frameBlockedNow(): Boolean {
        val now = SystemClock.uptimeMillis()
        if (now - blockedCheckedAt < 250) return blockedCached
        // Fail closed: a predicate that cannot answer is treated as "a private app is on screen".
        // A screen that shows nothing is understood in a second; a private app's picture that went
        // out by mistake cannot be taken back.
        blockedCached = runCatching { frameBlocked() }
            .onFailure { L.w("MediaProjection", "frameBlocked threw, treating as private: ${it.javaClass.simpleName}") }
            .getOrDefault(true)
        if (blockedCached) lastBlockedAt = now
        blockedCheckedAt = now
        return blockedCached
    }

    private val lowPower = Build.VERSION.SDK_INT < Build.VERSION_CODES.R
    private val minFrameGapMs = if (lowPower) 1_000L else 0L

    val isActive: Boolean get() = !stopped.get() && projection != null && imageReader != null

    /** Starts the ImageReader virtual display using a single-use MediaProjection grant Intent. */
    fun start(permissionData: Intent, screenWidth: Int, screenHeight: Int, densityDpi: Int, onRevoked: () -> Unit = {}): Boolean {
        stop()
        val mgr = context.getSystemService(MediaProjectionManager::class.java) ?: return false
        val mp = runCatching { mgr.getMediaProjection(Activity.RESULT_OK, permissionData) }.getOrNull() ?: return false
        val (capW, capH) = if (lowPower) lowCaptureSize(screenWidth, screenHeight)
            else StimeVideoEncoderFactory.captureSize(screenWidth, screenHeight)
        val ht = HandlerThread("PhoneDive-Projection").apply { start() }
        val handler = Handler(ht.looper)
        val reader = runCatching { ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2) }.getOrNull()
        if (reader == null) {
            runCatching { mp.stop() }
            ht.quitSafely()
            return false
        }
        reader.setOnImageAvailableListener({ r -> runCatching { drainLatest(r) } }, handler)

        val stopNotified = AtomicBoolean(false)
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                val shouldNotify = !stopped.get() && stopNotified.compareAndSet(false, true)
                stop()
                if (shouldNotify) onRevoked()
            }
        }
        runCatching { mp.registerCallback(callback, handler) }
        val vd = runCatching {
            mp.createVirtualDisplay(
                "PhoneDive-Screen",
                capW,
                capH,
                densityDpi.coerceAtLeast(160),
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler,
            )
        }.getOrNull()
        if (vd == null) {
            runCatching { mp.stop() }
            runCatching { reader.close() }
            ht.quitSafely()
            return false
        }
        synchronized(lock) {
            projection = mp
            virtualDisplay = vd
            imageReader = reader
            thread = ht
            stopped.set(false)
        }
        L.i("PhoneDive", "MediaProjection stream started (${capW}x${capH}, ${if (lowPower) "1 fps" else "display rate"})")
        return true
    }

    /** A 360p-class surface: a weak phone can mirror this without dropping frames or thrashing memory. */
    private fun lowCaptureSize(w: Int, h: Int): Pair<Int, Int> {
        val longSide = max(w, h).coerceAtLeast(2)
        val shortSide = min(w, h).coerceAtLeast(2)
        val longEdge = 640
        val shortEdge = ((longEdge.toLong() * shortSide / longSide).toInt().coerceAtLeast(2)) / 2 * 2
        return if (w >= h) longEdge to shortEdge else shortEdge to longEdge
    }

    @Synchronized
    private fun drainLatest(reader: ImageReader) {
        if (stopped.get()) return
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
        try {
            // A private app is never cached, and whatever was cached before it is dropped: a frame
            // held from a second ago would hand its content back after the user has left the app.
            if (frameBlockedNow()) {
                synchronized(lock) { cachedFrame = null }
                return
            }
            if (minFrameGapMs > 0L && SystemClock.uptimeMillis() - lastFrameAtMs < minFrameGapMs) return
            val plane = image.planes.firstOrNull() ?: return
            val buf = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            if (pixelStride <= 0) return
            val rowPadding = rowStride - pixelStride * image.width
            val paddedW = image.width + rowPadding / pixelStride
            // The copy runs under the same lock a reader holds while it draws the frame, so nobody
            // ever sees a half-written buffer (the tearing) and the buffers cannot be swapped
            // underneath a draw. The copy itself is one memcpy of a 640px frame, so the lock is held
            // for well under a millisecond and the frame thread is not slowed down by it.
            synchronized(lock) {
                if (stopped.get()) return
                val full = fullBuf?.takeIf { !it.isRecycled && it.width == paddedW && it.height == image.height }
                    ?: runCatching { Bitmap.createBitmap(paddedW, image.height, Bitmap.Config.ARGB_8888) }.getOrNull()
                        ?: return
                fullBuf = full
                buf.rewind()
                full.copyPixelsFromBuffer(buf)
                val out: Bitmap
                if (paddedW == image.width) {
                    out = full
                } else {
                    val dest = frameBuf?.takeIf { !it.isRecycled && it.width == image.width && it.height == image.height }
                        ?: runCatching { Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888) }.getOrNull()
                            ?: return
                    frameBuf = dest
                    runCatching { Canvas(dest).drawBitmap(full, 0f, 0f, paint) }
                    out = dest
                }
                // The frame being replaced is dropped, never recycled: a reader may still be drawing
                // it right now, and recycling it there is the "Canvas: trying to use a recycled
                // bitmap" crash. A buffer only changes when the size does, so the collector is fine.
                cachedFrame = out
                lastFrameAtMs = SystemClock.uptimeMillis()
            }
        } catch (t: Throwable) {
            // A frame that cannot be copied is a frame lost, and losing it silently hides a real bug.
            if (!stopped.get()) L.w("MediaProjection", "frame dropped: ${t.javaClass.simpleName} ${t.message}")
        } finally {
            runCatching { image.close() }
        }
    }

    /**
     * Runs [block] on the newest frame while the frame lock is held, and returns null when nothing is
     * cached yet. The frame is never handed out: a 720x1600 copy costs 4.6MB per capture, and a caller
     * that held the live buffer could recycle it or draw it while the next frame was being copied in.
     * Keep [block] short: the frame thread waits for the lock while it runs, and never call one of
     * this class's @Synchronized methods from inside [block] - the lock order here is `this` then
     * `lock`, and breaking it is a deadlock. The privacy check behind this lock is cached for 250ms,
     * so any new consumer must ask isPrivateNow() itself before it uses what it draws here.
     */
    fun <T> withFrame(block: (Bitmap) -> T): T? {
        val reader = imageReader
        if (reader != null && !stopped.get() && minFrameGapMs == 0L) {
            runCatching { drainLatest(reader) }
        }
        return synchronized(lock) {
            // A frame published before the last "private app is in front" verdict is never handed
            // out: with a 250ms check interval the cache could otherwise carry a private app's
            // picture across the moment the check first ran. The first frame after it passes again.
            cachedFrame?.takeIf { !it.isRecycled && lastFrameAtMs > lastBlockedAt }?.let(block)
        }
    }

    /** True when [b] is the frame the stream is holding right now, so the stream still owns it. */
    fun isLiveFrame(b: Bitmap): Boolean = synchronized(lock) { cachedFrame === b }

    fun stop() {
        val mpToStop: MediaProjection?
        val vdToRelease: VirtualDisplay?
        val readerToClose: ImageReader?
        val threadToQuit: HandlerThread?
        synchronized(lock) {
            if (!stopped.compareAndSet(false, true) && projection == null && imageReader == null) return
            vdToRelease = virtualDisplay
            readerToClose = imageReader
            mpToStop = projection
            threadToQuit = thread
            virtualDisplay = null
            imageReader = null
            projection = null
            thread = null
            // Dropped, not recycled: a reader may still be drawing this frame right now, and
            // recycling it under that draw is the crash. The collector takes it once the reader is done.
            cachedFrame = null
            fullBuf = null
            frameBuf = null
            lastFrameAtMs = 0L
        }
        runCatching { vdToRelease?.release() }
        runCatching { readerToClose?.close() }
        runCatching { mpToStop?.stop() }
        runCatching { threadToQuit?.quitSafely() }
    }
}
