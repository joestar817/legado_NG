package io.legado.app.ui.book.read.page.effect

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build

/** 能用两张页面位图走 GPU 的特效。 */
interface BitmapPageEffect {
    fun drawWithBitmaps(
        canvas: Canvas,
        progress: Float,
        forward: Boolean,
        old: Bitmap,
        new: Bitmap,
        color: Int
    ): Boolean
}

/**
 * 在 [fallback]（纯 Canvas 实现）之外，追加一条 AGSL 着色器通道。
 *
 * 系统 ≥ 13（API 33）时用 GPU 单遍着色器；否则或无位图时回退到 [fallback]，
 * 保证老设备上依然可用。
 */
class GpuPageEffect(
    private val fallback: PageEffect,
    private val agsl: String,
    private val scale: Float = 1.2f
) : PageEffect, BitmapPageEffect {

    override val name: String get() = fallback.name

    override val durationScale: Float get() = scale

    private var renderer: Any? = null
    private var broken = false

    override fun draw(
        canvas: Canvas,
        progress: Float,
        forward: Boolean,
        width: Int,
        height: Int,
        bottom: PageEffect.Frame,
        top: PageEffect.Frame
    ) = fallback.draw(canvas, progress, forward, width, height, bottom, top)

    override fun drawWithBitmaps(
        canvas: Canvas,
        progress: Float,
        forward: Boolean,
        old: Bitmap,
        new: Bitmap,
        color: Int
    ): Boolean {
        if (broken || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        return try {
            val r = (renderer as? GpuShaderRenderer)
                ?: GpuShaderRenderer(agsl).also { renderer = it }
            r.draw(canvas, progress, forward, old, new, color)
            true
        } catch (e: Throwable) {
            // 着色器编译/绑定失败时退回 Canvas 实现，绝不崩
            broken = true
            renderer = null
            false
        }
    }
}

object GpuShaders {

    /** 水墨消散 —— 移植自 reader_ink_dissolve.frag */
    val INK: String = """
        uniform float2 uSize;
        uniform float uProgress;
        uniform float uForward;
        uniform float uOriginY;
        uniform float3 uPaperColor;
        uniform float4 uTint;
        uniform shader uOutgoing;
        uniform shader uIncoming;

        float hash(float2 p) {
            p = fract(p * float2(123.34, 456.21));
            p += dot(p, p + 45.32);
            return fract(p.x * p.y);
        }

        float noise(float2 p) {
            float2 i = floor(p);
            float2 f = fract(p);
            f = f * f * (3.0 - 2.0 * f);
            return mix(mix(hash(i), hash(i + float2(1.0, 0.0)), f.x),
                       mix(hash(i + float2(0.0, 1.0)), hash(i + float2(1.0)), f.x), f.y);
        }

        half4 main(float2 fragCoord) {
            float2 uv = fragCoord / uSize;
            float x = mix(1.0 - uv.x, uv.x, uForward);
            float envelope = sin(uProgress * 3.14159265);
            float t = uProgress * 1.6;
            float ragged = noise(float2(uv.y * 13.0, t))
                         - noise(float2(uOriginY * 13.0, t));
            float d = x - (1.12 - 1.24 * uProgress) + ragged * 0.052 * envelope;
            float2 suv = clamp(uv, float2(0.001), float2(0.999)) * uSize;
            half4 oldInk = uOutgoing.eval(suv);
            half4 newInk = uIncoming.eval(suv);
            float reveal = smoothstep(-0.017, 0.017, d);
            float wet = exp(-d * d / 0.0015) * envelope;
            half4 outp = mix(oldInk, newInk, reveal);
            outp.rgb = mix(outp.rgb, uTint.rgb, half(wet * uTint.a));
            return outp;
        }
    """.trimIndent()

    /** 柔边扫过 —— 移植自 reader_soft_wipe.frag */
    val SOFT_WIPE: String = """
        uniform float2 uSize;
        uniform float uProgress;
        uniform float uForward;
        uniform float uOriginY;
        uniform float3 uPaperColor;
        uniform float4 uTint;
        uniform shader uOutgoing;
        uniform shader uIncoming;

        half4 main(float2 fragCoord) {
            float2 uv = fragCoord / uSize;
            float x = mix(1.0 - uv.x, uv.x, uForward);
            float d = x - (1.12 - 1.24 * uProgress);
            float envelope = sin(uProgress * 3.14159265);
            float2 suv = clamp(uv, float2(0.001), float2(0.999)) * uSize;
            half4 oldPage = uOutgoing.eval(suv);
            half4 newPage = uIncoming.eval(suv);
            float reveal = smoothstep(-0.020, 0.020, d);
            half4 outp = mix(oldPage, newPage, reveal);
            float shadow = exp(-((d + 0.022) * (d + 0.022)) / 0.0010);
            float light = exp(-((d - 0.010) * (d - 0.010)) / 0.0009);
            outp.rgb *= half(1.0 - shadow * 0.035 * envelope);
            outp.rgb = mix(outp.rgb, uTint.rgb, half(light * 0.55 * uTint.a * (0.35 + envelope)));
            return outp;
        }
    """.trimIndent()

    /** 云雾消散 —— 移植自 reader_cloud_dissolve.frag */
    val CLOUD: String = """
        uniform float2 uSize;
        uniform float uProgress;
        uniform float uForward;
        uniform float uOriginY;
        uniform float3 uPaperColor;
        uniform float4 uTint;
        uniform shader uOutgoing;
        uniform shader uIncoming;

        float hash(float2 p) {
            p = fract(p * float2(123.34, 456.21));
            p += dot(p, p + 45.32);
            return fract(p.x * p.y);
        }

        float noise(float2 p) {
            float2 i = floor(p);
            float2 f = fract(p);
            f = f * f * (3.0 - 2.0 * f);
            return mix(mix(hash(i), hash(i + float2(1.0, 0.0)), f.x),
                       mix(hash(i + float2(0.0, 1.0)), hash(i + float2(1.0)), f.x), f.y);
        }

        half4 main(float2 fragCoord) {
            float2 uv = fragCoord / uSize;
            float x = mix(1.0 - uv.x, uv.x, uForward);
            float envelope = sin(uProgress * 3.14159265);
            float origin = 0.82 + (uOriginY - 0.82) * 0.35;
            float curvature = uSize.y / uSize.x * 0.55;
            float dist = length(float2(x - 1.12, (uv.y - origin) * curvature));
            float reach = length(float2(1.12, max(origin, 1.0 - origin) * curvature)) + 0.08;
            float d = mix(0.04, reach, uProgress) - dist;
            float lobes = noise(float2(uv.y * 9.0, uProgress * 1.2))
                        - noise(float2(uOriginY * 9.0, uProgress * 1.2));
            d += lobes * 0.095 * envelope;
            float2 suv = clamp(uv, float2(0.001), float2(0.999)) * uSize;
            half4 oldPage = uOutgoing.eval(suv);
            half4 newPage = uIncoming.eval(suv);
            float reveal = smoothstep(-0.030, 0.030, d);
            float fog = exp(-d * d / 0.0025) * envelope;
            half4 outp = mix(oldPage, newPage, reveal);
            outp.rgb = mix(outp.rgb, uTint.rgb, half(fog * uTint.a));
            float rim = exp(-((d + 0.030) * (d + 0.030)) / 0.0008);
            outp.rgb *= half(1.0 - rim * 0.045 * envelope);
            return outp;
        }
    """.trimIndent()
}
