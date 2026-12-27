package bk.launcher.lauso;

/** Value-only optical programs. Android adapters own effects, uniforms and resource lifetime. */
public final class GlassLensShader {
    private GlassLensShader() { }

    private static final String HEADER =
            "uniform shader content;\n" +
            "uniform float2 extent;\n" +
            "uniform float inset;\n" +
            "uniform float4 cornerRadii;\n" +
            "uniform float bevel;\n" +
            "uniform float refractAmount;\n" +
            "uniform float dispersion;\n" +
            "\n" +
            "float2 bounded(float2 p) {\n" +
            "    return clamp(p, float2(0.5), extent + float2(inset * 2.0 - 0.5));\n" +
            "}\n" +
            "\n" +
            "half4 main(float2 xy) {\n" +
            "    float2 halfSize = extent * 0.5;\n" +
            "    float2 p = xy - float2(inset) - halfSize;\n" +
            "    float r = p.y < 0.0\n" +
            "        ? (p.x < 0.0 ? cornerRadii.x : cornerRadii.y)\n" +
            "        : (p.x < 0.0 ? cornerRadii.w : cornerRadii.z);\n" +
            "    r = min(r, min(halfSize.x, halfSize.y));\n" +
            "    float2 q = abs(p) - (halfSize - float2(r));\n" +
            "    float2 outside = max(q, 0.0);\n" +
            "    float distance = length(outside) + min(max(q.x, q.y), 0.0) - r;\n" +
            "    float depth = max(-distance, 0.0);\n";

    private static final String NORMAL =
            "    float2 normal;\n" +
            "    float outsideLength = length(outside);\n" +
            "    if (outsideLength > 0.001) {\n" +
            "        normal = outside / outsideLength * sign(p);\n" +
            "    } else {\n" +
            "        normal = q.x > q.y ? float2(sign(p.x), 0.0) : float2(0.0, sign(p.y));\n" +
            "    }\n";

    private static final String SAMPLE =
            "    float2 bend = -normal * refractAmount * thickness;\n" +
            "    float2 uv = bounded(xy + bend);\n" +
            "    half4 center = content.eval(uv);\n";

    private static final String CHANNELS =
            "    // Three local channel samples, confined to the curved wall; the center stays single-pass.\n" +
            "    float2 spread = bend * dispersion * edge;\n" +
            "    half4 red = content.eval(bounded(uv + spread));\n" +
            "    half4 blue = content.eval(bounded(uv - spread));\n" +
            "    return half4(red.r, center.g, blue.b, max(center.a, max(red.a, blue.a)));\n" +
            "}\n";

    /** Established App optics; its assembled text remains unchanged. */
    public static final String SOURCE = HEADER +
            "    float edge = clamp(1.0 - depth / max(bevel, 1.0), 0.0, 1.0);\n" +
            "    if (edge <= 0.001) return content.eval(bounded(xy));\n" +
            "\n" + NORMAL +
            "    float thickness = sqrt(max(0.0, 1.0 - (1.0 - edge) * (1.0 - edge)));\n" + SAMPLE +
            "    if (edge < 0.08 || dispersion <= 0.001) return center;\n" +
            "\n" + CHANNELS;

    /** Menu curve has zero endpoint slopes; the adapter bounds refraction to prevent sample folding. */
    public static final String MENU_SOURCE = HEADER +
            "    float edge = clamp(1.0 - depth / max(bevel, 0.001), 0.0, 1.0);\n" +
            "    if (edge <= 0.0) return content.eval(bounded(xy));\n" +
            "\n" + NORMAL +
            "    float thickness = edge * edge * (3.0 - 2.0 * edge);\n" + SAMPLE +
            "    if (dispersion <= 0.001) return center;\n" +
            "\n" + CHANNELS;
}
