package com.example.tuner432

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Współdzielone ID sesji audio (usługa -> wizualizator w UI). */
object AudioSession {
    @Volatile var id = 0
}

/**
 * Cymatyka na płycie KWADRATOWEJ (figura Chladniego):
 * jasność = |Σ [cos(aπu)cos(bπv) + cos(bπu)cos(aπv)]|, ciemne linie = węzły.
 * Mody (a,b) rosną z częstotliwością -> wzór zmienia się jak realne cymatics.
 */
class CymaticsView @JvmOverloads constructor(
    ctx: Context, attrs: AttributeSet? = null
) : View(ctx, attrs) {

    private val nb = 56
    private val bands = FloatArray(nb)

    private val g = 110
    private lateinit var uu: FloatArray
    private lateinit var vv: FloatArray
    private lateinit var pixels: IntArray
    private var field: Bitmap? = null

    private val bg = 0xFF0A0C1E.toInt()
    private var phase = 0f

    private val clip = Path()
    private val dst = RectF()
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    fun updateFft(fft: ByteArray) {
        val bins = fft.size / 2
        if (bins < nb) return
        val per = bins / nb
        for (i in 0 until nb) {
            var m = 0f
            val start = i * per
            for (j in 0 until per) {
                val idx = (start + j) * 2
                if (idx + 1 < fft.size) {
                    val re = fft[idx].toFloat()
                    val im = fft[idx + 1].toFloat()
                    m += hypot(re, im)
                }
            }
            m /= per
            var vlv = (m / 90f).coerceIn(0f, 1f)
            vlv = sqrt(vlv)
            bands[i] = max(vlv, bands[i] * 0.84f)
        }
        postInvalidate()
    }

    fun decayIdle() {
        for (i in 0 until nb) bands[i] *= 0.90f
        postInvalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        val r = 28f
        clip.reset()
        clip.addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), r, r, Path.Direction.CW)
        uu = FloatArray(g * g)
        vv = FloatArray(g * g)
        pixels = IntArray(g * g)
        for (j in 0 until g) {
            val v = j / (g - 1f)
            for (i in 0 until g) {
                val idx = j * g + i
                uu[idx] = i / (g - 1f)
                vv[idx] = v
            }
        }
        field = Bitmap.createBitmap(g, g, Bitmap.Config.ARGB_8888)
    }

    private fun colorFor(t: Float): Int {
        val u = t.coerceIn(0f, 1f)
        val r: Int; val g2: Int; val b: Int
        when {
            u < 0.5f -> {
                val k = u / 0.5f
                r = (10 + (45 - 10) * k).toInt()
                g2 = (12 + (80 - 12) * k).toInt()
                b = (30 + (200 - 30) * k).toInt()
            }
            u < 0.8f -> {
                val k = (u - 0.5f) / 0.3f
                r = (45 + (130 - 45) * k).toInt()
                g2 = (80 + (160 - 80) * k).toInt()
                b = (200 + (255 - 200) * k).toInt()
            }
            else -> {
                val k = (u - 0.8f) / 0.2f
                r = (130 + (240 - 130) * k).toInt()
                g2 = (160 + (245 - 160) * k).toInt()
                b = 255
            }
        }
        return (0xFF shl 24) or (r shl 16) or (g2 shl 8) or b
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val bmp = field ?: return

        canvas.save()
        canvas.clipPath(clip)
        canvas.drawColor(bg)

        var sum = 0f; var peak = 0; var peakV = 0f
        val half = nb / 2
        for (i in 0 until nb) {
            sum += bands[i]
            if (i < half && bands[i] > peakV) { peakV = bands[i]; peak = i }
        }
        val energy = sum / nb
        val pf = peak.toFloat() / half

        // numery modów płyty kwadratowej
        val a0 = (1 + pf * 6f).toInt().coerceIn(1, 7)
        val b0 = (2 + pf * 5f).toInt().coerceIn(2, 8)
        val a1 = a0 + 2; val b1 = b0 + 1
        val a2 = a0 + 4; val b2 = b0 + 3
        val e0 = max(peakV, energy)
        val e1 = bands[half / 2]
        val e2 = bands[nb - 6]
        val norm = (e0 + e1 + e2 + 0.001f).toDouble()
        phase += 0.05f
        val ph = phase.toDouble()
        val pi = Math.PI

        for (idx in 0 until g * g) {
            val u = uu[idx].toDouble()
            val v = vv[idx].toDouble()
            val f =
                e0 * (Math.cos(a0 * pi * u + ph) * Math.cos(b0 * pi * v) +
                      Math.cos(b0 * pi * u) * Math.cos(a0 * pi * v + ph)) +
                e1 * (Math.cos(a1 * pi * u) * Math.cos(b1 * pi * v) +
                      Math.cos(b1 * pi * u) * Math.cos(a1 * pi * v)) +
                e2 * (Math.cos(a2 * pi * u - ph) * Math.cos(b2 * pi * v) +
                      Math.cos(b2 * pi * u) * Math.cos(a2 * pi * v - ph))
            var t = Math.abs(f) / (norm * 2.0)
            t = Math.pow(t, 1.4)
            pixels[idx] = colorFor(t.toFloat())
        }
        bmp.setPixels(pixels, 0, g, 0, 0, g, g)

        val side = min(w, h)
        val left = (w - side) / 2f
        val top = (h - side) / 2f
        dst.set(left, top, left + side, top + side)
        canvas.drawBitmap(bmp, null, dst, bmpPaint)

        canvas.restore()
    }
}
