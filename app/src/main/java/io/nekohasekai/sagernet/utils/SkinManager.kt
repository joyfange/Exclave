package io.nekohasekai.sagernet.utils

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ktx.getColorAttr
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

    /** 背景模糊: the sharp background is blurred only a little by default; the cards carry the frost. */
    const val BLUR_DEFAULT = 3
    /** 背景暗度: day = light veil (white), night = dark veil (black); stored per mode. */
    const val DIM_DAY_DEFAULT = 10
    const val DIM_DAY_MAX = 50
    const val DIM_NIGHT_DEFAULT = 25
    const val DIM_NIGHT_MAX = 80
    /** 卡片透明度 = strength of the card tint over the frost (%), stored per mode. */
    const val CARD_TINT_DAY_DEFAULT = 72
    const val CARD_TINT_NIGHT_DEFAULT = 65
    const val BAR_ALPHA_DEFAULT = 65
    const val DRAWER_ALPHA_DEFAULT = 92

    /** 卡片样式 */
    const val STYLE_FROST = 0
    const val STYLE_TRANSLUCENT = 1
    const val STYLE_SOLID = 2

    /** Box-blur radius of the card frost, applied once on a 1/4-size copy. */
    private const val FROST_RADIUS = 24

    /** Minimum contrast of primary text on a card, and of bar text on a bar. */
    private const val CARD_CONTRAST = 4.5
    private const val BAR_CONTRAST = 3.0
    /** Below this effective tint (%) a soft text halo is added as a fallback. */
    private const val SHADOW_BELOW = 40

    /** Bump when the way the copies are baked changes, so saved copies are re-baked once at start. */
    private const val BAKE_VERSION = 3
    /** Settings layout version (round 10: per-mode dim/tint, card style); older values are migrated once. */
    private const val SETTINGS_SCHEMA = 10
    const val SCOPE_MAIN = 0
    const val SCOPE_ALL = 1

    private const val SRC = "src.webp"
    private const val DAY = "bg.webp"
    private const val NIGHT = "bg_night.webp"
    private const val META = "meta"
    private const val FROST = "frost.webp"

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

    /** Main process start: migrate old settings, re-process if the settings no longer match the saved files (e.g. after a restore), then decode. */
    fun prewarm() {
        try {
            migrate()
        } catch (e: Throwable) {
            Logs.w(e)
        }
        if (DataStore.skinImageVersion == 0L) return
        scope.launch {
            try {
                mutex.withLock {
                    if (File(dir, SRC).exists() && (readMeta() != currentMeta() || !File(dir, FROST).exists())) process()
                }
                bitmap(Theme.usingNightMode())
                frost()
            } catch (e: Throwable) {
                Logs.w(e)
            }
        }
    }

    /**
     * Round 10 settings: 暗度 → 背景暗度 白天/夜间, 卡片不透明度 → 卡片样式 + 卡片透明度, 文字阴影 dropped
     * (now automatic). The night veil keeps the darkness it had (old 暗度 + 10); the day veil, which was
     * the washed-out white layer, drops to the light default; card tint starts from the per-mode
     * defaults because it now sits over the frost; a 100 % card becomes 纯色. Runs once.
     */
    private fun migrate() {
        val store = DataStore.configurationStore
        if ((store.getInt(Key.SKIN_SCHEMA) ?: 0) >= SETTINGS_SCHEMA) return
        store.getInt(Key.SKIN_DIM)?.let { old ->
            DataStore.skinDimNight = min(DIM_NIGHT_MAX, old.coerceAtLeast(0) + 10)
            DataStore.skinDimDay = min(DIM_DAY_DEFAULT, old.coerceAtLeast(0))
            store.remove(Key.SKIN_DIM)
        }
        store.getInt(Key.SKIN_CARD_ALPHA)?.let { old ->
            if (old >= 100) DataStore.skinCardStyle = STYLE_SOLID
            store.remove(Key.SKIN_CARD_ALPHA)
        }
        if (store.getBoolean(Key.SKIN_TEXT_SHADOW) != null) store.remove(Key.SKIN_TEXT_SHADOW)
        store.putInt(Key.SKIN_SCHEMA, SETTINGS_SCHEMA)
    }

    fun createDrawable(bitmap: Bitmap, veil: Int = 0): Drawable = CenterCropDrawable(bitmap, veil)

    fun dimFor(night: Boolean) = if (night) {
        DataStore.skinDimNight.coerceIn(0, DIM_NIGHT_MAX)
    } else {
        DataStore.skinDimDay.coerceIn(0, DIM_DAY_MAX)
    }

    /** The veil baked over the sharp background: day = light (white) at 背景暗度 白天, night = black at 背景暗度 夜间. */
    fun veilColor(night: Boolean, dim: Int): Int {
        return if (night) {
            ColorUtils.setAlphaComponent(Color.BLACK, dim.coerceIn(0, DIM_NIGHT_MAX) * 255 / 100)
        } else {
            ColorUtils.setAlphaComponent(Color.WHITE, dim.coerceIn(0, DIM_DAY_MAX) * 255 / 100)
        }
    }

    fun isNight(context: Context) = (context.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    // ---------------------------------------------------------------- frost (card backdrop)

    /** Representative colors of the frost, used to keep text contrast (see [look]). */
    private class Stats(
        val all: IntArray,    // darkest / brightest 5 % of the whole image
        val top: IntArray,    // same for the top 15 % (app bar, tabs)
        val bottom: IntArray, // same for the bottom 12 % (stats bar)
    )

    @Volatile
    private var frostBitmap: Bitmap? = null
    @Volatile
    private var frostStats: Stats? = null
    private var frostKey = 0L

    /** The strongly blurred 1/4-size copy every frosted card samples (decoded once, ~0.6 MB). */
    fun frost(): Bitmap? {
        val version = DataStore.skinImageVersion
        if (version == 0L) return null
        synchronized(lock) {
            if (frostKey == version) frostBitmap?.let { return it }
            val file = File(dir, FROST)
            if (!file.exists()) return null
            val bmp = try {
                BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                })
            } catch (e: Throwable) {
                Logs.w(e)
                null
            } ?: return null
            frostStats = computeStats(bmp)
            frostBitmap = bmp
            frostKey = version
            return bmp
        }
    }

    private fun computeStats(bmp: Bitmap): Stats {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        fun extremes(y0: Int, y1: Int): IntArray {
            val colors = ArrayList<Int>()
            var y = y0
            while (y < max(y0 + 1, y1)) {
                var x = 0
                while (x < w) {
                    colors.add(px[min(h - 1, y) * w + x]); x += 2
                }
                y += 2
            }
            if (colors.isEmpty()) return intArrayOf(Color.GRAY, Color.GRAY)
            fun luma(c: Int) = 299 * Color.red(c) + 587 * Color.green(c) + 114 * Color.blue(c)
            colors.sortBy { luma(it) }
            val n = colors.size
            return intArrayOf(colors[n * 5 / 100] or 0xFF000000.toInt(), colors[min(n - 1, n * 95 / 100)] or 0xFF000000.toInt())
        }
        return Stats(extremes(0, h), extremes(0, h * 15 / 100), extremes(h * 88 / 100, h))
    }

    /**
     * Everything a skinned page needs to draw cards and bars, computed once per page / setting change
     * (never per frame): fills, the frost, and the automatic contrast floor.
     */
    class Look(
        val style: Int,
        /** Frost bitmap for 毛玻璃 (null otherwise, or while it is still being made). */
        val frost: Bitmap?,
        /** 毛玻璃: veil + tint drawn over the frost; 半透明: the card color; 纯色: opaque panel color. */
        val cardFill: Int,
        val hairline: Int,
        /** Effective card tint after the contrast floor (%). */
        val cardTint: Int,
        val cardShadow: Boolean,
        /** Top bars: drawn over the frost when [frost] is set, else a plain color. */
        val barFill: Int,
        val barTranslucent: Boolean,
        val barShadow: Boolean,
        val bottomBarColor: Int,
    )

    fun cardStyle() = DataStore.skinCardStyle.coerceIn(STYLE_FROST, STYLE_SOLID)

    fun cardTintFor(night: Boolean) = if (night) {
        DataStore.skinCardTintNight.coerceIn(0, 100)
    } else {
        DataStore.skinCardTintDay.coerceIn(0, 100)
    }

    /** Lowest tint (≥ [user] %) at which [text] keeps [minContrast] over every color in [worst]. */
    private fun floorAlpha(tint: Int, text: Int, worst: IntArray, user: Int, minContrast: Double): Int {
        var a = user.coerceIn(0, 100)
        while (a < 100) {
            val bg = ColorUtils.setAlphaComponent(tint, a * 255 / 100)
            if (worst.all { ColorUtils.calculateContrast(text, ColorUtils.compositeColors(bg, it)) >= minContrast }) return a
            a++
        }
        return 100
    }

    fun look(activity: ThemedActivity): Look {
        val night = isNight(activity)
        val style = cardStyle()
        val veil = veilColor(night, dimFor(night))
        val text = com.google.android.material.color.MaterialColors.getColor(
            activity, android.R.attr.textColorPrimary, if (night) Color.WHITE else 0xDE000000.toInt()
        )
        // tint opposite to the text: white under dark text (day), near-black under light text (night)
        val lightText = ColorUtils.calculateLuminance(text or 0xFF000000.toInt()) > 0.5
        val tintBase = if (lightText) 0xFF121212.toInt() else Color.WHITE
        val hairline = if (lightText) 0x33FFFFFF else 0x14000000

        val frostAny = frost() // also loads the contrast stats used by every style
        val frost = if (style == STYLE_FROST) frostAny else null
        val stats = frostStats.takeIf { frostKey == DataStore.skinImageVersion }
        fun veiled(colors: IntArray?) = colors?.map { ColorUtils.compositeColors(veil, it) }?.toIntArray()

        val userTint = cardTintFor(night)
        val tint = when {
            style == STYLE_SOLID -> 100
            stats == null -> userTint
            else -> floorAlpha(tintBase, text, veiled(stats.all)!!, userTint, CARD_CONTRAST)
        }
        val tintColor = ColorUtils.setAlphaComponent(tintBase, tint * 255 / 100)
        val cardFill = when (style) {
            // the frost is the unveiled image: put the page veil under the tint so the card matches its surroundings
            STYLE_FROST -> if (frost != null) ColorUtils.compositeColors(tintColor, veil) else tintColor
            else -> tintColor
        }

        val primary = activity.getColorAttr(androidx.appcompat.R.attr.colorPrimary) or 0xFF000000.toInt()
        val barText = if (ColorUtils.calculateLuminance(primary) < 0.5) Color.WHITE else 0xDE000000.toInt()
        val userBar = DataStore.skinBarAlpha.coerceIn(0, 100)
        val barAlpha = if (userBar >= 100 || stats == null) userBar else {
            floorAlpha(primary, barText, veiled(stats.top)!!, userBar, BAR_CONTRAST)
        }
        val bottomAlpha = if (userBar >= 100 || stats == null) userBar else {
            floorAlpha(primary, barText, veiled(stats.bottom)!!, userBar, BAR_CONTRAST)
        }
        val barColor = ColorUtils.setAlphaComponent(primary, barAlpha * 255 / 100)
        return Look(
            style = style,
            frost = frost,
            cardFill = cardFill,
            hairline = hairline,
            cardTint = tint,
            cardShadow = style != STYLE_SOLID && tint < SHADOW_BELOW,
            barFill = if (frost != null && barAlpha < 100) ColorUtils.compositeColors(barColor, veil) else barColor,
            barTranslucent = barAlpha < 100,
            barShadow = barAlpha < SHADOW_BELOW,
            bottomBarColor = ColorUtils.setAlphaComponent(primary, bottomAlpha * 255 / 100),
        )
    }

    /** Fallback halo in the opposite tone of each text (only when the tint is too weak to carry the text). */
    fun applyTextShadow(view: View) {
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
     * Styles a list card when its activity shows the skin; a no-op otherwise, so the card looks exactly
     * as before when no skin is set or the page is outside the chosen scope.
     * 毛玻璃: the card itself becomes transparent and its RecyclerView draws the frost + tint under it
     * ([FrostDecoration]); 半透明: tinted card over the sharp background; 纯色: card left as in the theme.
     */
    fun styleCard(view: View) {
        val card = view as? MaterialCardView ?: return
        val activity = findThemedActivity(card.context) ?: return
        if (!activity.skinApplied) return
        val look = activity.skinLook ?: return
        if (look.style == STYLE_SOLID) return
        card.cardElevation = 0f // a shadow would show through a translucent card
        if (card.strokeWidth == 0) {
            card.strokeWidth = max(1, (card.resources.displayMetrics.density + 0.5f).toInt())
            card.strokeColor = look.hairline
        }
        if (look.style == STYLE_FROST && look.frost != null) {
            card.setCardBackgroundColor(Color.TRANSPARENT)
            card.setTag(R.id.skin_frost, true)
            card.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    val rv = v.parent as? RecyclerView
                    if (rv != null) {
                        FrostDecoration.install(rv, activity, panel = false)
                    } else {
                        // not directly in a list: plain tint instead of an invisible card
                        card.setCardBackgroundColor(look.cardFill)
                        card.setTag(R.id.skin_frost, false)
                    }
                    v.removeOnAttachStateChangeListener(this)
                }

                override fun onViewDetachedFromWindow(v: View) {}
            })
        } else {
            card.setCardBackgroundColor(look.cardFill)
        }
        if (look.cardShadow) applyTextShadow(card)
    }

    /** A preference list on a skinned page: one frosted (or tinted) panel behind its rows. */
    fun stylePanelList(list: RecyclerView) {
        val activity = findThemedActivity(list.context) ?: return
        if (!activity.skinApplied) return
        FrostDecoration.install(list, activity, panel = true)
    }

    /** Top bar background: frost + tint aligned with the window, or a plain translucent color. */
    fun barBackground(view: View, look: Look): Drawable {
        val frost = look.frost
        return if (frost != null && look.barTranslucent) FrostBarDrawable(view, frost, look.barFill)
        else android.graphics.drawable.ColorDrawable(look.barFill)
    }

    private fun findThemedActivity(context: Context): ThemedActivity? {
        var c: Context? = context
        while (c != null) {
            if (c is ThemedActivity) return c
            c = (c as? ContextWrapper)?.baseContext
        }
        return null
    }

    /** Center-crop matrix mapping [bmp] onto a window of [w]×[h], shifted to a view at window position [x],[y]. */
    internal fun windowMatrix(matrix: Matrix, bmp: Bitmap, w: Int, h: Int, x: Int, y: Int) {
        matrix.reset()
        if (w <= 0 || h <= 0) return
        val scale = max(w.toFloat() / bmp.width, h.toFloat() / bmp.height)
        matrix.setScale(scale, scale)
        matrix.postTranslate(
            ((w - bmp.width * scale) / 2f).roundToInt().toFloat() - x,
            ((h - bmp.height * scale) / 2f).roundToInt().toFloat() - y,
        )
    }

    /**
     * Draws the frost under each frosted card (or under every row, [panel]) of a RecyclerView, before the
     * items: two GPU round-rects per visible card, the frost being a BitmapShader whose matrix lines the
     * pre-blurred copy up with the window background. No blur ever runs at draw time. When the list
     * moves inside the window without redrawing (ViewPager2 swipe, item animations) a pre-draw check
     * re-records the list once so the frost stays aligned.
     */
    private class FrostDecoration(
        private val rv: RecyclerView,
        private val activity: ThemedActivity,
        private val panel: Boolean,
    ) : RecyclerView.ItemDecoration(), ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {

        companion object {
            fun install(rv: RecyclerView, activity: ThemedActivity, panel: Boolean) {
                if (rv.getTag(R.id.skin_frost) is FrostDecoration) return
                val deco = FrostDecoration(rv, activity, panel)
                rv.setTag(R.id.skin_frost, deco)
                rv.addItemDecoration(deco, 0)
                rv.addOnAttachStateChangeListener(deco)
                if (rv.isAttachedToWindow) deco.onViewAttachedToWindow(rv)
            }
        }

        private val frostPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val matrix = Matrix()
        private val rect = RectF()
        private val loc = IntArray(2)
        private val now = IntArray(2)
        private var drawnX = Int.MIN_VALUE
        private var drawnY = Int.MIN_VALUE
        private var shaderBitmap: Bitmap? = null
        private var shaderKey = ""
        private var observer: ViewTreeObserver? = null

        override fun onViewAttachedToWindow(v: View) {
            observer = rv.viewTreeObserver.also { it.addOnPreDrawListener(this) }
        }

        override fun onViewDetachedFromWindow(v: View) {
            observer?.let { if (it.isAlive) it.removeOnPreDrawListener(this) }
            observer = null
            drawnX = Int.MIN_VALUE
        }

        override fun onPreDraw(): Boolean {
            if (drawnX != Int.MIN_VALUE) {
                rv.getLocationInWindow(now)
                if (now[0] != drawnX || now[1] != drawnY || rv.isAnimating) rv.invalidate()
            }
            return true
        }

        override fun onDraw(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
            drawnX = Int.MIN_VALUE
            if (!activity.skinApplied) return
            val look = activity.skinLook ?: return
            if (!panel && look.style != SkinManager.STYLE_FROST) return
            val frost = look.frost?.takeIf { !it.isRecycled }
            if (frost != null) {
                parent.getLocationInWindow(loc)
                drawnX = loc[0]
                drawnY = loc[1]
                val root = parent.rootView
                val key = "${loc[0]},${loc[1]},${root.width},${root.height}"
                if (shaderBitmap !== frost) {
                    shaderBitmap = frost
                    frostPaint.shader = BitmapShader(frost, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                    shaderKey = ""
                }
                if (key != shaderKey) {
                    shaderKey = key
                    SkinManager.windowMatrix(matrix, frost, root.width, root.height, loc[0], loc[1])
                    frostPaint.shader.setLocalMatrix(matrix)
                }
            }
            val fillAlpha = Color.alpha(look.cardFill)
            fillPaint.color = look.cardFill
            for (i in 0 until parent.childCount) {
                val child = parent.getChildAt(i)
                val radius = if (panel) 0f else {
                    if (child.getTag(R.id.skin_frost) != true) continue
                    (child as? MaterialCardView)?.radius ?: 0f
                }
                val a = (child.alpha * 255).roundToInt().coerceIn(0, 255)
                if (a == 0 || child.visibility != View.VISIBLE) continue
                rect.set(
                    child.left + child.translationX, child.top + child.translationY,
                    child.right + child.translationX, child.bottom + child.translationY,
                )
                if (frost != null) {
                    frostPaint.alpha = a
                    c.drawRoundRect(rect, radius, radius, frostPaint)
                }
                fillPaint.alpha = fillAlpha * a / 255
                c.drawRoundRect(rect, radius, radius, fillPaint)
            }
        }
    }

    /** App bar / tab strip background: the frost lined up with the window, then the bar tint. */
    private class FrostBarDrawable(private val view: View, frost: Bitmap, fill: Int) : Drawable() {
        private val frostPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(frost, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        private val fillPaint = Paint().apply { color = fill }
        private val bmp = frost
        private val matrix = Matrix()
        private val loc = IntArray(2)
        private var key = ""

        override fun draw(canvas: Canvas) {
            if (bmp.isRecycled) {
                canvas.drawRect(bounds, fillPaint)
                return
            }
            view.getLocationInWindow(loc)
            val root = view.rootView
            val k = "${loc[0]},${loc[1]},${root.width},${root.height}"
            if (k != key) {
                key = k
                SkinManager.windowMatrix(matrix, bmp, root.width, root.height, loc[0], loc[1])
                frostPaint.shader.setLocalMatrix(matrix)
            }
            canvas.drawRect(bounds, frostPaint)
            canvas.drawRect(bounds, fillPaint)
        }

        override fun setAlpha(alpha: Int) {
            frostPaint.alpha = alpha
            fillPaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            frostPaint.colorFilter = colorFilter
            fillPaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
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
        previewDim = dim.coerceAtLeast(0)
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
                    frostBitmap = null
                    frostStats = null
                    frostKey = 0L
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
        File(dir, FROST).delete() // the new image gets a new frost in process()
        save(out, File(dir, SRC))
        out.recycle()
    }

    private fun currentMeta() = "$BAKE_VERSION:${DataStore.skinBlur.coerceIn(0, 25)},${dimFor(false)},${dimFor(true)}"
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
        val dimDay = dimFor(false)
        val dimNight = dimFor(true)
        val src = decodeSource() ?: error("cannot read saved image")
        val frostFile = File(dir, FROST)
        if (!frostFile.exists()) {
            // card frost: one strong blur of a 1/4 copy, unveiled (the page veil is drawn with the card tint)
            val small = Bitmap.createScaledBitmap(src, max(1, src.width / 4), max(1, src.height / 4), true)
            val frost = if (small === src) src.copy(Bitmap.Config.ARGB_8888, true) else small
            boxBlur(frost, FROST_RADIUS)
            save(frost, frostFile)
            frost.recycle()
        }
        val base = makeBase(src, blur)

        // 背景暗度: day = light veil (default thin, the image keeps its colors); night = black veil
        val day = base.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(day).drawColor(veilColor(false, dimDay))
        val night = base.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(night).drawColor(veilColor(true, dimNight))
        if (session) {
            // keep it for instant 暗度 previews (never recycled: it may be on screen)
            sessionBase = blur to base
        } else {
            base.recycle()
        }

        save(day, File(dir, DAY))
        save(night, File(dir, NIGHT))
        val meta = "$BAKE_VERSION:$blur,$dimDay,$dimNight"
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
