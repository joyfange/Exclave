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
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.widget.NestedScrollView
import androidx.core.widget.TextViewCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDragHandleView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.utils.Theme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Round 16: Re-NekoBox's color swatch (SettingsAccent.kt SwatchContent): a 9-lobed cookie in the
 * scheme's primary at 30%, a circle split into primaryContainer (top half), tertiaryContainer
 * (bottom start) and secondaryContainer (bottom end) arcs, and a primary dot with a check when the
 * swatch is the selected one.
 */
@SuppressLint("ViewConstructor")
class SwatchView(context: Context, seed: Int, private val selected: Boolean, sizeDp: Int = 64) : View(context) {

    private val density = resources.displayMetrics.density
    private val size = (sizeDp * density).roundToInt()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cookie = Path()
    private val arc = RectF()
    private val check = ContextCompat.getDrawable(context, R.drawable.ic_round_check)?.mutate()
    private val primary: Int
    private val primaryContainer: Int
    private val secondaryContainer: Int
    private val tertiaryContainer: Int
    private val inversePrimary: Int

    init {
        val scheme = Appearance.scheme(seed, false)
        primary = scheme.primary
        primaryContainer = scheme.primaryContainer
        secondaryContainer = scheme.secondaryContainer
        tertiaryContainer = scheme.tertiaryContainer
        inversePrimary = scheme.inversePrimary
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(size, size)
    }

    private fun alpha(color: Int, a: Float) = ColorUtils.setAlphaComponent(color, (a * 255).roundToInt())

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val cx = w / 2f
        val cy = height / 2f
        val outer = w / 2f
        // Material shapes Cookie9Sided: nine soft lobes
        cookie.rewind()
        val steps = 180
        for (i in 0..steps) {
            val theta = (i.toFloat() / steps) * 2f * PI.toFloat()
            val r = outer * (0.9f + 0.1f * cos(9f * theta - PI.toFloat() / 2f))
            val x = cx + r * cos(theta)
            val y = cy + r * sin(theta)
            if (i == 0) cookie.moveTo(x, y) else cookie.lineTo(x, y)
        }
        cookie.close()
        paint.color = alpha(primary, 0.3f)
        canvas.drawPath(cookie, paint)

        val circle = outer * 48f / 64f
        arc.set(cx - circle, cy - circle, cx + circle, cy + circle)
        paint.color = alpha(primaryContainer, 0.9f)
        canvas.drawArc(arc, 180f, 180f, true, paint)
        paint.color = alpha(tertiaryContainer, 0.9f)
        canvas.drawArc(arc, 90f, 90f, true, paint)
        paint.color = alpha(secondaryContainer, 0.6f)
        canvas.drawArc(arc, 0f, 90f, true, paint)

        val dot = outer * 26f / 64f
        paint.color = primary
        canvas.drawCircle(cx, cy, dot, paint)
        if (selected && check != null) {
            val half = (8 * density * w / size).roundToInt()
            check.setBounds((cx - half).toInt(), (cy - half).toInt(), (cx + half).toInt(), (cy + half).toInt())
            check.setTint(inversePrimary)
            check.draw(canvas)
        }
    }
}

object AppearanceDialogs {

    private fun dp(context: Context, value: Int) = (value * context.resources.displayMetrics.density).roundToInt()

    /** label of a color theme (Theme.kt id) in the color scheme sheet */
    @StringRes
    fun themeLabel(id: Int): Int = when (id) {
        Theme.RENEKO -> R.string.ui_accent_default
        Theme.RED -> R.string.ui_accent_red
        Theme.PINK -> R.string.ui_accent_pink
        Theme.PURPLE -> R.string.ui_accent_purple
        Theme.DEEP_PURPLE -> R.string.ui_accent_deep_purple
        Theme.INDIGO -> R.string.ui_accent_indigo
        Theme.BLUE -> R.string.ui_accent_blue
        Theme.LIGHT_BLUE -> R.string.ui_accent_light_blue
        Theme.CYAN -> R.string.ui_accent_cyan
        Theme.TEAL -> R.string.ui_accent_teal
        Theme.GREEN -> R.string.ui_accent_green
        Theme.LIGHT_GREEN -> R.string.ui_accent_light_green
        Theme.LIME -> R.string.ui_accent_lime
        Theme.YELLOW -> R.string.ui_accent_yellow
        Theme.AMBER -> R.string.ui_accent_amber
        Theme.ORANGE -> R.string.ui_accent_orange
        Theme.DEEP_ORANGE -> R.string.ui_accent_deep_orange
        Theme.BROWN -> R.string.ui_accent_brown
        Theme.GREY -> R.string.ui_accent_grey
        Theme.BLUE_GREY -> R.string.ui_accent_blue_grey
        Theme.BLACK -> R.string.ui_accent_black
        else -> R.string.ui_accent_default
    }

    private fun roundRipple(context: Context, radiusDp: Int): RippleDrawable {
        val mask = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = dp(context, radiusDp).toFloat()
        }
        return RippleDrawable(
            ColorStateList.valueOf(context.getColorAttr(androidx.appcompat.R.attr.colorControlHighlight)), null, mask
        )
    }

    /** Re-NekoBox AccentSheet: the color schemes as swatches, three per row, in a bottom sheet. */
    fun showColorSchemeSheet(context: Context, selectedId: Int, onSelect: (Int) -> Unit) {
        val dialog = BottomSheetDialog(context)
        val colors = context.resources.getIntArray(R.array.material_colors)
        val ids = context.resources.getIntArray(R.array.material_color_ids)
        val entries = ids.indices.filter { it < colors.size && ids[it] != Theme.DYNAMIC }.map { ids[it] to colors[it] }

        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 16), 0, dp(context, 16), dp(context, 32))
        }
        column.addView(BottomSheetDragHandleView(context))
        column.addView(TextView(context).apply {
            setText(R.string.ui_color_scheme)
            TextViewCompat.setTextAppearance(this, com.google.android.material.R.style.TextAppearance_Material3_TitleLarge)
            setTextColor(context.getColorAttr(com.google.android.material.R.attr.colorOnSurface))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(context, 12))
        })
        val customActive = DataStore.uiCustomColor != 0
        for (row in entries.chunked(3)) {
            val line = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            for ((id, seed) in row) {
                val cell = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(0, dp(context, 8), 0, dp(context, 8))
                    background = roundRipple(context, 20)
                    isClickable = true
                    isFocusable = true
                    contentDescription = context.getString(themeLabel(id))
                    setOnClickListener {
                        Appearance.haptic(it)
                        dialog.dismiss()
                        onSelect(id)
                    }
                }
                cell.addView(SwatchView(context, seed, !customActive && id == selectedId))
                cell.addView(TextView(context).apply {
                    setText(themeLabel(id))
                    TextViewCompat.setTextAppearance(this, com.google.android.material.R.style.TextAppearance_Material3_BodyLarge)
                    setTextColor(context.getColorAttr(com.google.android.material.R.attr.colorOnSurface))
                    maxLines = 1
                    gravity = Gravity.CENTER
                    setPadding(dp(context, 4), dp(context, 12), dp(context, 4), 0)
                })
                line.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            repeat(3 - row.size) {
                line.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            }
            column.addView(line)
        }
        dialog.setContentView(NestedScrollView(context).apply { addView(column) })
        dialog.show()
    }

    /** Re-NekoBox custom color sheet: hue / saturation / brightness of the seed, a live swatch. */
    fun showCustomColorDialog(
        context: Context,
        initial: Int,
        onSave: (Int) -> Unit,
        onUsePreset: (() -> Unit)?,
        onExtract: () -> Unit,
    ) {
        val hsv = FloatArray(3)
        Color.colorToHSV(initial, hsv)
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 24), dp(context, 8), dp(context, 24), 0)
        }
        val previewFrame = FrameLayout(context)
        content.addView(previewFrame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 80)))
        val hex = TextView(context).apply {
            TextViewCompat.setTextAppearance(this, com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
            setTextColor(context.getColorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant))
            gravity = Gravity.CENTER
        }
        content.addView(hex)

        fun current() = Color.HSVToColor(hsv)
        fun refresh() {
            previewFrame.removeAllViews()
            previewFrame.addView(
                SwatchView(context, current(), true, 72),
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
            )
            hex.text = String.format("#%06X", current() and 0xFFFFFF)
        }

        fun slider(@StringRes label: Int, to: Float, initialValue: Float, onChange: (Float) -> Unit) {
            content.addView(TextView(context).apply {
                setText(label)
                TextViewCompat.setTextAppearance(this, com.google.android.material.R.style.TextAppearance_Material3_LabelLarge)
                setTextColor(context.getColorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant))
                setPadding(0, dp(context, 12), 0, 0)
            })
            content.addView(Slider(context).apply {
                valueFrom = 0f
                valueTo = to
                stepSize = 1f
                value = initialValue.roundToInt().toFloat().coerceIn(0f, to)
                addOnChangeListener { _, v, fromUser ->
                    if (fromUser) {
                        onChange(v)
                        refresh()
                    }
                }
            })
        }
        slider(R.string.ui_hue, 360f, hsv[0]) { hsv[0] = it }
        slider(R.string.ui_saturation, 100f, hsv[1] * 100f) { hsv[1] = it / 100f }
        slider(R.string.ui_brightness, 100f, hsv[2] * 100f) { hsv[2] = it / 100f }

        lateinit var dialog: AlertDialog
        content.addView(MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.ui_extract_from_image)
            setIconResource(R.drawable.ic_round_image)
            setOnClickListener {
                dialog.dismiss()
                onExtract()
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(context, 12)
        })
        refresh()

        val builder = MaterialAlertDialogBuilder(context)
            .setIcon(R.drawable.ic_round_colorize)
            .setTitle(R.string.ui_custom_color)
            .setView(NestedScrollView(context).apply { addView(content) })
            .setPositiveButton(R.string.ui_save) { _, _ -> onSave(current()) }
            .setNegativeButton(R.string.ui_cancel, null)
        if (onUsePreset != null) builder.setNeutralButton(R.string.ui_use_preset) { _, _ -> onUsePreset() }
        dialog = builder.show()
    }

    /** colors extracted from an image (Re-NekoBox ThemeCustomization: QuantizerCelebi + Score) */
    fun showExtractedColors(context: Context, colors: List<Int>, onPick: (Int) -> Unit) {
        lateinit var dialog: AlertDialog
        val line = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(context, 16), dp(context, 8), dp(context, 16), dp(context, 8))
        }
        for (color in colors) {
            line.addView(FrameLayout(context).apply {
                background = roundRipple(context, 20)
                setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 4))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    Appearance.haptic(it)
                    dialog.dismiss()
                    onPick(color)
                }
                addView(SwatchView(context, color, false, 56))
            })
        }
        dialog = MaterialAlertDialogBuilder(context)
            .setIcon(R.drawable.ic_round_image)
            .setTitle(R.string.ui_colors_from_image)
            .setView(android.widget.HorizontalScrollView(context).apply { addView(line) })
            .setNegativeButton(R.string.ui_cancel, null)
            .show()
    }

    /** Re-NekoBox OptionDialog for the background: name and description of each, the current checked. */
    fun showBackgroundPicker(context: Context, onSelect: (Appearance.BackgroundType) -> Unit) {
        val types = Appearance.BackgroundType.entries.filter { it !in Appearance.BackgroundType.SEASONAL }
        val secondary = context.getColorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant)
        val items = types.map { type ->
            SpannableStringBuilder(context.getString(type.labelRes)).apply {
                append('\n')
                val start = length
                append(context.getString(type.descriptionRes))
                setSpan(RelativeSizeSpan(0.85f), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(secondary), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }.toTypedArray<CharSequence>()
        val checked = types.indexOf(Appearance.backgroundType).coerceAtLeast(0)
        MaterialAlertDialogBuilder(context)
            .setIcon(R.drawable.ic_round_animation)
            .setTitle(R.string.ui_animated_background)
            .setSingleChoiceItems(items, checked) { dialog, which ->
                dialog.dismiss()
                onSelect(types[which])
            }
            .setNegativeButton(R.string.ui_cancel, null)
            .show()
    }

    /** Re-NekoBox LiveScaleDialog (live = false): a percentage slider applied with 应用. */
    fun showScaleDialog(
        context: Context,
        @DrawableRes icon: Int,
        @StringRes title: Int,
        @StringRes description: Int,
        current: Int,
        min: Int,
        max: Int,
        onApply: (Int) -> Unit,
    ) {
        var selected = current.coerceIn(min, max)
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 24), dp(context, 8), dp(context, 24), 0)
        }
        val valueLabel = TextView(context).apply {
            TextViewCompat.setTextAppearance(this, com.google.android.material.R.style.TextAppearance_Material3_HeadlineMedium)
            setTextColor(context.getColorAttr(com.google.android.material.R.attr.colorOnSurface))
            gravity = Gravity.CENTER
            text = "$selected%"
        }
        content.addView(valueLabel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        content.addView(Slider(context).apply {
            valueFrom = min.toFloat()
            valueTo = max.toFloat()
            stepSize = Appearance.SCALE_STEP.toFloat()
            value = (((selected - min) / Appearance.SCALE_STEP) * Appearance.SCALE_STEP + min).toFloat()
            setLabelFormatter { "${it.roundToInt()}%" }
            addOnChangeListener { slider, v, fromUser ->
                val snapped = v.roundToInt()
                if (fromUser && snapped != selected) Appearance.haptic(slider)
                selected = snapped
                valueLabel.text = "$selected%"
            }
        })
        val ends = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        fun endLabel(text: String, gravity: Int) = TextView(context).apply {
            this.text = text
            this.gravity = gravity
            TextViewCompat.setTextAppearance(this, com.google.android.material.R.style.TextAppearance_Material3_LabelMedium)
            setTextColor(context.getColorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant))
        }
        ends.addView(endLabel("$min%", Gravity.START), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        ends.addView(endLabel("$max%", Gravity.END), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(ends)
        content.addView(TextView(context).apply {
            setText(description)
            TextViewCompat.setTextAppearance(this, com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setTextColor(context.getColorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding(0, dp(context, 12), 0, 0)
        })
        MaterialAlertDialogBuilder(context)
            .setIcon(icon)
            .setTitle(title)
            .setView(NestedScrollView(context).apply { addView(content) })
            .setPositiveButton(R.string.ui_apply) { _, _ -> if (selected != current) onApply(selected) }
            .setNegativeButton(R.string.ui_cancel, null)
            .show()
    }
}
