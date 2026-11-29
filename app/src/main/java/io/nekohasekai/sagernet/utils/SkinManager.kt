package io.nekohasekai.sagernet.utils

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.google.android.material.card.MaterialCardView
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ui.MainActivity
import io.nekohasekai.sagernet.ui.ThemedActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Background skin (背景皮肤).
 *
 * The picked image is processed once (downsampled to screen size, blurred, dimmed) and saved as
 * filesDir/skin/bg.webp (day) and bg_night.webp (night). At runtime only that file is decoded and
 * drawn as the window background of ThemedActivity; one bitmap is cached per process.
 * Only the main (UI) process ever touches this; the :bg service process never loads it.
 *
 * With no image set (skinImageVersion == 0) nothing here runs and the UI is unchanged.
 */
object SkinManager {

    const val BLUR_DEFAULT = 10
    const val DIM_DEFAULT = 30
    const val CARD_ALPHA_DEFAULT = 70
    const val BAR_ALPHA_DEFAULT = 65
    const val DRAWER_ALPHA_DEFAULT = 92

    /** Bump when the way the copies are baked changes, so saved copies are re-baked once at start. */
    private const val BAKE_VERSION = 2
    const val SCOPE_MAIN = 0
    const val SCOPE_ALL = 1

    private const val SRC = "src.webp"
    private const val DAY = "bg.webp"
    private const val NIGHT = "bg_night.webp"
    private const val META = "meta"

    /** Bumped on every skin / font-size change; a resumed ThemedActivity with an older value recreates itself. */
    @Volatile
    var generation = 0
        private set

    /** Called on the main thread after an import or re-process finished (null) or failed (error text). */
    @Volatile
    var listener: ((error: String?) -> Unit)? = null

    /** An import or clear is running (the settings page disables its buttons meanwhile). */
    @Volatile
    var busy = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    // live preview work: one at a time, newest wins
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val previewDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val mutex = Mutex()
    private var pendingRebuild: Job? = null

    private val lock = Any()
    private var cachedBitmap: Bitmap? = null
    private var cachedKey: String? = null

    private val dir get() = File(app.filesDir, "skin")

    fun hasImage(): Boolean {
        if (DataStore.skinImageVersion == 0L) return false
        return File(dir, DAY).exists() && File(dir, NIGHT).exists()
    }

    /**
     * Whether [activity] may draw the skin (decided before super.onCreate, so it only reads settings).
     * MainActivity always may; under 仅主页 it then shows the skin only on its node list page
     * (ThemedActivity.skinAllowsPage), every other page gets the plain background.
     */
    fun wants(activity: ThemedActivity): Boolean {
        if (DataStore.skinImageVersion == 0L) return false
        if (!(activity.skinAlways || activity is MainActivity || DataStore.skinScope == SCOPE_ALL)) return false
        return hasImage()
    }

    fun bumpGeneration() {
        generation++
    }

    // ---------------------------------------------------------------- runtime

    /** The processed background for day or night; decoded once and cached (usually prewarmed). */
    fun bitmap(night: Boolean): Bitmap? {
        val version = DataStore.skinImageVersion
        if (version == 0L) return null
        val key = "$version/$night"
        synchronized(lock) {
            if (key == cachedKey) cachedBitmap?.let { return it }
            val file = File(dir, if (night) NIGHT else DAY)
            if (!file.exists()) return null
            val bmp = try {
                BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                })
            } catch (e: Throwable) { // OOM or a corrupt file: no skin rather than a crash
                Logs.w(e)
                null
            } ?: return null
            cachedBitmap = bmp
            cachedKey = key
            return bmp
        }
    }

    /** Main process start: re-process if the settings no longer match the saved files (e.g. after a restore), then decode. */
    fun prewarm() {
        if (DataStore.skinImageVersion == 0L) return
        scope.launch {
            try {
                mutex.withLock {
                    if (File(dir, SRC).exists() && readMeta() != currentMeta()) process()
                }
                bitmap(Theme.usingNightMode())
            } catch (e: Throwable) {
                Logs.w(e)
            }
        }
    }

    fun createDrawable(bitmap: Bitmap, veil: Int = 0): Drawable = CenterCropDrawable(bitmap, veil)

    /** The veil baked over the image: day = white at 暗度 %, night = black a little stronger. */
    fun veilColor(night: Boolean, dim: Int): Int {
        val d = dim.coerceIn(0, 80)
        return if (night) {
            ColorUtils.setAlphaComponent(Color.BLACK, min(90, d + 10) * 255 / 100)
        } else {
            ColorUtils.setAlphaComponent(Color.WHITE, d * 255 / 100)
        }
    }

    fun isNight(context: Context) = (context.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** Card background for the given activity: colorSurface at the chosen opacity, null = leave the card as it is. */
    fun cardColor(activity: ThemedActivity): Int? {
        val alpha = DataStore.skinCardAlpha.coerceIn(0, 100)
        if (alpha >= 100) return null
        val surface = com.google.android.material.color.MaterialColors.getColor(
            activity, com.google.android.material.R.attr.colorSurface, Color.WHITE
        )
        return ColorUtils.setAlphaComponent(surface, alpha * 255 / 100)
    }

    /** [base] (an opaque bar color) at the 工具栏不透明度 percentage. */
    fun barColor(base: Int): Int {
        val alpha = DataStore.skinBarAlpha.coerceIn(0, 100)
        return ColorUtils.setAlphaComponent(base, Color.alpha(base) * alpha / 100)
    }

    /** 文字阴影: a soft halo in the opposite tone of each text (light halo behind dark text, dark behind light text). */
    fun applyTextShadow(view: View) {
        if (!DataStore.skinTextShadow) return
        val radius = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 2.5f, view.resources.displayMetrics)
        fun walk(v: View) {
            when (v) {
                is TextView -> v.setShadowLayer(
                    radius, 0f, 0f,
                    if (ColorUtils.calculateLuminance(v.currentTextColor) > 0.5) 0xCC000000.toInt() else 0xE6FFFFFF.toInt()
                )
                is ViewGroup -> for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(view)
    }

    /**
     * Makes a list card translucent when its activity shows the skin. A no-op otherwise, so the card
     * looks exactly as before when no skin is set or the page is outside the chosen scope.
     */
    fun styleCard(view: View) {
        val card = view as? MaterialCardView ?: return
        val activity = findThemedActivity(card.context) ?: return
        if (!activity.skinApplied) return
        val color = activity.skinCardColor ?: return
        card.setCardBackgroundColor(color)
        card.cardElevation = 0f // a shadow would show through a translucent card
        applyTextShadow(card)
    }

    private fun findThemedActivity(context: Context): ThemedActivity? {
        var c: Context? = context
        while (c != null) {
            if (c is ThemedActivity) return c
            c = (c as? ContextWrapper)?.baseContext
        }
        return null
    }

    /** 字体大小: scales the system font size; 100 % returns [base] untouched. */
    fun wrapFontScale(base: Context): Context {
        val percent = try {
            DataStore.fontScale
        } catch (_: Throwable) {
            100
        }
        if (percent == 100 || percent < 50 || percent > 200) return base
        val config = Configuration(base.resources.configuration)
        config.fontScale = config.fontScale * percent / 100f
        return base.createConfigurationContext(config)
    }

    // ---------------------------------------------------------------- import / process

    /** Imports a picked image off the main thread and reports through [listener]. */
    fun importImage(uri: Uri) {
        pendingRebuild?.cancel()
        // previews of the old image must not come back
        previewJob?.cancel()
        sessionBase = null
        quickSource = null
        quickBase = null
        quickBlur = -1
        scope.launch {
            val error = try {
                mutex.withLock {
                    importSource(uri)
                    process()
                }
                null
            } catch (e: Throwable) {
                Logs.w(e)
                e.message ?: e.javaClass.simpleName
            }
            notify(error)
        }
    }

    /**
     * Full-quality re-bake after a slider change. The page already shows a live [preview], so this
     * only runs once the slider has rested briefly; a bake overtaken by a newer value is not shown.
     */
    fun scheduleRebuild() {
        pendingRebuild?.cancel()
        pendingRebuild = scope.launch {
            delay(450)
            val error = try {
                val baked = mutex.withLock {
                    if (!File(dir, SRC).exists()) return@launch
                    process()
                }
                if (baked != currentMeta()) return@launch // the slider moved on; a newer bake follows
                null
            } catch (e: Throwable) {
                Logs.w(e)
                e.message ?: e.javaClass.simpleName
            }
            notify(error)
        }
    }

    // ---------------------------------------------------------------- live preview (背景皮肤 page)

    // unveiled base at full bake quality for the current blur (dim-only drags need no processing)
    @Volatile
    private var sessionBase: Pair<Int, Bitmap>? = null // blur to bitmap
    @Volatile
    private var session = false

    // 1/4-size source and its blurred copy for blur drags
    private var quickSource: Bitmap? = null
    private var quickBase: Bitmap? = null
    private var quickBlur = -1
    private var previewJob: Job? = null
    private var previewBlur = -1
    private var previewDim = 0

    /** The 背景皮肤 page is visible: keep an unveiled base ready so the sliders preview instantly. */
    fun startPreviewSession() {
        session = true
        if (DataStore.skinImageVersion == 0L) return
        scope.launch(previewDispatcher) {
            try {
                val blur = DataStore.skinBlur.coerceIn(0, 25)
                if (sessionBase?.first == blur) return@launch
                val src = decodeSource() ?: return@launch
                val base = makeBase(src, blur)
                if (session && sessionBase == null) sessionBase = blur to base
            } catch (e: Throwable) {
                Logs.w(e)
            }
        }
    }

    fun endPreviewSession() {
        session = false
        previewJob?.cancel()
        sessionBase = null
        quickSource = null
        quickBase = null
        quickBlur = -1
    }

    /**
     * Live preview while a 模糊/暗度 slider moves (main thread): the veil is drawn as an overlay, so a
     * 暗度 change costs nothing; a 模糊 change re-blurs a 1/4-size copy in the background (newest wins).
     */
    fun preview(activity: ThemedActivity, blur: Int, dim: Int) {
        if (DataStore.skinImageVersion == 0L) return
        previewBlur = blur.coerceIn(0, 25)
        previewDim = dim.coerceIn(0, 80)
        val veil = veilColor(isNight(activity), previewDim)
        val base = sessionBase
        if (base != null && base.first == previewBlur) {
            activity.showSkinPreview(base.second, veil)
            return
        }
        val quick = quickBase
        if (quick != null && quickBlur == previewBlur) {
            activity.showSkinPreview(quick, veil)
            return
        }
        previewJob?.cancel()
        val wanted = previewBlur
        previewJob = scope.launch(previewDispatcher) {
            val source = quickSource ?: decodeSource(4)?.also { quickSource = it } ?: return@launch
            ensureActive()
            val blurred = if (wanted == 0) source else source.copy(Bitmap.Config.ARGB_8888, true).also {
                boxBlur(it, wanted)
            }
            ensureActive()
            withContext(Dispatchers.Main) {
                quickBase = blurred
                quickBlur = wanted
                if (session && previewBlur == wanted && !activity.isFinishing) {
                    activity.showSkinPreview(blurred, veilColor(isNight(activity), previewDim))
                }
            }
        }
    }

    private fun decodeSource(sample: Int = 1): Bitmap? {
        val file = File(dir, SRC)
        if (!file.exists()) return null
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inSampleSize = sample
        })
    }

    fun clear() {
        pendingRebuild?.cancel()
        scope.launch {
            mutex.withLock {
                DataStore.skinImageVersion = 0L
                synchronized(lock) {
                    cachedBitmap = null
                    cachedKey = null
                }
                dir.deleteRecursively()
            }
            notify(null)
        }
    }

    private suspend fun notify(error: String?) {
        withContext(Dispatchers.Main) {
            busy = false
            if (error == null) generation++
            listener?.invoke(error)
        }
    }

    private fun screenSize(): Pair<Int, Int> {
        val dm = app.resources.displayMetrics
        var w = min(dm.widthPixels, dm.heightPixels)
        var h = max(dm.widthPixels, dm.heightPixels)
        if (w <= 0 || h <= 0) {
            w = 1080; h = 2400
        }
        // cap at 1440 x 3200-ish to bound memory
        if (h > 3200) {
            w = w * 3200 / h; h = 3200
        }
        return w to h
    }

    /** Decode with inSampleSize, apply EXIF rotation, center-crop to the portrait screen size, save src.webp. */
    private fun importSource(uri: Uri) {
        val resolver = app.contentResolver
        val (tw, th) = screenSize()

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val stream = resolver.openInputStream(uri) ?: error("cannot open image")
        stream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) error("unsupported image")

        var rotation = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                resolver.openInputStream(uri)?.use {
                    rotation = when (ExifInterface(it).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                    )) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> 90
                        ExifInterface.ORIENTATION_ROTATE_180 -> 180
                        ExifInterface.ORIENTATION_ROTATE_270 -> 270
                        else -> 0
                    }
                }
            } catch (_: Exception) {
            }
        }

        val iw = if (rotation % 180 == 0) bounds.outWidth else bounds.outHeight
        val ih = if (rotation % 180 == 0) bounds.outHeight else bounds.outWidth
        val coverScale = max(tw.toFloat() / iw, th.toFloat() / ih)
        val needW = iw * coverScale
        val needH = ih * coverScale
        var sample = 1
        while (iw / (sample * 2) >= needW && ih / (sample * 2) >= needH) sample *= 2

        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        } ?: error("unsupported image")

        // rotate + scale + crop in one draw
        val dw = if (rotation % 180 == 0) decoded.width else decoded.height
        val dh = if (rotation % 180 == 0) decoded.height else decoded.width
        val scale = max(tw.toFloat() / dw, th.toFloat() / dh)
        val matrix = Matrix().apply {
            postTranslate(-decoded.width / 2f, -decoded.height / 2f)
            postRotate(rotation.toFloat())
            postScale(scale, scale)
            postTranslate(tw / 2f, th / 2f)
        }
        val out = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(decoded, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
        decoded.recycle()

        dir.mkdirs()
        save(out, File(dir, SRC))
        out.recycle()
    }

    private fun currentMeta() = "$BAKE_VERSION:${DataStore.skinBlur.coerceIn(0, 25)},${DataStore.skinDim.coerceIn(0, 80)}"
    private fun readMeta() = try {
        File(dir, META).readText()
    } catch (_: Exception) {
        ""
    }

    /** Unveiled base: [src] itself for blur 0, else a blurred 1/4 copy stored at 1/2 size. May recycle [src]. */
    private fun makeBase(src: Bitmap, blur: Int): Bitmap {
        if (blur == 0) return src
        // blur a 1/4 copy (cheap), then store at 1/2 size: a blurred image loses nothing and
        // the window background upscales it with filtering
        val small = Bitmap.createScaledBitmap(src, max(1, src.width / 4), max(1, src.height / 4), true)
        boxBlur(small, blur)
        val half = Bitmap.createScaledBitmap(small, max(1, src.width / 2), max(1, src.height / 2), true)
        if (half !== small) small.recycle()
        if (src !== small && src !== half) src.recycle()
        return half
    }

    /**
     * src.webp -> blurred, dimmed day and night copies; then invalidates the cache. Caller holds [mutex].
     * @return the meta string of what was baked
     */
    private fun process(): String {
        val blur = DataStore.skinBlur.coerceIn(0, 25)
        val dim = DataStore.skinDim.coerceIn(0, 80)
        val src = decodeSource() ?: error("cannot read saved image")
        val base = makeBase(src, blur)

        // day: light veil so dark text stays readable; night: darker black veil
        val day = base.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(day).drawColor(veilColor(false, dim))
        val night = base.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(night).drawColor(veilColor(true, dim))
        if (session) {
            // keep it for instant 暗度 previews (never recycled: it may be on screen)
            sessionBase = blur to base
        } else {
            base.recycle()
        }

        save(day, File(dir, DAY))
        save(night, File(dir, NIGHT))
        val meta = "$BAKE_VERSION:$blur,$dim"
        File(dir, META).writeText(meta)

        // keep the new night/day bitmap that the current mode needs; drop the old one
        val wasNight = synchronized(lock) { cachedKey?.endsWith("/true") }
        val version = System.currentTimeMillis()
        DataStore.skinImageVersion = version
        synchronized(lock) {
            if (wasNight == true) {
                cachedBitmap = night; cachedKey = "$version/true"; day.recycle()
            } else {
                cachedBitmap = day; cachedKey = "$version/false"; night.recycle()
            }
        }
        return meta
    }

    private fun save(bitmap: Bitmap, file: File) {
        val tmp = File(file.path + ".tmp")
        tmp.outputStream().use {
            @Suppress("DEPRECATION")
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                Bitmap.CompressFormat.WEBP
            }
            if (!bitmap.compress(format, 90, it)) error("cannot save image")
        }
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) error("cannot save image")
        }
    }

    /** Three box-blur passes (≈ gaussian), separable, O(pixels) per pass. In place. */
    private fun boxBlur(bitmap: Bitmap, radius: Int) {
        val w = bitmap.width
        val h = bitmap.height
        val r = radius.coerceIn(1, max(1, min(w, h) / 2))
        val a = IntArray(w * h)
        val b = IntArray(w * h)
        bitmap.getPixels(a, 0, w, 0, 0, w, h)
        repeat(3) {
            blurPass(a, b, w, h, r, horizontal = true)
            blurPass(b, a, w, h, r, horizontal = false)
        }
        bitmap.setPixels(a, 0, w, 0, 0, w, h)
    }

    private fun blurPass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val lines = if (horizontal) h else w
        val len = if (horizontal) w else h
        val div = 2 * r + 1
        for (line in 0 until lines) {
            val start = if (horizontal) line * w else line
            val step = if (horizontal) 1 else w
            var sr = 0
            var sg = 0
            var sb = 0
            for (i in -r..r) {
                val p = src[start + i.coerceIn(0, len - 1) * step]
                sr += (p shr 16) and 0xFF; sg += (p shr 8) and 0xFF; sb += p and 0xFF
            }
            for (i in 0 until len) {
                dst[start + i * step] = (0xFF shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val out = src[start + (i - r).coerceIn(0, len - 1) * step]
                val inn = src[start + (i + r + 1).coerceIn(0, len - 1) * step]
                sr += ((inn shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                sg += ((inn shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                sb += (inn and 0xFF) - (out and 0xFF)
            }
        }
    }

    /** Draws the bitmap center-cropped to the window; opaque, so the system skips drawing below it. */
    private class CenterCropDrawable(private val bitmap: Bitmap, veil: Int) : Drawable() {
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        // live preview only: the veil drawn on top instead of baked in (0 = none)
        private val veilPaint = if (veil != 0) Paint().apply { color = veil } else null
        private val matrix = Matrix()

        override fun onBoundsChange(bounds: Rect) {
            super.onBoundsChange(bounds)
            matrix.reset()
            if (bounds.isEmpty) return
            val scale = max(bounds.width().toFloat() / bitmap.width, bounds.height().toFloat() / bitmap.height)
            matrix.setScale(scale, scale)
            matrix.postTranslate(
                (bounds.left + ((bounds.width() - bitmap.width * scale) / 2f).roundToInt()).toFloat(),
                (bounds.top + ((bounds.height() - bitmap.height * scale) / 2f).roundToInt()).toFloat(),
            )
        }

        override fun draw(canvas: Canvas) {
            if (bitmap.isRecycled) return
            canvas.drawBitmap(bitmap, matrix, paint)
            veilPaint?.let { canvas.drawRect(bounds, it) }
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.OPAQUE
    }

}
