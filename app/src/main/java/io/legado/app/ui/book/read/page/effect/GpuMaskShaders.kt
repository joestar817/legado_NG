package io.legado.app.ui.book.read.page.effect

/**
 * 其余特效的 AGSL 着色器。
 *
 * 设计原则：每个特效不仅「遮罩形状」不同，明暗、阴影、色彩处理也要不同，
 * 否则快速翻页时看上去都是同一条缝在扫，分不出区别。
 * 因此这里每个特效都用完整的 main，而不是套同一个模板。
 */
object GpuMaskShaders {

    private const val U = """
        uniform float2 uSize;
        uniform float uProgress;
        uniform float uForward;
        uniform float uOriginY;
        uniform float3 uPaperColor;
        uniform float4 uTint;
        uniform shader uOutgoing;
        uniform shader uIncoming;

        float hash21(float2 p) {
            p = fract(p * float2(123.34, 456.21));
            p += dot(p, p + 45.32);
            return fract(p.x * p.y);
        }

        float noise2(float2 p) {
            float2 i = floor(p);
            float2 f = fract(p);
            f = f * f * (3.0 - 2.0 * f);
            return mix(mix(hash21(i), hash21(i + float2(1.0, 0.0)), f.x),
                       mix(hash21(i + float2(0.0, 1.0)), hash21(i + float2(1.0)), f.x), f.y);
        }

        float fbm(float2 p) {
            return noise2(p) * 0.55 + noise2(p * 2.13) * 0.28 + noise2(p * 4.7) * 0.17;
        }
    """

    private fun full(body: String): String = U + "\n" + body

    // ---------------------------------------------------------------- 淡入淡出
    val FADE: String = full(
        """
        half4 main(float2 fragCoord) {
            float2 uv = fragCoord / uSize;
            float p = clamp(uProgress, 0.0, 1.0);
            float2 suv = clamp(uv, float2(0.001), float2(0.999)) * uSize;
            half4 oldPage = uOutgoing.eval(suv);
            half4 newPage = uIncoming.eval(suv);
            half4 outp = mix(oldPage, newPage, half(p));
            float env = sin(p * 3.14159265);
            outp.rgb = mix(outp.rgb, uTint.rgb, half(env * 0.18 * uTint.a));
            return outp;
        }
        """
    )

    // ---------------------------------------------------------------- 百叶窗
    val BLINDS: String = full(
        """
        half4 main(float2 fragCoord) {
            float2 uv = fragCoord / uSize;
            float p = clamp(uProgress, 0.0, 1.0);
            float2 suv = clamp(uv, float2(0.001), float2(0.999)) * uSize;
            half4 oldPage = uOutgoing.eval(suv);
            half4 newPage = uIncoming.eval(suv);
            float env = sin(p * 3.14159265);

            float bars = 14.0;
            float i = floor(uv.y * bars);
            float f = fract(uv.y * bars);
            float x = mix(1.0 - uv.x, uv.x, uForward);
            float local = clamp(p * 1.35 - (i / bars) * 0.35, 0.0, 1.0);
            float edge = local * 1.05 - 0.02;
            float m = 1.0 - smoothstep(edge, edge + 0.02, x);
            half4 outp = mix(oldPage, newPage, half(m));
            // 叶片弧面明暗 + 叶缝暗线
            float lit = 1.0 - abs(f - 0.5) * 2.0;
            outp.rgb *= half(0.70 + 0.30 * lit);
            float seam = smoothstep(0.0, 0.045, f) * smoothstep(1.0, 0.955, f);
            outp.rgb *= half(0.55 + 0.45 * seam);
            float eh = smoothstep(0.0, 0.10, m) * smoothstep(1.0, 0.90, m);
            outp.rgb = mix(outp.rgb, uTint.rgb, half(eh * 0.50 * uTint.a * env));
            return outp;
        }
        """
    )

    // ---------------------------------------------------------------- 卷边阴影
    val CURL: String = full(
        """
        half4 main(float2 fragCoord) {
            float2 uv = fragCoord / uSize;
            float p = clamp(uProgress, 0.0, 1.0);
            float2 suv = clamp(uv, float2(0.001), float2(0.999)) * uSize;
            half4 oldPage = uOutgoing.eval(suv);
            half4 newPage = uIncoming.eval(suv);
            float env = sin(p * 3.14159265);
            float x = mix(1.0 - uv.x, uv.x, uForward);

            // 圆弧边界：中间鼓、上下收
            float bow = (0.5 - abs(uv.y - 0.5)) * 0.16;
            float edge = p * 1.12 - 0.02 + bow;
            float m = 1.0 - smoothstep(edge - 0.006, edge + 0.006, x);
            half4 outp = mix(oldPage, newPage, half(m));
            // 弯起的纸面压出明暗
            float lift = clamp((edge - x) / 0.10, 0.0, 1.0) * (1.0 - m);
            outp.rgb *= half(1.0 - lift * 0.35 * env);
            // 卷边投在新页上的阴影
            float shadow = clamp((x - edge) / 0.07, 0.0, 1.0);
            shadow = (1.0 - shadow) * m;
            outp.rgb *= half(1.0 - shadow * 0.45 * env);
            // 卷边高光
            float rim = smoothstep(0.012, 0.0, abs(x - edge)) * env;
            outp.rgb = mix(outp.rgb, half3(1.0), half(rim * 0.35));
            outp.rgb = mix(outp.rgb, uTint.rgb, half(rim * 0.50 * uTint.a));
            return outp;
        }
        """
    )

    // ---------------------------------------------------------------- 纸纹灼边
    val BURN: String = full(
        """
        half4 main(float2 fragCoord) {
            float2 uv = fragCoord / uSize;
            float p = clamp(uProgress, 0.0, 1.0);
            float2 suv = clamp(uv, float2(0.001), float2(0.999)) * uSize;
            half4 oldPage = uOutgoing.eval(suv);
            half4 newPage = uIncoming.eval(suv);
            float env = sin(p * 3.14159265);
            float x = mix(1.0 - uv.x, uv.x, uForward);

            float n = fbm(float2(uv.y * 14.0, 3.0));
            float edge = p * 1.14 - 0.06 + (n - 0.5) * 0.09;
            float m = 1.0 - smoothstep(edge - 0.004, edge + 0.004, x);
            half4 outp = mix(oldPage, newPage, half(m));
            float d = x - edge;
            // 前沿外侧的焦黑带
            float charZone = smoothstep(0.09, 0.0, d) * step(0.0, d) * m;
            float charNoise = fbm(float2(uv.y * 26.0, 9.0));
            outp.rgb *= half(1.0 - charZone * (0.35 + 0.45 * charNoise) * env);
            // 余烬发光
            float ember = smoothstep(0.035, 0.0, abs(d)) * env;
            float hot = ember * (0.5 + 0.5 * fbm(float2(uv.y * 30.0, p * 6.0)));
            outp.rgb = mix(outp.rgb, uTint.rgb * 1.35, half(hot * 0.85 * max(uTint.a, 0.5)));
            outp.rgb += half3(uTint.rgb * hot * 0.25);
            return outp;
        }
        """
    )

    // ---------------------------------------------------------------- 雨滴滑落
    val RAIN: String = full(
        """
        half4 main(float2 fragCoord) {
            float2 uv = fragCoord / uSize;
            float p = clamp(uProgress, 0.0, 1.0);
            float2 suv = clamp(uv, float2(0.001), float2(0.999)) * uSize;
            half4 oldPage = uOutgoing.eval(suv);
            half4 newPage = uIncoming.eval(suv);
            float env = sin(p * 3.14159265);

            // 每一列一道自上而下的水痕
            float cols = 9.0;
            float ci = floor(uv.x * cols);
            float h = hash21(float2(ci, 3.7));
            float h2 = hash21(float2(ci, 8.1));
            float drop = p * (1.25 + h * 0.75) - h2 * 0.35;
            float m = 1.0 - smoothstep(drop - 0.05, drop + 0.05, uv.y);
            half4 outp = mix(oldPage, newPage, half(m));
            // 湿痕：水头下方新页偏暗
            float wet = smoothstep(drop + 0.22, drop, uv.y) * m;
            outp.rgb *= half(1.0 - wet * 0.18);
            // 水头高光
            float head = smoothstep(0.11, 0.0, abs(uv.y - drop)) * env;
            outp.rgb = mix(outp.rgb, half3(1.0), half(head * 0.45));
            outp.rgb = mix(outp.rgb, uTint.rgb, half(head * 0.55 * uTint.a));
            // 列缝柔和
            float colFade = smoothstep(0.0, 0.10, fract(uv.x * cols)) *
                            smoothstep(1.0, 0.90, fract(uv.x * cols));
            outp.rgb *= half(1.0 - (1.0 - colFade) * 0.06);
            return outp;
        }
        """
    )



    // ---------------------------------------------------------------- 缩放推进
    val ZOOM: String = full(
        """
        half4 main(float2 fragCoord) {
            float2 uv = fragCoord / uSize;
            float p = clamp(uProgress, 0.0, 1.0);
            float2 suv = clamp(uv, float2(0.001), float2(0.999)) * uSize;
            half4 oldPage = uOutgoing.eval(suv);
            float scale = mix(0.78, 1.0, p);
            float2 nuv = (uv - 0.5) / scale + 0.5;
            half4 newPage = uIncoming.eval(clamp(nuv, float2(0.001), float2(0.999)) * uSize);
            float alpha = clamp(p * 1.6, 0.0, 1.0);
            half4 outp = mix(oldPage, newPage, half(alpha));
            float env = sin(p * 3.14159265);
            // 新页四周投影
            float2 q = abs(nuv - 0.5) * 2.0;
            float outEdge = smoothstep(0.94, 1.02, max(q.x, q.y));
            outp.rgb *= half(1.0 - outEdge * 0.30 * env);
            float rim = smoothstep(0.06, 0.0, abs(max(q.x, q.y) - 1.0)) * env;
            outp.rgb = mix(outp.rgb, uTint.rgb, half(rim * 0.45 * uTint.a));
            return outp;
        }
        """
    )

    // ---------------------------------------------------------------- 撕纸
    val TEAR: String = full(
        """
        half4 main(float2 fragCoord) {
            float2 uv = fragCoord / uSize;
            float p = clamp(uProgress, 0.0, 1.0);
            float2 suv = clamp(uv, float2(0.001), float2(0.999)) * uSize;
            half4 oldPage = uOutgoing.eval(suv);
            half4 newPage = uIncoming.eval(suv);
            float env = sin(p * 3.14159265);
            float x = mix(1.0 - uv.x, uv.x, uForward);

            float coarse = noise2(float2(uv.y * 18.0, 5.0)) - 0.5;
            float fine = fract(uv.y * 64.0) - 0.5;
            float edge = p * 1.12 - 0.04 + coarse * 0.13 + fine * 0.016;
            float m = 1.0 - smoothstep(edge - 0.003, edge + 0.003, x);
            half4 outp = mix(oldPage, newPage, half(m));
            // 撕口露出的白纸纤维
            float fiber = smoothstep(0.014, 0.0, abs(x - edge)) * env;
            outp.rgb = mix(outp.rgb, half3(0.96, 0.95, 0.92), half(fiber * 0.75));
            // 撕影
            float shadow = smoothstep(0.05, 0.0, edge - x) * m;
            outp.rgb *= half(1.0 - shadow * 0.30 * env);
            outp.rgb = mix(outp.rgb, uTint.rgb, half(fiber * 0.35 * uTint.a));
            return outp;
        }
        """
    )


    // ---------------------------------------------------------------- 沙漏
    val HOURGLASS: String = full(
        """
        half4 main(float2 fragCoord) {
            float2 uv = fragCoord / uSize;
            float p = clamp(uProgress, 0.0, 1.0);
            float2 suv = clamp(uv, float2(0.001), float2(0.999)) * uSize;
            half4 oldPage = uOutgoing.eval(suv);
            half4 newPage = uIncoming.eval(suv);
            float env = sin(p * 3.14159265);

            // 中间先通，上下后通
            float t = abs(uv.y - 0.5) * 2.0;
            float local = clamp((p * 1.35 - t * 0.45) / 0.55, 0.0, 1.0);
            float halfw = local * 0.62;
            float m = 1.0 - smoothstep(halfw - 0.02, halfw + 0.02, abs(uv.x - 0.5));
            half4 outp = mix(oldPage, newPage, half(m));
            // 腰部渐细的暗边
            float d = abs(abs(uv.x - 0.5) - halfw);
            float rim = smoothstep(0.03, 0.0, d) * env;
            outp.rgb *= half(1.0 - rim * 0.35);
            outp.rgb = mix(outp.rgb, uTint.rgb, half(rim * 0.60 * uTint.a));
            return outp;
        }
        """
    )

    // ---------------------------------------------------------------- 雪花
    val SNOW: String = full(
        """
        half4 main(float2 fragCoord) {
            float2 uv = fragCoord / uSize;
            float p = clamp(uProgress, 0.0, 1.0);
            float2 suv = clamp(uv, float2(0.001), float2(0.999)) * uSize;
            half4 oldPage = uOutgoing.eval(suv);
            half4 newPage = uIncoming.eval(suv);
            float env = sin(p * 3.14159265);
            float x = mix(1.0 - uv.x, uv.x, uForward);

            // 不规则雪面前沿，毛糙带颗粒
            float n = fbm(float2(uv.y * 9.0, p * 2.0));
            float edge = p * 1.18 - 0.10 + (n - 0.5) * 0.22;
            float m = 1.0 - smoothstep(edge - 0.03, edge + 0.03, x);
            half4 outp = mix(oldPage, newPage, half(m));
            // 雪粒
            float grain = step(0.86, hash21(floor(fragCoord / 5.0)));
            float band = smoothstep(0.10, 0.0, abs(x - edge));
            outp.rgb = mix(outp.rgb, half3(0.97, 0.98, 1.0), half(grain * band * 0.55));
            outp.rgb *= half(1.0 - band * 0.15 * env);
            outp.rgb = mix(outp.rgb, uTint.rgb, half(band * 0.30 * uTint.a * env));
            return outp;
        }
        """
    )



    // ---------------------------------------------------------------- 翻牌
    val FLIP: String = full(
        """
        half4 main(float2 fragCoord) {
            float2 uv = fragCoord / uSize;
            float p = clamp(uProgress, 0.0, 1.0);
            float sy = max(abs(cos(p * 3.14159265)), 0.015);
            float2 suv = clamp(float2(uv.x, (uv.y - 0.5) / sy + 0.5),
                               float2(0.001), float2(0.999)) * uSize;
            half4 front = uOutgoing.eval(suv);
            half4 back = uIncoming.eval(suv);
            half4 outp = p < 0.5 ? front : back;
            // 立起来时整体压暗并叠色
            float standing = 1.0 - sy;
            outp.rgb *= half(1.0 - standing * 0.45);
            outp.rgb = mix(outp.rgb, uTint.rgb, half(standing * 0.45 * uTint.a));
            return outp;
        }
        """
    )





}
