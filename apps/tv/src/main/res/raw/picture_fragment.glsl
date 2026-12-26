precision highp float;
varying highp vec2 uv;
uniform sampler2D uVideo;
uniform vec2 uStep;
// Contrast, saturation, warmth and midtone lift. Zero is neutral.
uniform vec4 uColor;
uniform float uDetail;
const vec3 luma = vec3(0.2126, 0.7152, 0.0722);

float lightAt(vec2 p) {
    return dot(texture2D(uVideo, p).rgb, luma);
}
void main() {
    vec3 src = texture2D(uVideo, uv).rgb;
    float y = dot(src, luma);
    float detail = 0.0;
    if (uDetail != 0.0) {
        vec2 dx = vec2(uStep.x, 0.0);
        vec2 dy = vec2(0.0, uStep.y);
        float average = 0.25 * (lightAt(uv - dx) + lightAt(uv + dx)
                              + lightAt(uv - dy) + lightAt(uv + dy));
        float edge = y - average;
        // Limit halos at high-contrast edges and avoid sharpening low-level noise.
        detail = uDetail * clamp(edge, -0.075, 0.075) * smoothstep(0.003, 0.027, abs(edge));
    }
    float mid = 4.0 * y * (1.0 - y);
    float tone = mid * (uColor.x * (y - 0.5) + uColor.w);
    vec3 rgb = src + (src - y) * uColor.y + tone + detail;
    rgb *= vec3(1.0 + uColor.z * 0.3, 1.0, 1.0 - uColor.z);
    gl_FragColor = vec4(clamp(rgb, 0.0, 1.0), 1.0);
}
