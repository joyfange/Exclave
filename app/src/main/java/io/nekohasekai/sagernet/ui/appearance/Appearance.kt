/******************************************************************************
 *                                                                            *
 * Copyright (C) 2021 by nekohasekai <contact-sagernet@sekai.icu>             *
 *                                                                            *
 * This program is free software: you can redistribute it and/or modify       *
 * it under the terms of the GNU General Public License as published by       *
 * the Free Software Foundation, either version 3 of the License, or          *
 *  (at your option) any later version.                                       *
 *                                                                            *
 * This program is distributed in the hope that it will be useful,            *
 * but WITHOUT ANY WARRANTY; without even the implied warranty of             *
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the              *
 * GNU General Public License for more details.                               *
 *                                                                            *
 * You should have received a copy of the GNU General Public License          *
 * along with this program. If not, see <http://www.gnu.org/licenses/>.       *
 *                                                                            *
 ******************************************************************************/

package io.nekohasekai.sagernet.ui.appearance

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import io.nekohasekai.sagernet.ui.ThemedActivity
import android.content.res.Configuration
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.annotation.StringRes
import com.google.android.material.color.ColorResourcesOverride
import com.google.android.material.color.MaterialColorUtilitiesHelper
import com.google.android.material.color.utilities.DynamicScheme
import com.google.android.material.color.utilities.Hct
import com.google.android.material.color.utilities.SchemeContent
import com.google.android.material.color.utilities.SchemeExpressive
import com.google.android.material.color.utilities.SchemeFidelity
import com.google.android.material.color.utilities.SchemeFruitSalad
import com.google.android.material.color.utilities.SchemeMonochrome
import com.google.android.material.color.utilities.SchemeNeutral
import com.google.android.material.color.utilities.SchemeRainbow
import com.google.android.material.color.utilities.SchemeTonalSpot
import com.google.android.material.color.utilities.SchemeVibrant
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.utils.Theme
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Round 16: Re-NekoBox's appearance customization (ui/theme/Appearance.kt, UiScale.kt and
 * ui/background) on Exclave's View-based UI. Settings live in DataStore (Key.UI_*):
 *
 * - 外观自定义: color scheme (the preset color themes), custom seed color, palette style, contrast,
 *   Material You dynamic colors, AMOLED black, haptic feedback, night mode. A custom seed / palette
 *   style / contrast is a Material 3 scheme generated at runtime (material-color-utilities, as
 *   MaterialKolor does in Re-NekoBox) and laid over the theme's color resources, which needs
 *   Android 12 (the same resource override DynamicColors uses).
 * - 动态背景: AnimatedBackgroundView behind every screen.
 * - 界面缩放: auto scale / display scale / font size, applied to each activity's configuration.
 */
object Appearance {

    // ---------------------------------------------------------------- 外观自定义

    enum class PaletteStyle(@StringRes val labelRes: Int) {
        TonalSpot(R.string.ui_palette_tonal_spot),
        Neutral(R.string.ui_palette_neutral),
        Vibrant(R.string.ui_palette_vibrant),
        Expressive(R.string.ui_palette_expressive),
        Rainbow(R.string.ui_palette_rainbow),
        FruitSalad(R.string.ui_palette_fruit_salad),
        Monochrome(R.string.ui_palette_monochrome),
        Fidelity(R.string.ui_palette_fidelity),
        Content(R.string.ui_palette_content),
    }

    enum class ContrastPreset(@StringRes val labelRes: Int, val value: Double) {
        REDUCED(R.string.ui_contrast_reduced, -1.0),
        STANDARD(R.string.ui_contrast_standard, 0.0),
        MEDIUM(R.string.ui_contrast_medium, 0.5),
        HIGH(R.string.ui_contrast_high, 1.0),
    }

    /** runtime schemes (custom color, palette style, contrast, dynamic colors) need Android 12 */
    val schemeSupported get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    val paletteStyle: PaletteStyle
        get() = PaletteStyle.entries.firstOrNull { it.name == DataStore.uiPaletteStyle } ?: PaletteStyle.TonalSpot

    val contrast: Double
        get() = (DataStore.uiContrast.toDoubleOrNull() ?: 0.0).coerceIn(-1.0, 1.0)

    val dynamicColor get() = schemeSupported && DataStore.uiDynamicColor

    /** The seed color of a preset color theme (the color shown in the picker). */
    fun presetSeed(context: Context, themeId: Int): Int? {
        val colors = context.resources.getIntArray(R.array.material_colors)
        val ids = context.resources.getIntArray(R.array.material_color_ids)
        for ((i, id) in ids.withIndex()) {
            if (id == themeId && i < colors.size) return colors[i]
        }
        return null
    }

    fun scheme(seed: Int, dark: Boolean, style: PaletteStyle = paletteStyle, contrastLevel: Double = contrast): DynamicScheme {
        val hct = Hct.fromInt(seed)
        return when (style) {
            PaletteStyle.TonalSpot -> SchemeTonalSpot(hct, dark, contrastLevel)
            PaletteStyle.Neutral -> SchemeNeutral(hct, dark, contrastLevel)
            PaletteStyle.Vibrant -> SchemeVibrant(hct, dark, contrastLevel)
            PaletteStyle.Expressive -> SchemeExpressive(hct, dark, contrastLevel)
            PaletteStyle.Rainbow -> SchemeRainbow(hct, dark, contrastLevel)
            PaletteStyle.FruitSalad -> SchemeFruitSalad(hct, dark, contrastLevel)
            PaletteStyle.Monochrome -> SchemeMonochrome(hct, dark, contrastLevel)
            PaletteStyle.Fidelity -> SchemeFidelity(hct, dark, contrastLevel)
            PaletteStyle.Content -> SchemeContent(hct, dark, contrastLevel)
        }
    }

    // round 17: the generated scheme is computed once and reused by every screen opened afterwards
    // (it was generated again in each activity's onCreate)
    private var generatedKey: String? = null
    private var generatedValues: Map<Int, Int>? = null

    @SuppressLint("RestrictedApi")
    private fun generatedColors(seed: Int, dark: Boolean, style: PaletteStyle, level: Double): Map<Int, Int> {
        val key = "$seed/$dark/${style.name}/$level"
        generatedValues?.let { if (generatedKey == key) return it }
        val values = MaterialColorUtilitiesHelper.createColorResourcesIdsToColorValues(scheme(seed, dark, style, level))
        generatedKey = key
        generatedValues = values
        return values
    }

    /**
     * Called by ThemedActivity right after the theme is set (before any view is inflated): lays a
     * generated scheme over the theme when a custom color, palette style or contrast is chosen, and
     * the AMOLED black surfaces at night.
     */
    @SuppressLint("RestrictedApi")
    fun applyColors(activity: Activity) {
        try {
            if (schemeSupported && !dynamicColor) {
                val custom = DataStore.uiCustomColor
                val style = paletteStyle
                val level = contrast
                val seed = when {
                    custom != 0 -> custom
                    style != PaletteStyle.TonalSpot || abs(level) > 0.01 ->
                        presetSeed(activity, DataStore.appTheme.takeIf { it != Theme.DYNAMIC } ?: Theme.RENEKO)
                    else -> null
                }
                if (seed != null) {
                    val override = ColorResourcesOverride.getInstance()
                    if (override != null && override.applyIfPossible(
                            activity, generatedColors(seed, Theme.usingNightMode(), style, level)
                        )
                    ) {
                        activity.theme.applyStyle(R.style.ThemeOverlay_SagerNet_GeneratedScheme, true)
                    }
                }
            }
        } catch (e: Exception) {
            Logs.w(e)
        }
        if (DataStore.uiAmoled && Theme.usingNightMode()) {
            activity.theme.applyStyle(R.style.ThemeOverlay_SagerNet_Amoled, true)
        }
    }

    /** last tick, so that a tap seen by both the window hook ([HapticTouch]) and a listener ticks once */
    private var lastHaptic = 0L

    /** Re-NekoBox hapticClick: a light tick on taps, when 触感反馈 is on. */
    fun haptic(view: View?) {
        if (view == null) return
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastHaptic < HAPTIC_DEBOUNCE_MS) return
        if (!DataStore.uiHaptics) return
        lastHaptic = now
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            HapticFeedbackConstants.CONTEXT_CLICK
        } else {
            HapticFeedbackConstants.VIRTUAL_KEY
        }
        view.performHapticFeedback(constant)
    }

    private const val HAPTIC_DEBOUNCE_MS = 80L

    // ---------------------------------------------------------------- 动态背景

    enum class BackgroundType(@StringRes val labelRes: Int, @StringRes val descriptionRes: Int) {
        NONE(R.string.ui_bg_none, R.string.ui_bg_none_desc),
        CIRCLES(R.string.ui_bg_circles, R.string.ui_bg_circles_desc),
        RINGS(R.string.ui_bg_rings, R.string.ui_bg_rings_desc),
        MESH(R.string.ui_bg_mesh, R.string.ui_bg_mesh_desc),
        SPACE(R.string.ui_bg_space, R.string.ui_bg_space_desc),
        SHAPES(R.string.ui_bg_shapes, R.string.ui_bg_shapes_desc),
        SNOW(R.string.ui_bg_snow, R.string.ui_bg_snow_desc),
        GRID(R.string.ui_bg_grid, R.string.ui_bg_grid_desc),
        PARTICLES(R.string.ui_bg_particles, R.string.ui_bg_particles_desc),
        LAVA(R.string.ui_bg_lava, R.string.ui_bg_lava_desc),
        HALLOWEEN(R.string.ui_bg_halloween, R.string.ui_bg_halloween_desc),
        FIREWORKS(R.string.ui_bg_fireworks, R.string.ui_bg_fireworks_desc),
        RANDOM(R.string.ui_bg_random, R.string.ui_bg_random_desc),
        ;

        companion object {
            val SEASONAL = setOf(HALLOWEEN, FIREWORKS)
            val RANDOMIZABLE get() = entries.filter { it != NONE && it != RANDOM && it !in SEASONAL }
        }
    }

    enum class RandomInterval(@StringRes val labelRes: Int) {
        ON_LAUNCH(R.string.ui_random_on_launch),
        DAILY(R.string.ui_random_daily),
        EVERY_3_DAYS(R.string.ui_random_every_3_days),
    }

    enum class SeasonalEvent(
        @StringRes val labelRes: Int,
        val background: BackgroundType,
        private val startMonth: Int,
        private val startDay: Int,
        val endMonth: Int,
        val endDay: Int,
    ) {
        HALLOWEEN(R.string.ui_season_halloween, BackgroundType.HALLOWEEN, 10, 24, 11, 1),
        NEW_YEAR(R.string.ui_season_new_year, BackgroundType.FIREWORKS, 12, 31, 1, 1),
        WINTER_HOLIDAYS(R.string.ui_season_winter_holidays, BackgroundType.SNOW, 12, 20, 1, 7),
        ;

        val endLabel: String
            get() {
                val locale = Locale.getDefault()
                val cal = Calendar.getInstance().apply {
                    set(Calendar.MONTH, endMonth - 1)
                    set(Calendar.DAY_OF_MONTH, endDay)
                }
                val pattern = if (locale.language == Locale.CHINESE.language) "M月d日" else "d MMMM"
                return SimpleDateFormat(pattern, locale).format(cal.time)
            }

        private fun isRunningOn(key: Int): Boolean {
            val start = startMonth * 100 + startDay
            val end = endMonth * 100 + endDay
            return if (start <= end) key in start..end else key >= start || key <= end
        }

        companion object {
            fun on(calendar: Calendar = Calendar.getInstance()): SeasonalEvent? {
                val key = (calendar.get(Calendar.MONTH) + 1) * 100 + calendar.get(Calendar.DAY_OF_MONTH)
                return entries.firstOrNull { it.isRunningOn(key) }
            }
        }
    }

    val backgroundType: BackgroundType
        get() = BackgroundType.entries.firstOrNull { it.name == DataStore.uiBackground } ?: BackgroundType.NONE

    val randomInterval: RandomInterval
        get() = RandomInterval.entries.firstOrNull { it.name == DataStore.uiRandomInterval } ?: RandomInterval.ON_LAUNCH

    private var launchPick: BackgroundType? = null

    /** The background to show now: the seasonal one in season, the random pick, or the chosen one. */
    fun activeBackground(): BackgroundType {
        val picked = backgroundType
        if (picked == BackgroundType.NONE) return picked
        if (DataStore.uiSeasonalThemes) SeasonalEvent.on()?.let { return it.background }
        if (picked != BackgroundType.RANDOM) return picked
        val pool = BackgroundType.RANDOMIZABLE
        return when (randomInterval) {
            RandomInterval.ON_LAUNCH -> launchPick?.takeIf { it in pool } ?: run {
                val previous = BackgroundType.entries.firstOrNull { it.name == DataStore.uiLastRandomBackground }
                pool.filter { it != previous }.ifEmpty { pool }.random().also {
                    launchPick = it
                    DataStore.uiLastRandomBackground = it.name
                }
            }
            RandomInterval.DAILY -> periodPick(epochDay(), pool)
            RandomInterval.EVERY_3_DAYS -> periodPick(epochDay() / 3, pool)
        }
    }

    /** a new pick on the next screen (the random background changed in settings) */
    fun resetRandomPick() {
        launchPick = null
    }

    private fun epochDay(): Long {
        val now = System.currentTimeMillis()
        return (now + TimeZone.getDefault().getOffset(now)).floorDiv(86_400_000L)
    }

    private fun periodPick(period: Long, pool: List<BackgroundType>): BackgroundType {
        val round = period.floorDiv(pool.size.toLong())
        val order = roundOrder(round, pool)
        return order[period.mod(pool.size.toLong()).toInt()]
    }

    private fun roundOrder(round: Long, pool: List<BackgroundType>): List<BackgroundType> {
        val order = pool.shuffled(Random(round)).toMutableList()
        if (order.size > 1 && order.first() == pool.shuffled(Random(round - 1)).last()) {
            order[0] = order[1].also { order[1] = order[0] }
        }
        return order
    }

    /** round 17: 卡片不透明度 (percent) */
    const val CARD_OPACITY_MIN = 30
    const val CARD_OPACITY_MAX = 100

    val cardOpacityPercent get() = DataStore.uiCardOpacity.coerceIn(CARD_OPACITY_MIN, CARD_OPACITY_MAX)

    /** the alpha (0-255) of cards and rows while a dynamic background is shown */
    fun cardOpacityAlpha(): Int = (cardOpacityPercent * 255 + 50) / 100

    /**
     * The card / row alpha of the screen [context] belongs to: below 255 only on a screen showing a
     * dynamic background (ThemedActivity.cardAlpha).
     */
    fun cardAlpha(context: Context): Int {
        var current: Context? = context
        while (current is ContextWrapper) {
            if (current is ThemedActivity) return current.cardAlpha
            current = current.baseContext
        }
        return 255
    }

    /** [color] at the card alpha of [context]'s screen */
    fun cardColor(context: Context, color: Int): Int {
        val alpha = cardAlpha(context)
        return if (alpha >= 255) color else ColorUtils.setAlphaComponent(color, Color.alpha(color) * alpha / 255)
    }

    // ---------------------------------------------------------------- 界面缩放

    const val UI_SCALE_MIN = 50
    const val UI_SCALE_MAX = 150
    const val FONT_SCALE_MIN = 50
    const val FONT_SCALE_MAX = 200
    const val SCALE_STEP = 5
    private const val AUTO_SCALE_REFERENCE_WIDTH_DP = 406f

    fun autoScaleMultiplier(smallestScreenWidthDp: Int): Float {
        val target = smallestScreenWidthDp.toFloat().coerceAtLeast(1f)
        val differenceRatio = (AUTO_SCALE_REFERENCE_WIDTH_DP - target) / AUTO_SCALE_REFERENCE_WIDTH_DP
        val normalizedDifference = abs(differenceRatio).coerceIn(0f, 1f)
        val compensationFactor = 0.4f + 0.25f * normalizedDifference
        val compensation = differenceRatio * normalizedDifference * compensationFactor
        return target / AUTO_SCALE_REFERENCE_WIDTH_DP + compensation
    }

    val displayScalePercent get() = DataStore.uiDisplayScale.coerceIn(UI_SCALE_MIN, UI_SCALE_MAX)
    val fontScalePercent get() = DataStore.uiFontScale.coerceIn(FONT_SCALE_MIN, FONT_SCALE_MAX)

    /**
     * The activity context with Re-NekoBox's UiScaled density: everything (dp and sp) scaled by the
     * display scale (or the auto scale for the screen width), text additionally by the font size, the
     * same factors Re-NekoBox gives Compose's Density (fontScale = system x scale x font size).
     */
    fun wrapScale(base: Context): Context {
        return try {
            val auto = DataStore.uiAutoScale
            val display = displayScalePercent
            val font = fontScalePercent
            if (!auto && display == 100 && font == 100) return base
            val config = Configuration(base.resources.configuration)
            val density = if (auto) autoScaleMultiplier(config.smallestScreenWidthDp) else display / 100f
            val fontMultiplier = if (auto) 1f else font / 100f
            if (abs(density - 1f) < 0.005f && abs(fontMultiplier - 1f) < 0.005f) return base
            config.densityDpi = (config.densityDpi * density).roundToInt().coerceAtLeast(1)
            config.screenWidthDp = (config.screenWidthDp / density).toInt()
            config.screenHeightDp = (config.screenHeightDp / density).toInt()
            config.smallestScreenWidthDp = (config.smallestScreenWidthDp / density).toInt()
            config.fontScale = config.fontScale * density * fontMultiplier
            base.createConfigurationContext(config)
        } catch (e: Exception) {
            Logs.w(e)
            base
        }
    }
}
