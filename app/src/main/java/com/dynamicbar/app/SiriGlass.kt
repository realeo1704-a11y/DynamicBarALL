package com.dynamicbar.app

import android.annotation.TargetApi
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/**
 * The matter Siri is made of since iOS 27: black at the top, clear glass towards the bottom, and
 * light where the two meet. While someone speaks the light parts into red, green and blue, each a
 * band of its own between two moving edges; where bands lie over each other their colours add up.
 * Shape, light and springs were taken from Apple's own film (WWDC26, Platforms State of the Union).
 */
class SiriGlass(private val pt: Float) {

    val box = RectF()
    /** How far the rounding of a corner reaches along each side, and how full it is: 2 is an ellipse. */
    var roundX = 0f
    var roundY = 0f
    var full = 2f

    /** Where the light lies, from 0 at the top to 1 at the bottom, and how far it hangs through in the middle. */
    var horizon = 0.6f
    /** How loud it is, 0 to 1, and how bright the thin line of light is when it is quiet. */
    var loud = 0f
    var calm = 0f
    /** How high a band can get, in points. */
    var swing = 16f
    /** 0 is black all the way down, 1 is clear glass below the light. */
    var clear = 0f
    /** The height at the bottom that lets the light through, in points; 0 for the dome, whose lower half is all glass. */
    var foot = 0f
    /** Seconds; it runs faster while someone speaks. */
    var time = 0f

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { blendMode = BlendMode.PLUS }
    /** Phones before Android 13, and any that will not take the shader, get plain drawing instead. */
    private val shade = if (Build.VERSION.SDK_INT >= 33) runCatching { Lens() }.getOrNull() else null
    private val outline = Path()
    private val band = Path()

    /** What is on the screen behind, to be seen through the glass. Without it the glass is plain. */
    var behind: Bitmap? = null
        set(value) {
            field = value
            shade?.see(value)
        }
    /** How much of [behind] shows; it arrives a moment after the glass does. */
    var seen = 0f

    private fun hang() = (1.5f + 6f * sin(time * 0.8f + 1.2f)) * pt

    fun drawGlass(canvas: Canvas, alpha: Float) {
        val shade = shade
        if (shade != null && canvas.isHardwareAccelerated) {
            shade.aim(this, 0f, alpha)
            // The shadow reaches further than the glass.
            val more = 40 * pt
            canvas.drawRect(box.left - more, box.top - more, box.right + more, box.bottom + more, shade.paint)
            return
        }
        trace(outline)
        val h = box.height()
        val at = box.top + h * horizon
        val a = (255 * alpha).toInt()
        paint.shader = if (foot > 0) LinearGradient(0f, box.bottom - foot * pt, 0f, box.bottom, a shl 24, (a * (1 - 0.75f * clear)).toInt() shl 24, Shader.TileMode.CLAMP)
        else LinearGradient(0f, box.top + h * 0.3f, 0f, box.bottom, intArrayOf(a shl 24, (a * (1 - 0.4f * clear)).toInt() shl 24, (a * (1 - 0.85f * clear)).toInt() shl 24), floatArrayOf(0f, ((at - box.top) / h - 0.3f).coerceIn(0.05f, 0.6f) / 0.7f, 1f), Shader.TileMode.CLAMP)
        canvas.drawPath(outline, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = pt
        paint.color = 0xFFFFFFFF.toInt().withAlpha(0.35f * alpha * clear)
        canvas.drawPath(outline, paint)
        paint.style = Paint.Style.FILL
    }

    fun drawLight(canvas: Canvas, alpha: Float) {
        if (loud < 0.004f && calm < 0.004f) return
        val shade = shade
        if (shade != null && canvas.isHardwareAccelerated) {
            shade.aim(this, 1f, alpha)
            canvas.drawRect(box.left - 1, box.top - 1, box.right + 1, box.bottom + 1, shade.light)
            return
        }
        trace(outline)
        canvas.save()
        canvas.clipPath(outline)
        val half = box.width() / 2
        val y0 = box.top + box.height() * horizon
        for (c in 0..2) {
            band.rewind()
            for (k in 0..80) {
                val i = if (k <= 40) k else 80 - k
                val x = i / 20f - 1
                val env = cos(x * PI.toFloat() / 2).coerceAtLeast(0f).pow(1.4f)
                val lift = loud * swing * pt * env * edge(c, x, k <= 40) + (0.7f + 0.5f * c) * calm * env * pt * 0.8f
                val y = y0 + hang() * (1 - x * x) * (if (foot > 0) 0f else 1f) + if (k <= 40) -lift else lift
                if (k == 0) band.moveTo(box.centerX() + x * half, y) else band.lineTo(box.centerX() + x * half, y)
            }
            band.close()
            glow.color = COLORS[c].withAlpha(alpha * max(loud.coerceAtMost(0.25f) * 4, calm) * 0.9f)
            canvas.drawPath(band, glow)
        }
        canvas.restore()
    }

    /** How far the upper or the lower edge of a band is from the light, 0 to 1. The shader does the same. */
    private fun edge(c: Int, x: Float, up: Boolean): Float {
        val lean = (c - 1) * 0.45f * sin(time * 2.1f + x * 1.7f) + 0.17f * sin(time * 1.5f + c * 1.3f - x * 2.2f)
        val thick = 0.55f + 0.15f * sin(time * 1.4f + c * 1.7f - x * 1.2f)
        return if (up) thick + lean else thick - lean
    }

    /** The shape as a path: for clipping what is written on it, and for phones without the shader. */
    fun trace(into: Path) {
        into.rewind()
        val rx = min(roundX, box.width() / 2)
        val ry = min(roundY, box.height() / 2)
        for (k in 0 until 96) {
            val a = 2 * PI.toFloat() * (k + 0.5f) / 96
            val c = cos(a)
            val s = sin(a)
            val x = box.centerX() + sign(c) * (box.width() / 2 - rx + rx * abs(c).pow(2 / full))
            val y = box.centerY() + sign(s) * (box.height() / 2 - ry + ry * abs(s).pow(2 / full))
            if (k == 0) into.moveTo(x, y) else into.lineTo(x, y)
        }
        into.close()
    }

    @TargetApi(33)
    private class Lens {
        private val shader = RuntimeShader(SOURCE)
        private val bright = RuntimeShader(SOURCE)
        val paint = Paint().apply { shader = this@Lens.shader }
        val light = Paint().apply { shader = bright }

        init { see(null) }

        fun see(bitmap: Bitmap?) {
            val image = bitmap ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            for (s in listOf(shader, bright)) s.setInputShader("behind", BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix()) })
        }

        fun aim(g: SiriGlass, pass: Float, alpha: Float) {
            val s = if (pass > 0) bright else shader
            s.setFloatUniform("box", g.box.left, g.box.top, g.box.right, g.box.bottom)
            s.setFloatUniform("bend", min(g.roundX, g.box.width() / 2), min(g.roundY, g.box.height() / 2), g.full, g.pt)
            s.setFloatUniform("sky", g.horizon, if (g.foot > 0) 0f else g.hang(), g.foot * g.pt, g.clear)
            s.setFloatUniform("voice", g.loud, g.calm, g.swing * g.pt, g.time)
            s.setFloatUniform("mode", pass, alpha, if (g.behind != null) g.seen else 0f, 0f)
            // A changed uniform only counts once the shader is set again.
            if (pass > 0) light.shader = s else paint.shader = s
        }
    }

    internal companion object {
        private val COLORS = intArrayOf(0xFFFF1B3A.toInt(), 0xFF12D61F.toInt(), 0xFF1238FF.toInt())

        const val SOURCE = """
uniform shader behind;
uniform float4 box;    // left, top, right, bottom
uniform float4 bend;   // reach of a corner along x and y, its fullness, a point in pixels
uniform float4 sky;    // height of the light 0..1, how far it hangs, clear height at the foot, clearness
uniform float4 voice;  // loudness, thin line, height of a band in pixels, seconds
uniform float4 mode;   // 0 glass 1 light, strength, how much of what is behind shows

const float3 RED = float3(1.0, 0.10, 0.22);
const float3 GREEN = float3(0.07, 0.84, 0.12);
const float3 BLUE = float3(0.07, 0.22, 1.0);

// Distance to the edge, below 0 inside, and the way out.
float3 field(float2 p) {
    float2 c = (box.xy + box.zw) * 0.5;
    float2 h = (box.zw - box.xy) * 0.5;
    float2 s = float2(p.x < c.x ? -1.0 : 1.0, p.y < c.y ? -1.0 : 1.0);
    float2 a = abs(p - c);
    float2 q = a - (h - bend.xy);
    if (q.x > 0.0 && q.y > 0.0) {
        float2 r = q / bend.xy;
        float n = bend.z;
        float f = pow(pow(r.x, n) + pow(r.y, n), 1.0 / n);
        float2 g = float2(pow(r.x, n - 1.0) / bend.x, pow(r.y, n - 1.0) / bend.y) * pow(max(f, 0.001), 1.0 - n);
        float l = max(length(g), 0.00001);
        return float3((f - 1.0) / l, g / l * s);
    }
    if (q.x / bend.x > q.y / bend.y) return float3(a.x - h.x, s.x, 0.0);
    return float3(a.y - h.y, 0.0, s.y);
}

// Middle and half height of a band. Red and blue part to opposite sides of green, as in a prism.
float lean(float c, float x) { return (c - 1.0) * 0.45 * sin(voice.w * 2.1 + x * 1.7) + 0.17 * sin(voice.w * 1.5 + c * 1.3 - x * 2.2); }
float thick(float c, float x) { return 0.55 + 0.15 * sin(voice.w * 1.4 + c * 1.7 - x * 1.2); }

half4 main(float2 p) {
    float pt = bend.w;
    float3 f = field(p);
    float inside = clamp(0.5 - f.x, 0.0, 1.0);
    float w = box.z - box.x;
    float tall = box.w - box.y;
    float x = clamp((p.x - (box.x + box.z) * 0.5) / (w * 0.5), -1.0, 1.0);
    float line = box.y + tall * sky.x + sky.y * (1.0 - x * x);
    float dy = p.y - line;
    float depth = -f.x;

    if (mode.x > 0.5) {
        // The light.
        float env = pow(max(cos(x * 1.5708), 0.0), sky.z > 0.0 ? 1.5 : 1.8);
        float loud = voice.x;
        float soft = pt * mix(2.8, 1.7, clamp(loud * 3.0, 0.0, 1.0));
        float reach = loud * voice.z * env;
        float3 lit = float3(0.0);
        float ends = smoothstep(1.0, 0.86, abs(x));
        for (int i = 0; i < 3; i++) {
            float c = float(i);
            float m = lean(c, x);
            float t = thick(c, x);
            float up = reach * (t + m) + pt * 0.35;
            float dn = reach * (t - m) + pt * 0.35;
            float on = smoothstep(-soft, soft, dy + up) * smoothstep(-soft, soft, dn - dy);
            // The edges of a band are a little fainter than its middle.
            on *= mix(0.80, 1.0, smoothstep(0.0, 0.5, env)) * ends;
            lit += on * (i == 0 ? RED : (i == 1 ? GREEN : BLUE));
        }
        lit *= clamp(loud * 5.0, 0.0, 1.0);
        // The thin line of a quiet moment, blue above and warm below.
        float wide = exp(-pow(abs(x) / 0.46, 2.0));
        float3 thin = float3(
            exp(-pow(abs(dy - pt * 1.2) / (pt * 2.9), 1.5)),
            exp(-pow(abs(dy) / (pt * 2.9), 1.5)),
            exp(-pow(abs(dy + pt * 1.2) / (pt * 2.9), 1.5)));
        float haze = exp(-abs(dy) / (pt * (dy < 0.0 ? 10.0 : 6.0))) * 0.36;
        lit += (thin * 1.05 + haze * float3(0.75, 0.88, 1.0)) * wide * voice.y;
        // It runs out along the rim on both sides.
        float side = smoothstep(0.70, 0.98, abs(x)) * exp(-pow(abs(dy) / (pt * 15.0), 2.0)) * smoothstep(pt * (1.5 + 4.5 * exp(-abs(dy) / (pt * 5.0))), 0.0, depth);
        float3 hue = 0.62 + 0.38 * float3(sin(voice.w * 1.7 + x), sin(voice.w * 2.1 + 2.0 + x * 1.5), sin(voice.w * 2.4 + 4.0 - x));
        if (sky.z <= 0.0) lit += side * hue * clamp(loud * 3.0, 0.0, 1.0);
        lit = clamp(lit, 0.0, 1.0) * inside * mode.y * (sky.z > 0.0 ? 0.86 : 1.0);
        return half4(half3(lit), half(max(lit.r, max(lit.g, lit.b)) * (sky.z > 0.0 ? 0.62 : 0.9)));
    }

    // The shadow around it, a little lower than the shape itself.
    float3 below = field(p - float2(0.0, 5.0 * pt));
    float shadow = 0.20 * exp(-max(below.x, 0.0) / (9.0 * pt)) * mode.y;

    // How black it is here.
    float v = (p.y - box.y) / tall;
    float black;
    if (sky.z > 0.0) {
        float up = (box.w - p.y) / sky.z;
        black = smoothstep(0.0, 1.0, up);
        // The sides let some light in as well, towards the foot.
        black = min(black, 1.0 - 0.55 * smoothstep(7.0 * pt, 0.0, depth) * smoothstep(2.6, 0.6, up));
    } else {
        float at = (line - box.y) / tall;
        float near = smoothstep(0.30, at, v);
        black = v < at ? 1.0 - near * mix(0.34, 0.62, smoothstep(0.35, 0.95, abs(x))) : 0.42 * (1.0 - smoothstep(at, at + 0.20, v)) + 0.05;
        black = mix(black, 0.55 * (1.0 - smoothstep(at, 1.0, v)) + 0.02, v < at ? 0.0 : 0.25);
    }
    black = mix(1.0, black, sky.w);

    // The glass bends what is behind it, most of all near the rim, where it even turns it over.
    float2 c = (box.xy + box.zw) * 0.5;
    float rim = pow(1.0 - clamp(depth / (20.0 * pt), 0.0, 1.0), 2.6);
    float2 from = p + (p - c) * float2(0.16, 0.12) - f.yz * rim * 30.0 * pt;
    float3 seen = float3(
        behind.eval(from + f.yz * rim * 1.6 * pt).r,
        behind.eval(from).g,
        behind.eval(from - f.yz * rim * 1.6 * pt).b);
    float haze = 0.07 * smoothstep(0.2, 1.0, v);
    seen = mix(seen, float3(1.0), haze) * 0.95;
    float3 color = seen * (1.0 - black);
    float cover = mix(max(black, 0.10), 1.0, mode.z);
    color *= mode.z;

    // A bright rim below, faint above.
    float edge = smoothstep(1.35 * pt, 0.2 * pt, depth) * mix(0.07, 0.80, smoothstep(0.1, 1.0, f.z)) * sky.w;
    edge *= sky.z > 0.0 ? smoothstep(0.5, 1.0, v) : 1.0;
    color = mix(color, float3(1.0), edge);
    cover = max(cover, edge);

    float a = cover * inside * mode.y;
    return half4(half3(color * inside * mode.y), half(a + shadow * (1.0 - inside)));
}
"""
    }
}
