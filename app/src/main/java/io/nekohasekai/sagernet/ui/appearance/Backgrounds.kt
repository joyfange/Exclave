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

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.view.animation.PathInterpolator
import androidx.annotation.RequiresApi
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Round 16: Re-NekoBox's animated backgrounds (ui/background/XxxBackground.kt), ported from Compose
 * DrawScope to android.graphics.Canvas with the same constants, motion and colors.
 */
object Backgrounds {
    fun create(type: Appearance.BackgroundType, palette: BackgroundPalette, density: Float): BackgroundRenderer? =
        when (type) {
            Appearance.BackgroundType.CIRCLES -> CirclesBackground(palette, density)
            Appearance.BackgroundType.RINGS -> RingsBackground(palette, density)
            Appearance.BackgroundType.MESH -> MeshBackground(palette, density)
            Appearance.BackgroundType.SPACE -> SpaceBackground(palette, density)
            Appearance.BackgroundType.SHAPES -> ShapesBackground(palette, density)
            Appearance.BackgroundType.SNOW -> SnowBackground(palette, density)
            Appearance.BackgroundType.GRID -> GridBackground(palette, density)
            Appearance.BackgroundType.PARTICLES -> ParticlesBackground(palette, density)
            Appearance.BackgroundType.LAVA -> LavaBackground(palette, density)
            Appearance.BackgroundType.HALLOWEEN -> HalloweenBackground(palette, density)
            Appearance.BackgroundType.FIREWORKS -> FireworksBackground(palette, density)
            Appearance.BackgroundType.NONE, Appearance.BackgroundType.RANDOM -> null
        }
}

private val TWO_PI = 2f * PI.toFloat()

/** Compose color.copy(alpha = a) */
private fun withAlpha(color: Int, alpha: Float): Int {
    val a = (Color.alpha(color) * alpha.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
    return (color and 0x00FFFFFF) or (a shl 24)
}

private fun fill() = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

private fun stroke() = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

// ------------------------------------------------------------------------------------------ circles

private class CirclesBackground(palette: BackgroundPalette, density: Float) : BackgroundRenderer(palette, density) {
    private val paint = fill()

    override fun draw(canvas: Canvas, width: Float, height: Float, t: Float, tiltX: Float, tiltY: Float) {
        val p = palette
        fun circle(x: Float, y: Float, radiusDp: Float, color: Int, alpha: Float, depth: Float) {
            val strength = depth * 50f
            paint.color = withAlpha(color, alpha)
            canvas.drawCircle(width * x + tiltX * strength, height * y + tiltY * strength, radiusDp * density, paint)
        }
        circle(0.20f + 0.05f * sin(t * TWO_PI / 8000f), 0.225f + 0.025f * sin(t * TWO_PI / 7000f), 133f, p.primary, 0.05f, 0.8f)
        circle(0.85f + 0.03f * sin(t * TWO_PI / 9000f), 0.185f + 0.035f * sin(t * TWO_PI / 6500f), 93f, p.tertiary, 0.035f, 0.6f)
        circle(0.715f + 0.035f * sin(t * TWO_PI / 7500f), 0.44f + 0.04f * sin(t * TWO_PI / 8500f), 67f, p.tertiary, 0.04f, 0.4f)
        circle(0.815f + 0.035f * sin(t * TWO_PI / 9500f), 0.785f + 0.035f * sin(t * TWO_PI / 7200f), 107f, p.secondary, 0.035f, 0.7f)
        circle(0.24f + 0.04f * sin(t * TWO_PI / 8200f), 0.765f + 0.035f * sin(t * TWO_PI / 6800f), 60f, p.primary, 0.04f, 0.5f)
        circle(0.525f + 0.025f * sin(t * TWO_PI / 8800f), 0.895f + 0.025f * sin(t * TWO_PI / 7800f), 73f, p.secondary, 0.04f, 0.6f)
    }
}

// ------------------------------------------------------------------------------------------ rings

private class RingsBackground(palette: BackgroundPalette, density: Float) : BackgroundRenderer(palette, density) {
    private class RingConfig(
        val startX: Float, val startY: Float, val endX: Float, val endY: Float,
        val periodX: Int, val periodY: Int, val radii: FloatArray, val depth: Float,
    )

    private val ripplePeriods = floatArrayOf(2600f, 3400f, 2200f, 3000f, 3700f, 2800f)
    private val configs = listOf(
        RingConfig(0.2f, 0.2f, 0.3f, 0.25f, 9000, 8000, floatArrayOf(47f, 63f, 80f), 0.8f),
        RingConfig(0.85f, 0.15f, 0.8f, 0.2f, 10000, 7500, floatArrayOf(43f, 60f), 0.6f),
        RingConfig(0.5f, 0.5f, 0.55f, 0.55f, 8500, 9500, floatArrayOf(37f, 53f, 70f), 0.5f),
        RingConfig(0.15f, 0.75f, 0.2f, 0.8f, 7000, 8000, floatArrayOf(50f, 67f), 0.7f),
        RingConfig(0.8f, 0.85f, 0.85f, 0.8f, 8800, 7600, floatArrayOf(40f, 57f, 73f), 0.6f),
        RingConfig(0.75f, 0.4f, 0.8f, 0.45f, 9200, 8400, floatArrayOf(45f, 62f), 0.4f),
    )
    private val paint = stroke()

    override fun draw(canvas: Canvas, width: Float, height: Float, t: Float, tiltX: Float, tiltY: Float) {
        configs.forEachIndexed { index, config ->
            val halfX = (config.endX - config.startX) / 2f
            val halfY = (config.endY - config.startY) / 2f
            val cx = config.startX + halfX + halfX * sin(t * TWO_PI / config.periodX)
            val cy = config.startY + halfY + halfY * sin(t * TWO_PI / config.periodY)
            val strength = config.depth * 50f
            val centerX = width * cx + tiltX * strength
            val centerY = height * cy + tiltY * strength
            val color = palette.colors[index % 3]
            val inner = config.radii.first()
            val outer = config.radii.last()
            val count = config.radii.size
            val spacing = (outer - inner) / (count - 1)
            val ripple = (t / ripplePeriods[index % ripplePeriods.size]) % 1f
            for (ringIndex in 0 until count) {
                val position = ringIndex + ripple
                val travelled = position / count
                val fadeIn = (position / 0.6f).coerceAtMost(1f)
                val alpha = 0.15f * (1f - travelled) * fadeIn
                paint.color = withAlpha(color, alpha)
                paint.strokeWidth = (2.0f - 0.8f * travelled) * density
                canvas.drawCircle(centerX, centerY, (inner + position * spacing) * density, paint)
            }
        }
    }
}

// ------------------------------------------------------------------------------------------ grid

private class GridBackground(palette: BackgroundPalette, density: Float) : BackgroundRenderer(palette, density) {
    override val parallaxSensitivity = 0.15f
    private val paint = fill()

    override fun draw(canvas: Canvas, width: Float, height: Float, t: Float, tiltX: Float, tiltY: Float) {
        val spacing = 40f * density
        val cols = (width / spacing).roundToInt().coerceAtLeast(2) + 1
        val rows = (height / spacing).roundToInt().coerceAtLeast(2) + 1
        val cellW = width / (cols - 1).toFloat()
        val cellH = height / (rows - 1).toFloat()
        val maxDist = sqrt(width * width + height * height) * 0.5f

        val ax = width * (0.5f + 0.32f * sin(t * TWO_PI / 23000f))
        val ay = height * (0.5f + 0.30f * sin(t * TWO_PI / 31000f + 1.1f))
        val bx = width * (0.5f + 0.32f * sin(t * TWO_PI / 27000f + 2.4f))
        val by = height * (0.5f + 0.30f * cos(t * TWO_PI / 19000f + 0.4f))

        for (row in 0 until rows) {
            for (col in 0 until cols) {
                val x = col * cellW + tiltX * 12f
                val y = row * cellH + tiltY * 12f
                val dx = x - width * 0.5f
                val dy = y - height * 0.5f
                val dist = sqrt(dx * dx + dy * dy)
                val distA = sqrt((x - ax) * (x - ax) + (y - ay) * (y - ay))
                val distB = sqrt((x - bx) * (x - bx) + (y - by) * (y - by))
                val wave = 0.5f * (
                    sin(t * TWO_PI / 3800f - distA / density * 0.036f) +
                        sin(t * TWO_PI / 4300f - distB / density * 0.036f + 1.7f)
                    )
                val radius = ((1.7f + wave * 0.85f) * density).coerceAtLeast(0.27f * density)
                val edgeDim = (1f - dist / maxDist).coerceIn(0.55f, 1f)
                val alpha = ((0.30f + wave * 0.10f) * edgeDim).coerceIn(0f, 0.50f)
                paint.color = withAlpha(palette.colors[(col + row) % 3], alpha)
                canvas.drawCircle(x, y, radius, paint)
            }
        }
    }
}

// ------------------------------------------------------------------------------------------ particles

private class ParticlesBackground(palette: BackgroundPalette, density: Float) : BackgroundRenderer(palette, density) {
    override val parallaxSensitivity = 0.2f

    private class Particle(
        var x: Float, var y: Float, var vx: Float, var vy: Float, val radiusDp: Float, val colorIndex: Int,
    )

    private val count = 65
    private val maxSpeed = 0.00025f
    private val particles = List(count) {
        val radius = when (Random.nextFloat()) {
            in 0f..0.6f -> 2.5f + Random.nextFloat() * 3f
            in 0.6f..0.9f -> 4f + Random.nextFloat() * 4f
            else -> 7f + Random.nextFloat() * 5f
        }
        Particle(
            x = Random.nextFloat(),
            y = Random.nextFloat(),
            vx = (Random.nextFloat() - 0.5f) * 0.00018f,
            vy = (Random.nextFloat() - 0.5f) * 0.00018f,
            radiusDp = radius,
            colorIndex = it % 3,
        )
    }
    private val px = FloatArray(count)
    private val py = FloatArray(count)
    private val line = stroke().apply { strokeWidth = 1.2f }
    private val dot = fill()

    override fun step(scaledMs: Float) {
        val scale = scaledMs / 16.67f
        for (p in particles) {
            var nx = p.x + p.vx * scale
            var ny = p.y + p.vy * scale
            var nvx = p.vx
            var nvy = p.vy
            if (nx < 0.02f) { nvx = abs(nvx); nx = 0.02f }
            if (nx > 0.98f) { nvx = -abs(nvx); nx = 0.98f }
            if (ny < 0.02f) { nvy = abs(nvy); ny = 0.02f }
            if (ny > 0.98f) { nvy = -abs(nvy); ny = 0.98f }
            nvx += (Random.nextFloat() - 0.5f) * 0.000004f
            nvy += (Random.nextFloat() - 0.5f) * 0.000004f
            val speed = sqrt(nvx * nvx + nvy * nvy)
            if (speed > maxSpeed) {
                nvx = nvx / speed * maxSpeed
                nvy = nvy / speed * maxSpeed
            }
            p.x = nx
            p.y = ny
            p.vx = nvx
            p.vy = nvy
        }
    }

    override fun draw(canvas: Canvas, width: Float, height: Float, t: Float, tiltX: Float, tiltY: Float) {
        val connectDist = width * 0.22f
        val connectDistSq = connectDist * connectDist
        for (i in 0 until count) {
            px[i] = particles[i].x * width + tiltX * 25f
            py[i] = particles[i].y * height + tiltY * 25f
        }
        for (i in 0 until count) {
            for (j in i + 1 until count) {
                val dx = px[i] - px[j]
                val dy = py[i] - py[j]
                val distSq = dx * dx + dy * dy
                if (distSq < connectDistSq) {
                    val proximity = 1f - sqrt(distSq) / connectDist
                    line.color = withAlpha(
                        palette.colors[(particles[i].colorIndex + particles[j].colorIndex) % 3],
                        (proximity * proximity * 0.10f).coerceIn(0f, 0.18f),
                    )
                    canvas.drawLine(px[i], py[i], px[j], py[j], line)
                }
            }
        }
        for (i in 0 until count) {
            val p = particles[i]
            val color = palette.colors[p.colorIndex]
            val radius = p.radiusDp * density
            dot.color = withAlpha(color, 0.55f * 0.2f)
            canvas.drawCircle(px[i], py[i], radius * 2f, dot)
            dot.color = withAlpha(color, 0.55f)
            canvas.drawCircle(px[i], py[i], radius, dot)
        }
    }
}

// ------------------------------------------------------------------------------------------ lava

private const val LAVA_SHADER = """
uniform float4 blobs[8];
uniform float4 colors[8];
uniform float alpha;

half4 main(float2 p) {
    float field = 0.0;
    float3 color = float3(0.0);
    for (int i = 0; i < 8; i++) {
        float4 b = blobs[i];
        float2 d = p - b.xy;
        d.y /= b.w;
        float f = b.z * b.z / max(dot(d, d), 1.0);
        field += f;
        color += colors[i].rgb * f;
    }
    color /= max(field, 0.0001);
    float body = smoothstep(0.85, 1.15, field);
    float halo = smoothstep(0.3, 0.9, field) * 0.3;
    float a = max(body, halo) * alpha;
    return half4(color * a, a);
}
"""

private class LavaBackground(palette: BackgroundPalette, density: Float) : BackgroundRenderer(palette, density) {
    private class LavaBlob(
        val x: Float, val travel: Float, val radius: Float, val climbPeriod: Float, val swayPeriod: Float,
        val breathPeriod: Float, val phase: Float, val depth: Float, val colorIndex: Int,
    )

    private val blobDefs = listOf(
        LavaBlob(0.22f, 0.36f, 64f, 34000f, 13000f, 9000f, 0.0f, 0.8f, 0),
        LavaBlob(0.70f, 0.40f, 52f, 41000f, 15000f, 11000f, 2.1f, 0.6f, 2),
        LavaBlob(0.45f, 0.30f, 46f, 29000f, 11000f, 8000f, 4.0f, 0.5f, 1),
        LavaBlob(0.82f, 0.34f, 58f, 37000f, 17000f, 10000f, 1.2f, 0.7f, 0),
        LavaBlob(0.15f, 0.42f, 42f, 45000f, 12000f, 12000f, 3.3f, 0.4f, 2),
        LavaBlob(0.58f, 0.38f, 60f, 32000f, 14000f, 9500f, 5.1f, 0.65f, 1),
        LavaBlob(0.35f, 0.44f, 38f, 39000f, 16000f, 8500f, 0.7f, 0.45f, 0),
        LavaBlob(0.90f, 0.28f, 44f, 43000f, 10000f, 10500f, 2.8f, 0.55f, 1),
    )
    private val count = blobDefs.size
    private val x = FloatArray(count)
    private val y = FloatArray(count)
    private val radius = FloatArray(count)
    private val stretch = FloatArray(count)
    private val waxAlpha = if (palette.dark) 0.14f else 0.11f
    private val shader: Any? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        try { RuntimeShader(LAVA_SHADER) } catch (e: Exception) { null }
    } else null
    private val blobUniform = FloatArray(count * 4)
    private val colorUniform = FloatArray(count * 4)
    private val paint = fill()
    private val oval = RectF()

    private fun update(t: Float, width: Float, height: Float, tiltX: Float, tiltY: Float) {
        blobDefs.forEachIndexed { i, blob ->
            val climb = TWO_PI * t / blob.climbPeriod + blob.phase
            val sway = sin(TWO_PI * t / blob.swayPeriod + blob.phase * 1.7f)
            val breath = sin(TWO_PI * t / blob.breathPeriod + blob.phase * 0.6f)
            val parallax = blob.depth * 50f
            x[i] = (blob.x + 0.05f * sway) * width + tiltX * parallax
            y[i] = (0.5f - blob.travel * sin(climb)) * height + tiltY * parallax
            radius[i] = blob.radius * density * (1f + 0.09f * breath)
            stretch[i] = 1f + 0.4f * abs(cos(climb))
        }
    }

    override fun draw(canvas: Canvas, width: Float, height: Float, t: Float, tiltX: Float, tiltY: Float) {
        update(t, width, height, tiltX, tiltY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shader != null && canvas.isHardwareAccelerated) {
            drawShader(canvas, shader as RuntimeShader, width, height)
        } else {
            drawSoftBlobs(canvas)
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun drawShader(canvas: Canvas, shader: RuntimeShader, width: Float, height: Float) {
        for (i in 0 until count) {
            blobUniform[i * 4] = x[i]
            blobUniform[i * 4 + 1] = y[i]
            blobUniform[i * 4 + 2] = radius[i]
            blobUniform[i * 4 + 3] = stretch[i]
            val color = palette.colors[blobDefs[i].colorIndex]
            colorUniform[i * 4] = Color.red(color) / 255f
            colorUniform[i * 4 + 1] = Color.green(color) / 255f
            colorUniform[i * 4 + 2] = Color.blue(color) / 255f
            colorUniform[i * 4 + 3] = 1f
        }
        shader.setFloatUniform("blobs", blobUniform)
        shader.setFloatUniform("colors", colorUniform)
        shader.setFloatUniform("alpha", waxAlpha)
        paint.shader = shader
        canvas.drawRect(0f, 0f, width, height, paint)
    }

    private fun drawSoftBlobs(canvas: Canvas) {
        for (i in 0 until count) {
            val color = palette.colors[blobDefs[i].colorIndex]
            val r = radius[i] * 1.3f
            val h = r * stretch[i]
            if (r <= 0f) continue
            paint.shader = RadialGradient(
                x[i], y[i], r,
                intArrayOf(withAlpha(color, waxAlpha), withAlpha(color, waxAlpha * 0.8f), Color.TRANSPARENT),
                floatArrayOf(0f, 0.6f, 1f),
                Shader.TileMode.CLAMP,
            )
            oval.set(x[i] - r, y[i] - h, x[i] + r, y[i] + h)
            canvas.drawOval(oval, paint)
        }
        paint.shader = null
    }
}

// ------------------------------------------------------------------------------------------ mesh

private class MeshBackground(palette: BackgroundPalette, density: Float) : BackgroundRenderer(palette, density) {
    override val parallaxSensitivity = 0.4f

    private class MeshNode(
        val baseX: Float, val baseY: Float, val offsetX: Float, val offsetY: Float,
        val baseDepth: Float, val zAmplitude: Float,
    )

    private val rows = 12
    private val cols = 12
    private val nodes = ArrayList<MeshNode>(rows * cols).apply {
        for (row in 0 until rows) {
            for (col in 0 until cols) {
                val baseX = col / (cols - 1f)
                val baseY = row / (rows - 1f)
                val centerDistX = (baseX - 0.5f) * 2f
                val centerDistY = (baseY - 0.5f) * 2f
                add(
                    MeshNode(
                        baseX = baseX,
                        baseY = baseY,
                        offsetX = (Random.nextFloat() - 0.5f) * 0.04f,
                        offsetY = (Random.nextFloat() - 0.5f) * 0.04f,
                        baseDepth = sqrt(centerDistX * centerDistX + centerDistY * centerDistY) / sqrt(2f),
                        zAmplitude = Random.nextFloat() * 0.15f,
                    )
                )
            }
        }
    }
    private val wx = FloatArray(nodes.size)
    private val wy = FloatArray(nodes.size)
    private val wz = FloatArray(nodes.size)
    private val sx = FloatArray(nodes.size)
    private val sy = FloatArray(nodes.size)
    private val path = Path()
    private val fillPaint = fill()
    private val linePaint = stroke()

    private fun cellColor(row: Int, col: Int) = when ((row + col) % 3) {
        0 -> palette.primary
        1 -> palette.secondary
        else -> palette.tertiary
    }

    override fun draw(canvas: Canvas, width: Float, height: Float, t: Float, tiltX: Float, tiltY: Float) {
        linePaint.strokeWidth = 1.2f * density
        val cameraZ = 1.6f
        val tiltRad = Math.toRadians(10.0).toFloat()
        val cosTilt = cos(tiltRad)
        val sinTilt = sin(tiltRad)
        val time = t * PI.toFloat() / 20000f

        nodes.forEachIndexed { i, node ->
            val xFreq = 1.0f + node.baseX * 0.5f
            val yFreq = 1.2f + node.baseY * 0.6f
            val zFreq = 0.8f + (node.baseX + node.baseY) * 0.4f
            val xPhase = node.baseX * 2f * PI.toFloat()
            val yPhase = node.baseY * 3f * PI.toFloat()
            val zPhase = (node.baseX + node.baseY) * 1.5f * PI.toFloat()
            val x = node.baseX + node.offsetX * sin(time * xFreq + xPhase)
            val y = node.baseY + node.offsetY * cos(time * yFreq + yPhase)
            val z = node.zAmplitude * sin(time * zFreq + zPhase)
            val normalizedX = (x - 0.5f) * 3.8f
            val normalizedY = (y - 0.5f) * 2.8f
            val rotatedY = normalizedY * cosTilt - z * sinTilt
            val rotatedZ = normalizedY * sinTilt + z * cosTilt
            wx[i] = normalizedX
            wy[i] = rotatedY
            wz[i] = rotatedZ
            val parallaxStrength = node.baseDepth * 60f
            val perspective = cameraZ / (cameraZ - rotatedZ)
            sx[i] = normalizedX * perspective * width * 0.48f + width * 0.5f + tiltX * parallaxStrength
            sy[i] = rotatedY * perspective * height * 0.48f + height * 0.5f + tiltY * parallaxStrength
        }

        nodes.forEachIndexed { index, node ->
            val row = index / cols
            val col = index % cols
            if (row >= rows - 1 || col >= cols - 1) return@forEachIndexed
            val color = cellColor(row, col)
            val alpha = 0.14f + node.baseDepth * 0.05f
            fillTriangle(canvas, index, index + 1, index + cols, color, alpha)
            fillTriangle(canvas, index + 1, index + cols + 1, index + cols, color, alpha)
        }

        nodes.forEachIndexed { index, node ->
            val row = index / cols
            val col = index % cols
            val hasRight = col < cols - 1
            val hasBelow = row < rows - 1
            linePaint.color = withAlpha(cellColor(row, col), 0.14f + node.baseDepth * 0.05f)
            if (hasRight) canvas.drawLine(sx[index], sy[index], sx[index + 1], sy[index + 1], linePaint)
            if (hasBelow) {
                val below = index + cols
                canvas.drawLine(sx[index], sy[index], sx[below], sy[below], linePaint)
            }
            if (hasRight && hasBelow) {
                val right = index + 1
                val below = index + cols
                canvas.drawLine(sx[right], sy[right], sx[below], sy[below], linePaint)
            }
        }
    }

    private fun fillTriangle(canvas: Canvas, a: Int, b: Int, c: Int, color: Int, alpha: Float) {
        val e1x = wx[b] - wx[a]
        val e1y = wy[b] - wy[a]
        val e1z = wz[b] - wz[a]
        val e2x = wx[c] - wx[a]
        val e2y = wy[c] - wy[a]
        val e2z = wz[c] - wz[a]
        var nx = e1y * e2z - e1z * e2y
        var ny = e1z * e2x - e1x * e2z
        var nz = e1x * e2y - e1y * e2x
        if (nz < 0f) {
            nx = -nx
            ny = -ny
            nz = -nz
        }
        val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
        val light = (nx * -0.4f + ny * -0.6f + nz * 0.7f) / len
        val shade = ((light - 0.55f) / 0.4f).coerceIn(0f, 1f)
        path.rewind()
        path.moveTo(sx[a], sy[a])
        path.lineTo(sx[b], sy[b])
        path.lineTo(sx[c], sy[c])
        path.close()
        fillPaint.color = withAlpha(color, alpha * (0.08f + 0.5f * shade))
        canvas.drawPath(path, fillPaint)
    }
}

// ------------------------------------------------------------------------------------------ space

private class SpaceBackground(palette: BackgroundPalette, density: Float) : BackgroundRenderer(palette, density) {
    private class Star(
        var x: Float, var y: Float, val size: Float, val baseAlpha: Float, val tint: Int,
        val twinkleRate: Float, val twinklePhase: Float, val depth: Float, val speed: Float,
        val initialOffset: Float, var lastRegen: Int,
    )

    private class Meteor(
        val startX: Float, val startY: Float, val angle: Float, val length: Float, val depth: Float,
        val thickness: Float,
    )

    private val starTints = if (palette.dark) {
        intArrayOf(Color.WHITE, 0xFFCAD8FF.toInt(), 0xFFFFE6C2.toInt())
    } else {
        intArrayOf(0xFF1A2530.toInt(), 0xFF213A6B.toInt(), 0xFF5C4223.toInt())
    }
    private val starColor = starTints[0]
    private val stars = List(300) { index ->
        val depthLayer = index / 300f
        var x: Float
        var y: Float
        var distance: Float
        do {
            val angle = (index * 137.5f) % 360f
            distance = sqrt(Random.nextFloat()) * 1.5f
            val angleRad = angle * (PI / 180f).toFloat()
            x = cos(angleRad) * distance
            y = sin(angleRad) * distance
        } while (distance < 0.15f)
        Star(
            x = x,
            y = y,
            size = 2f + Random.nextFloat() * 3.5f,
            baseAlpha = 0.6f + Random.nextFloat() * 0.4f,
            tint = Random.nextFloat().let { if (it < 0.7f) 0 else if (it < 0.88f) 1 else 2 },
            twinkleRate = 0.5f + Random.nextFloat(),
            twinklePhase = Random.nextFloat() * 6.2832f,
            depth = depthLayer,
            speed = 0.3f + depthLayer * 2.2f,
            initialOffset = Random.nextFloat(),
            lastRegen = -1,
        )
    }
    private var baseProgress = 0f
    private var meteor: Meteor? = null
    private var meteorElapsed = 0f
    private var nextMeteorIn = 40000f + Random.nextFloat() * 20000f
    private val meteorEasing = PathInterpolator(0f, 0f, 0.2f, 1f) // LinearOutSlowInEasing
    private val paint = fill()
    private val linePaint = stroke().apply { strokeCap = Paint.Cap.ROUND }

    override fun step(scaledMs: Float) {
        baseProgress += 0.0025f * (scaledMs / 16.67f)
        for (star in stars) {
            val adjustedProgress = ((baseProgress * star.speed) + star.initialOffset) % 1f
            if (adjustedProgress !in 0.01f..0.98f && star.lastRegen != baseProgress.toInt()) {
                var newX: Float
                var newY: Float
                var newDistance: Float
                do {
                    val newAngle = Random.nextFloat() * 360f
                    newDistance = sqrt(Random.nextFloat()) * 1.5f
                    val newAngleRad = newAngle * (PI / 180f).toFloat()
                    newX = cos(newAngleRad) * newDistance
                    newY = sin(newAngleRad) * newDistance
                } while (newDistance < 0.15f)
                star.x = newX
                star.y = newY
                star.lastRegen = baseProgress.toInt()
            }
        }
        if (meteor == null) {
            nextMeteorIn -= scaledMs
            if (nextMeteorIn <= 0f) {
                val angle = if (Random.nextInt(2) == 0) 130f + Random.nextFloat() * 20f else 30f + Random.nextFloat() * 20f
                meteor = Meteor(
                    startX = Random.nextFloat(),
                    startY = Random.nextFloat() * 0.3f,
                    angle = angle,
                    length = 200f + Random.nextFloat() * 150f,
                    depth = 0.4f + Random.nextFloat() * 0.6f,
                    thickness = 4f,
                )
                meteorElapsed = 0f
            }
        } else {
            meteorElapsed += scaledMs
            if (meteorElapsed >= 1200f) {
                meteor = null
                nextMeteorIn = 40000f + Random.nextFloat() * 20000f
            }
        }
    }

    override fun draw(canvas: Canvas, width: Float, height: Float, t: Float, tiltX: Float, tiltY: Float) {
        val centerX = width / 2f
        val centerY = height / 2f
        for (star in stars) {
            val adjustedProgress = ((baseProgress * star.speed) + star.initialOffset) % 1f
            val z = (1f - adjustedProgress).coerceAtLeast(0.01f)
            if (z !in 0.05f..1.5f) continue
            val perspectiveFactor = 1f / z
            val baseX = star.x * width * 0.5f
            val baseY = star.y * height * 0.5f
            val parallaxStrength = star.depth * 150f * (1f - z.coerceIn(0f, 1f))
            val finalX = centerX + baseX * perspectiveFactor + tiltX * parallaxStrength
            val finalY = centerY + baseY * perspectiveFactor + tiltY * parallaxStrength
            if (finalX < -150 || finalX > width + 150 || finalY < -150 || finalY > height + 150) continue
            val finalSize = star.size * perspectiveFactor * 0.45f
            val fadeIn = if (z > 1.3f) ((1.5f - z) / 0.2f).coerceIn(0f, 1f) else 1f
            val fadeOut = if (z < 0.15f) (z / 0.15f).coerceIn(0f, 1f) else 1f
            val distAlpha = when {
                z > 0.6f -> ((1f - z) / 0.4f).coerceIn(0f, 1f)
                z < 0.3f -> (z / 0.3f).coerceIn(0f, 1f)
                else -> 1f
            }
            val twinkle = if (z > 0.5f) 0.7f + 0.3f * sin(baseProgress * 40f * star.twinkleRate + star.twinklePhase) else 1f
            val baseAlpha = (star.baseAlpha * distAlpha * fadeIn * fadeOut * twinkle).coerceIn(0f, 1f)
            val color = starTints[star.tint]
            paint.color = withAlpha(color, baseAlpha * 0.2f)
            canvas.drawCircle(finalX, finalY, finalSize * 1.8f, paint)
            paint.color = withAlpha(color, baseAlpha)
            canvas.drawCircle(finalX, finalY, finalSize * 1.1f, paint)
        }

        val m = meteor ?: return
        val p = meteorEasing.getInterpolation((meteorElapsed / 1200f).coerceIn(0f, 1f))
        val angleRad = m.angle * (PI / 180f).toFloat()
        val travelDist = width * 2f * p
        val cosA = cos(angleRad)
        val sinA = sin(angleRad)
        val curX = m.startX * width + travelDist * cosA + tiltX * m.depth * 120f
        val curY = m.startY * height + travelDist * sinA + tiltY * m.depth * 120f
        val tailX = curX - m.length * cosA
        val tailY = curY - m.length * sinA
        linePaint.shader = LinearGradient(
            curX, curY, tailX, tailY,
            intArrayOf(withAlpha(starColor, 0.3f), withAlpha(starColor, 0.15f), Color.TRANSPARENT),
            floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP,
        )
        linePaint.strokeWidth = m.thickness * 4f
        canvas.drawLine(curX, curY, tailX, tailY, linePaint)
        linePaint.shader = LinearGradient(
            curX, curY, tailX, tailY,
            intArrayOf(withAlpha(starColor, 0.95f), withAlpha(starColor, 0.6f), Color.TRANSPARENT),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
        )
        linePaint.strokeWidth = m.thickness
        canvas.drawLine(curX, curY, tailX, tailY, linePaint)
        linePaint.shader = null
    }
}

// ------------------------------------------------------------------------------------------ 3D shapes

private class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
}

private class SolidDef(val vertices: List<Vec3>, val faces: List<IntArray>, val edgeStarts: IntArray, val edgeEnds: IntArray) {
    companion object {
        fun build(vertices: List<Vec3>, faces: List<List<Int>>): SolidDef {
            val oriented = faces.map { face ->
                val v0 = vertices[face[0]]
                val v1 = vertices[face[1]]
                val v2 = vertices[face[2]]
                val normal = (v1 - v0).cross(v2 - v0)
                val centroid = face.map { vertices[it] }.reduce { a, b -> a + b }
                if (normal.dot(centroid) < 0f) face.reversed() else face
            }
            val edgeSet = LinkedHashSet<Pair<Int, Int>>()
            for (face in oriented) {
                for (i in face.indices) {
                    val a = face[i]
                    val b = face[(i + 1) % face.size]
                    edgeSet += if (a < b) Pair(a, b) else Pair(b, a)
                }
            }
            return SolidDef(
                vertices,
                oriented.map { it.toIntArray() },
                edgeSet.map { it.first }.toIntArray(),
                edgeSet.map { it.second }.toIntArray(),
            )
        }
    }
}

private enum class SolidType {
    CUBE, TETRAHEDRON, OCTAHEDRON, ICOSAHEDRON, PRISM;

    val def: SolidDef by lazy { buildDef() }

    private fun buildDef(): SolidDef = when (this) {
        CUBE -> SolidDef.build(
            listOf(
                Vec3(-1f, -1f, -1f), Vec3(1f, -1f, -1f), Vec3(1f, 1f, -1f), Vec3(-1f, 1f, -1f),
                Vec3(-1f, -1f, 1f), Vec3(1f, -1f, 1f), Vec3(1f, 1f, 1f), Vec3(-1f, 1f, 1f),
            ),
            listOf(
                listOf(0, 3, 2, 1), listOf(4, 5, 6, 7), listOf(0, 1, 5, 4),
                listOf(3, 7, 6, 2), listOf(0, 4, 7, 3), listOf(1, 2, 6, 5),
            ),
        )
        TETRAHEDRON -> {
            val s = sqrt(2f / 3f)
            val t = sqrt(2f) / 3f
            val h = 1f / 3f
            SolidDef.build(
                listOf(Vec3(0f, 1f, 0f), Vec3(2f * s, -h, 0f), Vec3(-s, -h, sqrt(3f) * t), Vec3(-s, -h, -sqrt(3f) * t)),
                listOf(listOf(0, 1, 2), listOf(0, 2, 3), listOf(0, 3, 1), listOf(1, 3, 2)),
            )
        }
        OCTAHEDRON -> SolidDef.build(
            listOf(Vec3(0f, 1f, 0f), Vec3(1f, 0f, 0f), Vec3(0f, 0f, 1f), Vec3(-1f, 0f, 0f), Vec3(0f, 0f, -1f), Vec3(0f, -1f, 0f)),
            listOf(
                listOf(0, 1, 2), listOf(0, 2, 3), listOf(0, 3, 4), listOf(0, 4, 1),
                listOf(5, 2, 1), listOf(5, 3, 2), listOf(5, 4, 3), listOf(5, 1, 4),
            ),
        )
        ICOSAHEDRON -> {
            val phi = (1f + sqrt(5f)) / 2f
            val n = 1f / sqrt(1f + phi * phi)
            val b = n * phi
            SolidDef.build(
                listOf(
                    Vec3(0f, n, b), Vec3(0f, -n, b), Vec3(0f, n, -b), Vec3(0f, -n, -b),
                    Vec3(n, b, 0f), Vec3(-n, b, 0f), Vec3(n, -b, 0f), Vec3(-n, -b, 0f),
                    Vec3(b, 0f, n), Vec3(-b, 0f, n), Vec3(b, 0f, -n), Vec3(-b, 0f, -n),
                ),
                listOf(
                    listOf(4, 0, 5), listOf(4, 5, 2), listOf(4, 2, 10), listOf(4, 10, 8), listOf(4, 8, 0),
                    listOf(0, 8, 1), listOf(0, 1, 9), listOf(0, 9, 5), listOf(5, 9, 11), listOf(5, 11, 2),
                    listOf(2, 11, 3), listOf(2, 3, 10), listOf(10, 3, 6), listOf(10, 6, 8), listOf(8, 6, 1),
                    listOf(7, 1, 6), listOf(7, 6, 3), listOf(7, 3, 11), listOf(7, 11, 9), listOf(7, 9, 1),
                ),
            )
        }
        PRISM -> {
            val r = 1f
            val h = 0.9f
            val verts = List(6) { i ->
                val ang = i % 3 * 2f * PI.toFloat() / 3f - PI.toFloat() / 6f
                val y = if (i < 3) -h else h
                Vec3(cos(ang) * r, y, sin(ang) * r)
            }
            SolidDef.build(
                verts,
                listOf(listOf(2, 1, 0), listOf(3, 4, 5), listOf(0, 1, 4, 3), listOf(1, 2, 5, 4), listOf(2, 0, 3, 5)),
            )
        }
    }
}

private enum class SolidMotion { WANDER, ORBIT_CLOCKWISE, ORBIT_COUNTERCLOCKWISE, DRIFT_LEFT, DRIFT_RIGHT }

private class SolidConfig(
    val cx: Float, val cy: Float, val fx1: Float, val fx2: Float, val fy1: Float, val fy2: Float,
    val ampX: Float, val ampY: Float, val rotSpeeds: Vec3, val solidType: SolidType, val depth: Float,
    val scale: Float, val colorIdx: Int, val motion: SolidMotion = SolidMotion.WANDER,
    val motionPeriod: Float = 0f, val spinPeriod: Float, val depthPeriod: Float, val phase: Float,
)

private class ShapesBackground(palette: BackgroundPalette, density: Float) : BackgroundRenderer(palette, density) {
    private val configs = listOf(
        SolidConfig(0.15f, 0.13f, 1.00f, 1.35f, 0.85f, 1.20f, 0.090f, 0.060f, Vec3(0.30f, 0.80f, 0.50f), SolidType.CUBE, 0.80f, 46f, 0,
            motion = SolidMotion.ORBIT_CLOCKWISE, motionPeriod = 46000f, spinPeriod = 17000f, depthPeriod = 31000f, phase = 0.0f),
        SolidConfig(0.50f, 0.18f, 1.45f, 0.75f, 1.10f, 0.65f, 0.075f, 0.055f, Vec3(0.70f, 0.25f, 1.00f), SolidType.TETRAHEDRON, 0.60f, 54f, 1,
            spinPeriod = 13000f, depthPeriod = 27000f, phase = 1.3f),
        SolidConfig(0.84f, 0.10f, 0.85f, 1.60f, 0.70f, 1.40f, 0.085f, 0.065f, Vec3(0.45f, 1.05f, 0.30f), SolidType.OCTAHEDRON, 0.55f, 48f, 2,
            motion = SolidMotion.DRIFT_LEFT, motionPeriod = 72000f, spinPeriod = 21000f, depthPeriod = 38000f, phase = 2.6f),
        SolidConfig(0.10f, 0.42f, 1.20f, 0.90f, 1.30f, 0.80f, 0.080f, 0.070f, Vec3(0.90f, 0.40f, 0.70f), SolidType.PRISM, 0.45f, 50f, 2,
            spinPeriod = 19000f, depthPeriod = 24000f, phase = 3.9f),
        SolidConfig(0.46f, 0.38f, 0.75f, 1.50f, 0.90f, 1.55f, 0.095f, 0.060f, Vec3(0.50f, 0.70f, 1.20f), SolidType.ICOSAHEDRON, 0.70f, 44f, 0,
            motion = SolidMotion.ORBIT_COUNTERCLOCKWISE, motionPeriod = 58000f, spinPeriod = 23000f, depthPeriod = 35000f, phase = 5.2f),
        SolidConfig(0.82f, 0.50f, 1.55f, 0.80f, 1.20f, 0.75f, 0.085f, 0.075f, Vec3(1.00f, 0.30f, 0.60f), SolidType.CUBE, 0.55f, 42f, 1,
            spinPeriod = 15000f, depthPeriod = 29000f, phase = 0.7f),
        SolidConfig(0.22f, 0.72f, 0.90f, 1.30f, 0.75f, 1.10f, 0.080f, 0.065f, Vec3(0.70f, 0.90f, 0.40f), SolidType.TETRAHEDRON, 0.50f, 52f, 2,
            motion = SolidMotion.ORBIT_COUNTERCLOCKWISE, motionPeriod = 41000f, spinPeriod = 18000f, depthPeriod = 26000f, phase = 2.0f),
        SolidConfig(0.58f, 0.68f, 1.30f, 0.70f, 1.50f, 0.90f, 0.075f, 0.070f, Vec3(0.25f, 0.60f, 0.90f), SolidType.OCTAHEDRON, 0.45f, 47f, 0,
            motion = SolidMotion.DRIFT_RIGHT, motionPeriod = 86000f, spinPeriod = 20000f, depthPeriod = 33000f, phase = 4.4f),
        SolidConfig(0.88f, 0.80f, 0.70f, 1.45f, 1.00f, 1.35f, 0.090f, 0.060f, Vec3(0.80f, 0.45f, 0.75f), SolidType.PRISM, 0.65f, 49f, 1,
            spinPeriod = 16000f, depthPeriod = 37000f, phase = 3.1f),
    )
    private val smoothedX = FloatArray(configs.size) { configs[it].cx }
    private val smoothedY = FloatArray(configs.size) { configs[it].cy }
    private val rx = FloatArray(12)
    private val ry = FloatArray(12)
    private val rz = FloatArray(12)
    private val px = FloatArray(12)
    private val py = FloatArray(12)
    private val faceDepth = FloatArray(20)
    private val faceLight = FloatArray(20)
    private val order = IntArray(20)
    private val path = Path()
    private val facePaint = fill()
    private val edgePaint = stroke().apply { strokeWidth = 2.0f }
    private val driftMargin = 0.15f

    override fun draw(canvas: Canvas, width: Float, height: Float, t: Float, tiltX: Float, tiltY: Float) {
        val base = 18000f
        configs.forEachIndexed { i, c ->
            val pxv: Float
            val pyv: Float
            when (c.motion) {
                SolidMotion.WANDER -> {
                    pxv = c.cx + c.ampX * sin(t * TWO_PI * c.fx1 / base) + c.ampX * 0.25f * sin(t * TWO_PI * c.fx2 / base + 1.4f)
                    pyv = c.cy + c.ampY * sin(t * TWO_PI * c.fy1 / base + 0.8f) + c.ampY * 0.20f * cos(t * TWO_PI * c.fy2 / base + 0.3f)
                }
                SolidMotion.ORBIT_CLOCKWISE, SolidMotion.ORBIT_COUNTERCLOCKWISE -> {
                    val direction = if (c.motion == SolidMotion.ORBIT_CLOCKWISE) 1f else -1f
                    val angle = direction * TWO_PI * t / c.motionPeriod + c.phase
                    pxv = c.cx + c.ampX * 1.3f * cos(angle)
                    pyv = c.cy + c.ampY * 1.6f * sin(angle)
                }
                SolidMotion.DRIFT_LEFT, SolidMotion.DRIFT_RIGHT -> {
                    val direction = if (c.motion == SolidMotion.DRIFT_RIGHT) 1f else -1f
                    val span = 1f + driftMargin * 2f
                    val travel = c.cx + driftMargin + direction * t / c.motionPeriod * span
                    pxv = travel - floor(travel / span) * span - driftMargin
                    pyv = c.cy + c.ampY * sin(t * TWO_PI * c.fy1 / base + c.phase)
                }
            }
            if (abs(pxv - smoothedX[i]) > 0.5f) smoothedX[i] = pxv
            smoothedX[i] += (pxv - smoothedX[i]) * 0.04f
            smoothedY[i] += (pyv - smoothedY[i]) * 0.04f
        }

        configs.forEachIndexed { index, config ->
            val nearness = sin(TWO_PI * t / config.depthPeriod + config.phase)
            val parallaxStrength = config.depth * 45f * (1f + 0.4f * nearness)
            val centerX = smoothedX[index] * width + tiltX * parallaxStrength
            val centerY = smoothedY[index] * height + tiltY * parallaxStrength
            val spinPhase = TWO_PI * t / config.spinPeriod + config.phase
            val swell = 0.85f * config.spinPeriod / TWO_PI * sin(spinPhase)
            val angleX = config.rotSpeeds.x * 0.0004f * (t + swell)
            val angleY = config.rotSpeeds.y * 0.0003f * (t + swell)
            val angleZ = config.rotSpeeds.z * 0.0002f * (t + swell)
            val alpha = 0.20f * (1f + 0.25f * nearness)
            val color = palette.colors[config.colorIdx.coerceIn(0, 2)]
            drawSolid(
                canvas, config.solidType.def, angleX, angleY, angleZ, centerX, centerY,
                config.scale * density * (1f + 0.18f * nearness), color, alpha,
            )
        }
    }

    private fun drawSolid(
        canvas: Canvas, solid: SolidDef, angleX: Float, angleY: Float, angleZ: Float,
        cx: Float, cy: Float, scale: Float, color: Int, alpha: Float,
    ) {
        val cosX = cos(angleX)
        val sinX = sin(angleX)
        val cosY = cos(angleY)
        val sinY = sin(angleY)
        val cosZ = cos(angleZ)
        val sinZ = sin(angleZ)
        solid.vertices.forEachIndexed { i, v ->
            val y1 = v.y * cosX - v.z * sinX
            val z1 = v.y * sinX + v.z * cosX
            val x2 = v.x * cosY + z1 * sinY
            val z2 = -v.x * sinY + z1 * cosY
            rx[i] = x2 * cosZ - y1 * sinZ
            ry[i] = x2 * sinZ + y1 * cosZ
            rz[i] = z2
            val perspective = 2000f / (2000f + (4f + z2) * 70f)
            px[i] = cx + rx[i] * scale * perspective
            py[i] = cy + ry[i] * scale * perspective
        }
        var visible = 0
        solid.faces.forEachIndexed { f, idx ->
            val a = idx[0]
            val b = idx[1]
            val c = idx[2]
            val e1x = rx[b] - rx[a]
            val e1y = ry[b] - ry[a]
            val e1z = rz[b] - rz[a]
            val e2x = rx[c] - rx[a]
            val e2y = ry[c] - ry[a]
            val e2z = rz[c] - rz[a]
            val nx = e1y * e2z - e1z * e2y
            val ny = e1z * e2x - e1x * e2z
            val nz = e1x * e2y - e1y * e2x
            if (nz >= 0f) return@forEachIndexed
            val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
            var depth = 0f
            for (i in idx) depth += rz[i]
            faceDepth[f] = depth / idx.size
            faceLight[f] = ((nx * -0.45f + ny * -0.55f + nz * -0.70f) / len).coerceAtLeast(0f)
            var j = visible
            while (j > 0 && faceDepth[order[j - 1]] < faceDepth[f]) {
                order[j] = order[j - 1]
                j--
            }
            order[j] = f
            visible++
        }
        for (k in 0 until visible) {
            val f = order[k]
            val idx = solid.faces[f]
            path.rewind()
            path.moveTo(px[idx[0]], py[idx[0]])
            for (i in 1 until idx.size) path.lineTo(px[idx[i]], py[idx[i]])
            path.close()
            facePaint.color = withAlpha(color, alpha * (0.12f + 0.42f * faceLight[f]))
            canvas.drawPath(path, facePaint)
        }
        for (e in solid.edgeStarts.indices) {
            val a = solid.edgeStarts[e]
            val b = solid.edgeEnds[e]
            val avgZ = (rz[a] + rz[b]) * 0.5f
            val tt = ((1f - avgZ) * 0.5f).coerceIn(0f, 1f)
            edgePaint.color = withAlpha(color, (alpha * 0.15f + tt * alpha * 0.85f).coerceIn(0f, 1f))
            canvas.drawLine(px[a], py[a], px[b], py[b], edgePaint)
        }
    }
}

// ------------------------------------------------------------------------------------------ snow

private class SnowBackground(palette: BackgroundPalette, density: Float) : BackgroundRenderer(palette, density) {
    override val parallaxSensitivity = 0.2f

    private class Flake(
        val x: Float, val initialProgress: Float, val fallSpeed: Int, val swayAmplitude: Float,
        val swayFrequency: Float, val size: Float, val rotationSpeed: Int, val rotationDirection: Float,
        val initialRotation: Float, val swayPhaseOffset: Float, val seed: Float, val depth: Float, val layer: Int,
    )

    private val snowColor = if (palette.dark) Color.WHITE else 0xFF4A5F7A.toInt()
    private val flakeBitmaps = listOf(
        snowflake(40, snowColor, 0),
        snowflake(30, snowColor, 1),
        snowflake(20, snowColor, 2),
    )
    private val bokeh = bokehBitmap(40, snowColor)
    private val flakes = List(56) {
        val depth = Random.nextFloat()
        val layer = when {
            depth > 0.66f -> 0
            depth > 0.33f -> 1
            else -> 2
        }
        Flake(
            x = Random.nextFloat(),
            initialProgress = Random.nextFloat(),
            fallSpeed = when (layer) {
                0 -> 15000 + Random.nextInt(5000)
                1 -> 22000 + Random.nextInt(6000)
                else -> 30000 + Random.nextInt(8000)
            },
            swayAmplitude = when (layer) {
                0 -> 0.04f + Random.nextFloat() * 0.03f
                1 -> 0.03f + Random.nextFloat() * 0.02f
                else -> 0.02f + Random.nextFloat() * 0.015f
            },
            swayFrequency = 1.2f + Random.nextFloat() * 1.0f,
            size = when (layer) {
                0 -> 0.75f + Random.nextFloat() * 0.35f
                1 -> 0.6f + Random.nextFloat() * 0.25f
                else -> 0.45f + Random.nextFloat() * 0.2f
            },
            rotationSpeed = 8000 + Random.nextInt(22000),
            rotationDirection = if (Random.nextBoolean()) 1f else -1f,
            initialRotation = Random.nextFloat() * 360f,
            swayPhaseOffset = Random.nextFloat() * 2f * PI.toFloat(),
            seed = Random.nextFloat() * 1000f,
            depth = depth,
            layer = layer,
        )
    }.sortedBy { it.depth }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val src = Rect()
    private val dst = RectF()

    private fun fract(value: Float) = value - floor(value)

    override fun draw(canvas: Canvas, width: Float, height: Float, t: Float, tiltX: Float, tiltY: Float) {
        val globalTime = t % 120000f
        val fadeDuration = 2000f
        val cycleFade = when {
            globalTime < fadeDuration -> globalTime / fadeDuration
            globalTime > 120000f - fadeDuration -> (120000f - globalTime) / fadeDuration
            else -> 1f
        }
        val wave = 0.65f * sin(globalTime * 2f * PI.toFloat() / 24000f) + 0.35f * sin(globalTime * 2f * PI.toFloat() / 8000f + 1.3f)
        val gust = wave * abs(wave)

        for (flake in flakes) {
            val timeProgress = globalTime / flake.fallSpeed
            val travel = flake.initialProgress + timeProgress
            val fallProgress = travel % 1f
            val pass = floor(travel)
            val column = fract(sin(pass * 12.9898f + flake.seed) * 43758.547f)
            val meltAt = 0.4f + (1f - 0.4f) * fract(sin(pass * 78.233f + flake.seed) * 12543.123f).pow(1.4f)
            val fadeIn = (fallProgress / 0.12f).coerceIn(0f, 1f)
            val fadeOut = ((meltAt - fallProgress) / 0.12f).coerceIn(0f, 1f)
            val life = min(fadeIn, fadeOut).let { it * it * (3f - 2f * it) }
            if (life <= 0f) continue

            val swayPhase = timeProgress * 2f * PI.toFloat() * flake.swayFrequency + flake.swayPhaseOffset
            val sway = sin(swayPhase) * flake.swayAmplitude
            val rotation = (flake.rotationDirection * timeProgress * 360000f / flake.rotationSpeed + flake.initialRotation) % 360f
            val parallaxStrength = flake.depth * 40f
            val wind = gust * (0.03f + 0.07f * flake.depth)
            val baseX = (fract(flake.x + column) + sway + wind) * width + tiltX * parallaxStrength
            val baseY = fallProgress * (height + 100f) - 50f + tiltY * parallaxStrength
            val centerX = when {
                baseX < -50f -> baseX + width + 100f
                baseX > width + 50f -> baseX - width - 100f
                else -> baseX
            }
            val bitmap = if (flake.layer == 2) bokeh else flakeBitmaps[flake.layer]
            val drawSize = bitmap.width.toFloat() * flake.size
            val depthAlpha = 0.35f + (flake.depth * 0.55f)
            val edgeFade = when {
                baseY < 0f -> ((baseY + 50f) / 50f).coerceIn(0f, 1f)
                baseY > height -> ((height + 50f - baseY) / 50f).coerceIn(0f, 1f)
                else -> 1f
            }
            val finalAlpha = depthAlpha * (0.7f + flake.size * 0.3f) * edgeFade * cycleFade * life
            if (finalAlpha > 0.01f && baseY > -50f && baseY < height + 50f) {
                canvas.save()
                canvas.translate(centerX, baseY)
                canvas.rotate(rotation)
                paint.alpha = (finalAlpha.coerceIn(0f, 1f) * 255).roundToInt()
                src.set(0, 0, bitmap.width, bitmap.height)
                val half = (drawSize / 2).toInt().toFloat()
                dst.set(-half, -half, -half + drawSize.toInt(), -half + drawSize.toInt())
                canvas.drawBitmap(bitmap, src, dst, paint)
                canvas.restore()
            }
        }
    }

    /** Re-NekoBox createDetailedSnowflakeBitmap: [detail] 0 HIGH, 1 MEDIUM, 2 LOW */
    private fun snowflake(size: Int, color: Int, detail: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            strokeCap = Paint.Cap.ROUND
            style = Paint.Style.STROKE
        }
        val center = size / 2f
        val mainRadius = size / 2.2f
        when (detail) {
            0 -> {
                val branchRadius = mainRadius * 0.4f
                for (i in 0..5) {
                    val angle = (i * 60f) * (PI / 180f).toFloat()
                    val endX = center + cos(angle) * mainRadius
                    val endY = center + sin(angle) * mainRadius
                    paint.strokeWidth = size / 15f
                    canvas.drawLine(center, center, endX, endY, paint)
                    paint.strokeWidth = size / 25f
                    for (j in 1..2) {
                        val branchStart = j / 3f
                        val branchX = center + cos(angle) * mainRadius * branchStart
                        val branchY = center + sin(angle) * mainRadius * branchStart
                        val leftAngle = angle - PI.toFloat() / 4
                        canvas.drawLine(branchX, branchY, branchX + cos(leftAngle) * branchRadius, branchY + sin(leftAngle) * branchRadius, paint)
                        val rightAngle = angle + PI.toFloat() / 4
                        canvas.drawLine(branchX, branchY, branchX + cos(rightAngle) * branchRadius, branchY + sin(rightAngle) * branchRadius, paint)
                    }
                    paint.style = Paint.Style.FILL
                    canvas.drawCircle(endX, endY, size / 20f, paint)
                    paint.style = Paint.Style.STROKE
                }
                paint.style = Paint.Style.FILL
                val hexRadius = size / 8f
                val hexPath = Path()
                for (i in 0..5) {
                    val hexAngle = (i * 60f) * (PI / 180f).toFloat()
                    val x = center + cos(hexAngle) * hexRadius
                    val y = center + sin(hexAngle) * hexRadius
                    if (i == 0) hexPath.moveTo(x, y) else hexPath.lineTo(x, y)
                }
                hexPath.close()
                canvas.drawPath(hexPath, paint)
            }
            1 -> {
                val branchRadius = mainRadius * 0.25f
                for (i in 0..5) {
                    val angle = (i * 60f) * (PI / 180f).toFloat()
                    val endX = center + cos(angle) * mainRadius
                    val endY = center + sin(angle) * mainRadius
                    paint.strokeWidth = size / 18f
                    canvas.drawLine(center, center, endX, endY, paint)
                    paint.strokeWidth = size / 30f
                    val branchX = center + cos(angle) * mainRadius * 0.5f
                    val branchY = center + sin(angle) * mainRadius * 0.5f
                    val leftAngle = angle - PI.toFloat() / 3
                    canvas.drawLine(branchX, branchY, branchX + cos(leftAngle) * branchRadius, branchY + sin(leftAngle) * branchRadius, paint)
                    val rightAngle = angle + PI.toFloat() / 3
                    canvas.drawLine(branchX, branchY, branchX + cos(rightAngle) * branchRadius, branchY + sin(rightAngle) * branchRadius, paint)
                }
                paint.style = Paint.Style.FILL
                canvas.drawCircle(center, center, size / 12f, paint)
            }
            else -> {
                paint.strokeWidth = size / 20f
                for (i in 0..5) {
                    val angle = (i * 60f) * (PI / 180f).toFloat()
                    canvas.drawLine(center, center, center + cos(angle) * mainRadius, center + sin(angle) * mainRadius, paint)
                }
                paint.style = Paint.Style.FILL
                canvas.drawCircle(center, center, size / 15f, paint)
            }
        }
        return bitmap
    }

    private fun bokehBitmap(size: Int, color: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val center = size / 2f
        Canvas(bitmap).drawCircle(center, center, center, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                center, center, center,
                intArrayOf(color, withAlpha(color, 0.6f), Color.TRANSPARENT),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP,
            )
        })
        return bitmap
    }
}

// ------------------------------------------------------------------------------------------ halloween

private class HalloweenBackground(palette: BackgroundPalette, density: Float) : BackgroundRenderer(palette, density) {
    override val parallaxSensitivity = 0.2f

    private class Bat(
        val startProgress: Float, val crossings: Int, val leftward: Boolean, val baseY: Float, val bobs: Int,
        val bobAmplitude: Float, val bobPhase: Float, val flaps: Int, val flapPhase: Float, val depth: Float,
    )

    private class Lantern(val x: Float, val bobs: Int, val bobPhase: Float, val flickers: Int, val depth: Float)

    private val batColor = if (palette.dark) 0xFF9C7FC4.toInt() else 0xFF3B2A4F.toInt()
    private val moonColor = if (palette.dark) 0xFFFFCC80.toInt() else 0xFFFFA726.toInt()
    private val moonAlpha = if (palette.dark) 0.5f else 0.4f
    private val lanternAlpha = if (palette.dark) 0.35f else 0.3f
    private val pumpkin = 0xFFF57C00.toInt()
    private val pumpkinShade = 0xFFE65100.toInt()
    private val pumpkinStem = 0xFF5D4037.toInt()
    private val lanternGlow = 0xFFFFD54F.toInt()
    private val cycleMs = 120000f

    private val bats = List(12) {
        val depth = Random.nextFloat()
        Bat(
            startProgress = Random.nextFloat(),
            crossings = 6 + (depth * 6).toInt(),
            leftward = Random.nextBoolean(),
            baseY = 0.08f + Random.nextFloat() * 0.6f,
            bobs = 20 + Random.nextInt(20),
            bobAmplitude = 0.01f + Random.nextFloat() * 0.02f,
            bobPhase = Random.nextFloat() * 2f * PI.toFloat(),
            flaps = 420 + Random.nextInt(180),
            flapPhase = Random.nextFloat() * 2f * PI.toFloat(),
            depth = depth,
        )
    }.sortedBy { it.depth }
    private val lanterns = listOf(0.12f, 0.38f, 0.64f, 0.88f).map { x ->
        Lantern(
            x = x + (Random.nextFloat() - 0.5f) * 0.08f,
            bobs = 24 + Random.nextInt(12),
            bobPhase = Random.nextFloat() * 2f * PI.toFloat(),
            flickers = 600 + Random.nextInt(300),
            depth = 0.4f + Random.nextFloat() * 0.6f,
        )
    }
    private val batPath = Path()
    private val facePath = Path()
    private val paint = fill()
    private val oval = RectF()

    private fun glow(canvas: Canvas, cx: Float, cy: Float, radius: Float, color: Int) {
        if (radius <= 0f) return
        paint.shader = RadialGradient(cx, cy, radius, intArrayOf(color, Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, radius, paint)
        paint.shader = null
    }

    override fun draw(canvas: Canvas, width: Float, height: Float, t: Float, tiltX: Float, tiltY: Float) {
        val cycle = (t % cycleMs) / cycleMs
        val moonRadius = min(width, height) * 0.09f
        val moonX = width * 0.78f + tiltX * 8f
        val moonY = height * 0.14f + tiltY * 8f
        glow(canvas, moonX, moonY, moonRadius * 3.5f, withAlpha(moonColor, moonAlpha * 0.45f))
        paint.color = withAlpha(moonColor, moonAlpha)
        canvas.drawCircle(moonX, moonY, moonRadius, paint)
        paint.color = withAlpha(Color.BLACK, 0.06f)
        canvas.drawCircle(moonX - moonRadius * 0.3f, moonY - moonRadius * 0.2f, moonRadius * 0.22f, paint)
        paint.color = withAlpha(Color.BLACK, 0.05f)
        canvas.drawCircle(moonX + moonRadius * 0.35f, moonY + moonRadius * 0.3f, moonRadius * 0.15f, paint)

        for (bat in bats) {
            val span = (24f + bat.depth * 36f) * density
            val progress = (bat.startProgress + cycle * bat.crossings) % 1f
            val travel = progress * (width + span * 2f) - span
            val bob = sin(2f * PI.toFloat() * cycle * bat.bobs + bat.bobPhase) * bat.bobAmplitude * height
            val parallaxStrength = bat.depth * 40f
            val x = (if (bat.leftward) width - travel else travel) + tiltX * parallaxStrength
            val y = bat.baseY * height + bob + tiltY * parallaxStrength
            if (y < -span || y > height + span) continue
            val flap = sin(2f * PI.toFloat() * cycle * bat.flaps + bat.flapPhase)
            drawBat(canvas, x, y, span, flap, withAlpha(batColor, 0.3f + bat.depth * 0.5f))
        }

        for (lantern in lanterns) {
            val radius = (20f + lantern.depth * 14f) * density
            val bob = sin(2f * PI.toFloat() * cycle * lantern.bobs + lantern.bobPhase) * radius * 0.25f
            val parallaxStrength = lantern.depth * 30f
            val cx = lantern.x * width + tiltX * parallaxStrength
            val cy = height - radius * 2.2f + bob + tiltY * parallaxStrength
            val flicker = 0.8f + 0.2f * sin(2f * PI.toFloat() * cycle * lantern.flickers)
            drawLantern(canvas, cx, cy, radius, lanternAlpha, flicker)
        }
    }

    private fun drawBat(canvas: Canvas, cx: Float, cy: Float, s: Float, flap: Float, color: Int) {
        val tipY = -flap * s * 0.3f
        val path = batPath
        path.rewind()
        path.moveTo(0f, -s * 0.08f)
        path.lineTo(s * 0.1f, -s * 0.05f)
        path.quadTo(s * 0.3f, -s * 0.12f + tipY * 0.5f, s * 0.5f, tipY)
        path.quadTo(s * 0.42f, tipY * 0.4f + s * 0.02f, s * 0.34f, s * 0.06f + tipY * 0.3f)
        path.quadTo(s * 0.26f, tipY * 0.2f, s * 0.18f, s * 0.09f)
        path.quadTo(s * 0.1f, s * 0.04f, 0f, s * 0.12f)
        path.quadTo(-s * 0.1f, s * 0.04f, -s * 0.18f, s * 0.09f)
        path.quadTo(-s * 0.26f, tipY * 0.2f, -s * 0.34f, s * 0.06f + tipY * 0.3f)
        path.quadTo(-s * 0.42f, tipY * 0.4f + s * 0.02f, -s * 0.5f, tipY)
        path.quadTo(-s * 0.3f, -s * 0.12f + tipY * 0.5f, -s * 0.1f, -s * 0.05f)
        path.close()
        path.moveTo(-s * 0.06f, -s * 0.06f)
        path.lineTo(-s * 0.05f, -s * 0.15f)
        path.lineTo(-s * 0.01f, -s * 0.08f)
        path.close()
        path.moveTo(s * 0.06f, -s * 0.06f)
        path.lineTo(s * 0.05f, -s * 0.15f)
        path.lineTo(s * 0.01f, -s * 0.08f)
        path.close()
        path.offset(cx, cy)
        paint.color = color
        canvas.drawPath(path, paint)
    }

    private fun drawLantern(canvas: Canvas, cx: Float, cy: Float, r: Float, alpha: Float, glowLevel: Float) {
        val faceAlpha = (alpha * glowLevel).coerceIn(0f, 1f)
        glow(canvas, cx, cy, r * 2.6f, withAlpha(lanternGlow, (0.22f * glowLevel).coerceIn(0f, 1f)))
        val ribW = r * 1.3f
        val ribH = r * 1.6f
        paint.color = withAlpha(pumpkinShade, alpha)
        oval.set(cx - r * 0.45f - ribW / 2f, cy - ribH / 2f, cx - r * 0.45f + ribW / 2f, cy + ribH / 2f)
        canvas.drawOval(oval, paint)
        oval.set(cx + r * 0.45f - ribW / 2f, cy - ribH / 2f, cx + r * 0.45f + ribW / 2f, cy + ribH / 2f)
        canvas.drawOval(oval, paint)
        paint.color = withAlpha(pumpkin, alpha)
        oval.set(cx - r * 0.6f, cy - r * 0.8f, cx + r * 0.6f, cy + r * 0.8f)
        canvas.drawOval(oval, paint)
        paint.color = withAlpha(pumpkinStem, alpha)
        canvas.drawRect(cx - r * 0.08f, cy - r * 1.0f, cx + r * 0.08f, cy - r * 0.7f, paint)

        val face = facePath
        face.rewind()
        face.moveTo(cx - r * 0.42f, cy - r * 0.05f)
        face.lineTo(cx - r * 0.26f, cy - r * 0.38f)
        face.lineTo(cx - r * 0.1f, cy - r * 0.05f)
        face.close()
        face.moveTo(cx + r * 0.1f, cy - r * 0.05f)
        face.lineTo(cx + r * 0.26f, cy - r * 0.38f)
        face.lineTo(cx + r * 0.42f, cy - r * 0.05f)
        face.close()
        face.moveTo(cx - r * 0.5f, cy + r * 0.15f)
        face.lineTo(cx - r * 0.25f, cy + r * 0.28f)
        face.lineTo(cx - r * 0.12f, cy + r * 0.18f)
        face.lineTo(cx, cy + r * 0.3f)
        face.lineTo(cx + r * 0.12f, cy + r * 0.18f)
        face.lineTo(cx + r * 0.25f, cy + r * 0.28f)
        face.lineTo(cx + r * 0.5f, cy + r * 0.15f)
        face.lineTo(cx + r * 0.3f, cy + r * 0.5f)
        face.lineTo(cx - r * 0.3f, cy + r * 0.5f)
        face.close()
        paint.color = withAlpha(lanternGlow, faceAlpha)
        canvas.drawPath(face, paint)
    }
}

// ------------------------------------------------------------------------------------------ fireworks

private class FireworksBackground(palette: BackgroundPalette, density: Float) : BackgroundRenderer(palette, density) {
    override val parallaxSensitivity = 0.2f

    private val maxRockets = 6
    private val sparksPerBurst = 64
    private val maxSparks = sparksPerBurst * 10
    private val streakMinSpeed = 0.08f
    private val flashDuration = 0.3f
    private val rocketGravity = 0.6f
    private val sparkGravity = 0.16f
    private val sparkDrag = 1.3f

    private val colors = if (palette.dark) {
        intArrayOf(0xFFFFD54F.toInt(), 0xFFFF6E6E.toInt(), 0xFF64FFDA.toInt(), 0xFFB388FF.toInt(), 0xFF82B1FF.toInt(), Color.WHITE)
    } else {
        intArrayOf(0xFFE0A000.toInt(), 0xFFD32F2F.toInt(), 0xFF00897B.toInt(), 0xFF7B1FA2.toInt(), 0xFF1E63D6.toInt(), 0xFF455A64.toInt())
    }
    private val rocketColor = if (palette.dark) 0xFFFFF3D6.toInt() else 0xFF6D4C41.toInt()

    private var aspect = 2f
    private val rocketAlive = BooleanArray(maxRockets)
    private val rocketX = FloatArray(maxRockets)
    private val rocketY = FloatArray(maxRockets)
    private val rocketVy = FloatArray(maxRockets)
    private val rocketDepth = FloatArray(maxRockets)
    private val rocketColorIndex = IntArray(maxRockets)
    private val sparkX = FloatArray(maxSparks)
    private val sparkY = FloatArray(maxSparks)
    private val sparkVx = FloatArray(maxSparks)
    private val sparkVy = FloatArray(maxSparks)
    private val sparkLife = FloatArray(maxSparks)
    private val sparkMaxLife = FloatArray(maxSparks)
    private val sparkDepth = FloatArray(maxSparks)
    private val sparkColor = IntArray(maxSparks)
    private val flashLeft = FloatArray(maxRockets)
    private val flashX = FloatArray(maxRockets)
    private val flashY = FloatArray(maxRockets)
    private val flashDepth = FloatArray(maxRockets)
    private val flashColor = IntArray(maxRockets)
    private var sparkCursor = 0
    private var nextLaunchIn = 0.4f

    private val fillPaint = fill()
    private val linePaint = stroke().apply { strokeCap = Paint.Cap.ROUND }

    override fun step(scaledMs: Float) {
        val dt = scaledMs / 1000f
        if (dt <= 0f) return
        nextLaunchIn -= dt
        if (nextLaunchIn <= 0f) {
            launch()
            nextLaunchIn = 0.6f + Random.nextFloat() * 0.7f
        }
        for (i in 0 until maxRockets) {
            if (flashLeft[i] > 0f) flashLeft[i] -= dt
            if (!rocketAlive[i]) continue
            rocketVy[i] += rocketGravity * dt
            rocketY[i] += rocketVy[i] * dt
            if (rocketVy[i] >= 0f) {
                rocketAlive[i] = false
                burst(rocketX[i], rocketY[i], rocketDepth[i], rocketColorIndex[i])
                flashLeft[i] = flashDuration
                flashX[i] = rocketX[i]
                flashY[i] = rocketY[i]
                flashDepth[i] = rocketDepth[i]
                flashColor[i] = rocketColorIndex[i]
            }
        }
        val drag = (1f - sparkDrag * dt).coerceAtLeast(0f)
        for (i in 0 until maxSparks) {
            if (sparkLife[i] <= 0f) continue
            sparkLife[i] -= dt
            sparkVx[i] *= drag
            sparkVy[i] = sparkVy[i] * drag + sparkGravity * dt
            sparkX[i] += sparkVx[i] * dt
            sparkY[i] += sparkVy[i] * dt
        }
    }

    private fun launch() {
        val slot = (0 until maxRockets).firstOrNull { !rocketAlive[it] } ?: return
        val startY = aspect + 0.02f
        val peakY = aspect * (0.12f + Random.nextFloat() * 0.33f)
        rocketAlive[slot] = true
        rocketX[slot] = 0.12f + Random.nextFloat() * 0.76f
        rocketY[slot] = startY
        rocketVy[slot] = -sqrt(2f * rocketGravity * (startY - peakY))
        rocketDepth[slot] = 0.4f + Random.nextFloat() * 0.6f
        rocketColorIndex[slot] = Random.nextInt(colors.size)
    }

    private fun burst(x: Float, y: Float, depth: Float, color: Int) {
        val speed = (0.32f + Random.nextFloat() * 0.14f) * (0.7f + depth * 0.5f)
        val accent = if (Random.nextFloat() < 0.35f) Random.nextInt(colors.size) else color
        repeat(sparksPerBurst) { n ->
            val i = sparkCursor
            sparkCursor = (sparkCursor + 1) % maxSparks
            val angle = (n + Random.nextFloat() * 0.6f) / sparksPerBurst * 2f * PI.toFloat()
            val sparkSpeed = speed * (0.3f + 0.75f * sqrt(Random.nextFloat()))
            sparkX[i] = x
            sparkY[i] = y
            sparkVx[i] = cos(angle) * sparkSpeed
            sparkVy[i] = sin(angle) * sparkSpeed
            sparkMaxLife[i] = 1.3f + Random.nextFloat() * 0.7f
            sparkLife[i] = sparkMaxLife[i]
            sparkDepth[i] = depth
            sparkColor[i] = if (n % 3 == 0) accent else color
        }
    }

    override fun draw(canvas: Canvas, width: Float, height: Float, t: Float, tiltX: Float, tiltY: Float) {
        aspect = height / width
        val sparkRadius = 2.2f * density

        for (i in 0 until maxRockets) {
            if (!rocketAlive[i]) continue
            val parallax = rocketDepth[i] * 30f
            val hx = rocketX[i] * width + tiltX * parallax
            val hy = rocketY[i] * width + tiltY * parallax
            val trail = (-rocketVy[i] * 0.06f).coerceAtLeast(0f) * width
            linePaint.shader = null
            linePaint.color = withAlpha(rocketColor, 0.6f)
            linePaint.strokeWidth = sparkRadius
            canvas.drawLine(hx, hy, hx, hy + trail, linePaint)
            fillPaint.color = withAlpha(rocketColor, 0.9f)
            canvas.drawCircle(hx, hy, sparkRadius * 1.1f, fillPaint)
        }

        for (i in 0 until maxRockets) {
            val flash = flashLeft[i] / flashDuration
            if (flash <= 0f) continue
            val parallax = flashDepth[i] * 30f
            val cx = flashX[i] * width + tiltX * parallax
            val cy = flashY[i] * width + tiltY * parallax
            val radius = width * 0.14f * (1.4f - flash * 0.4f)
            if (radius <= 0f) continue
            fillPaint.shader = RadialGradient(
                cx, cy, radius,
                intArrayOf(withAlpha(colors[flashColor[i]], 0.35f * flash), Color.TRANSPARENT), null,
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(cx, cy, radius, fillPaint)
            fillPaint.shader = null
        }

        for (i in 0 until maxSparks) {
            val life = sparkLife[i]
            if (life <= 0f) continue
            val fade = (life / sparkMaxLife[i]).pow(1.3f)
            val crackle = if (fade < 0.35f) 0.55f + 0.45f * sin(life * 60f + i) else 1f
            val alpha = (fade * crackle).coerceIn(0f, 1f)
            if (alpha < 0.02f) continue
            val parallax = sparkDepth[i] * 30f
            val x = sparkX[i] * width + tiltX * parallax
            val y = sparkY[i] * width + tiltY * parallax
            val color = colors[sparkColor[i]]
            val radius = sparkRadius * (0.6f + 0.6f * sparkDepth[i])
            val vx = sparkVx[i]
            val vy = sparkVy[i]
            if (vx * vx + vy * vy > streakMinSpeed * streakMinSpeed) {
                linePaint.color = withAlpha(color, alpha * 0.6f)
                linePaint.strokeWidth = radius * 1.2f
                canvas.drawLine(x - vx * 0.05f * width, y - vy * 0.05f * width, x, y, linePaint)
            }
            fillPaint.color = withAlpha(color, alpha)
            canvas.drawCircle(x, y, radius, fillPaint)
        }
    }
}
