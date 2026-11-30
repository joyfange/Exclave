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
import android.graphics.Canvas
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.view.View
import androidx.core.graphics.ColorUtils
import io.nekohasekai.sagernet.ktx.getColorAttr
import kotlin.math.sqrt

/** Theme colors a background is drawn with (Re-NekoBox: MaterialTheme.colorScheme). */
class BackgroundPalette(val primary: Int, val secondary: Int, val tertiary: Int, val dark: Boolean) {
    val colors = intArrayOf(primary, secondary, tertiary)

    companion object {
        fun of(context: Context): BackgroundPalette {
            val background = context.getColorAttr(android.R.attr.colorBackground)
            return BackgroundPalette(
                context.getColorAttr(androidx.appcompat.R.attr.colorPrimary),
                context.getColorAttr(com.google.android.material.R.attr.colorSecondary),
                context.getColorAttr(com.google.android.material.R.attr.colorTertiary),
                ColorUtils.calculateLuminance(background) < 0.5,
            )
        }
    }
}

/** One of Re-NekoBox's animated backgrounds (ui/background/<Name>Background.kt), drawn on a Canvas. */
abstract class BackgroundRenderer(val palette: BackgroundPalette, val density: Float) {
    /** Re-NekoBox rememberParallaxState(sensitivity) */
    open val parallaxSensitivity = 0.3f

    /** Re-NekoBox BackgroundStepEffect: called once per frame with the elapsed (scaled) time */
    open fun step(scaledMs: Float) {}

    /** [t] Re-NekoBox rememberAnimatedTime: animation time in ms, wrapping at one hour */
    abstract fun draw(canvas: Canvas, width: Float, height: Float, t: Float, tiltX: Float, tiltY: Float)
}

/**
 * Round 16: Re-NekoBox's 动态背景 (AnimatedBackground) as a View behind an activity's content: the
 * chosen background animates while the window is visible, with the accelerometer parallax
 * (rememberParallaxState: a spring towards the tilt since the screen was shown) and a fade-in.
 */
@SuppressLint("ViewConstructor")
class AnimatedBackgroundView(
    context: Context,
    val type: Appearance.BackgroundType,
    private val parallax: Boolean,
) : View(context), SensorEventListener {

    private val renderer: BackgroundRenderer? =
        Backgrounds.create(type, BackgroundPalette.of(context), resources.displayMetrics.density)
    private var time = 0f
    private var lastFrame = 0L
    private var running = false

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private var listening = false
    private var calibrated = false
    private var baselineX = 0f
    private var baselineY = 0f
    private var targetX = 0f
    private var targetY = 0f
    private var tiltX = 0f
    private var tiltY = 0f
    private var velocityX = 0f
    private var velocityY = 0f

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        alpha = 0f
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animate().alpha(1f).setDuration(400L).start()
        updateRunning()
    }

    override fun onDetachedFromWindow() {
        running = false
        stopSensor()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updateRunning()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        updateRunning()
    }

    private fun updateRunning() {
        val shouldRun = renderer != null && isAttachedToWindow &&
            windowVisibility == VISIBLE && visibility == VISIBLE
        if (shouldRun == running) return
        running = shouldRun
        if (shouldRun) {
            lastFrame = 0L
            startSensor()
            postInvalidateOnAnimation()
        } else {
            stopSensor()
        }
    }

    private fun startSensor() {
        if (!parallax || listening) return
        val manager = sensorManager ?: return
        val accelerometer = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        calibrated = false
        listening = manager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_UI)
    }

    private fun stopSensor() {
        if (!listening) return
        sensorManager?.unregisterListener(this)
        listening = false
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!calibrated) {
            baselineX = event.values[0]
            baselineY = event.values[1]
            calibrated = true
        }
        val sensitivity = renderer?.parallaxSensitivity ?: 0.3f
        val x = (event.values[0] - baselineX) * sensitivity
        val y = -(event.values[1] - baselineY) * sensitivity
        val dx = x - targetX
        val dy = y - targetY
        if (sqrt(dx * dx + dy * dy) > TILT_TARGET_THRESHOLD) {
            targetX = x
            targetY = y
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    /** Spring(DampingRatioMediumBouncy, StiffnessLow) towards the tilt target */
    private fun stepSpring(dtMs: Float) {
        if (!parallax) return
        var remaining = dtMs / 1000f
        while (remaining > 0f) {
            val dt = minOf(remaining, 0.016f)
            remaining -= dt
            velocityX += (-SPRING_STIFFNESS * (tiltX - targetX) - SPRING_DAMPING * velocityX) * dt
            velocityY += (-SPRING_STIFFNESS * (tiltY - targetY) - SPRING_DAMPING * velocityY) * dt
            tiltX += velocityX * dt
            tiltY += velocityY * dt
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val renderer = renderer ?: return
        val now = SystemClock.uptimeMillis()
        val delta = if (lastFrame == 0L) 0f else (now - lastFrame).coerceIn(0L, 64L).toFloat()
        lastFrame = now
        time = (time + delta) % ANIMATED_TIME_WRAP_MS
        if (delta > 0f) {
            renderer.step(delta)
            stepSpring(delta)
        }
        val w = width.toFloat()
        val h = height.toFloat()
        if (w > 0f && h > 0f) {
            canvas.save()
            canvas.clipRect(0f, 0f, w, h)
            renderer.draw(canvas, w, h, time, tiltX, tiltY)
            canvas.restore()
        }
        if (running) postInvalidateOnAnimation()
    }

    companion object {
        private const val TILT_TARGET_THRESHOLD = 0.02f
        private const val ANIMATED_TIME_WRAP_MS = 3_600_000f
        private const val SPRING_STIFFNESS = 200f
        // 2 * dampingRatio(0.5) * sqrt(stiffness)
        private val SPRING_DAMPING = 2f * 0.5f * sqrt(SPRING_STIFFNESS)
    }
}
