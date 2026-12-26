attribute vec4 aPosition;
varying highp vec2 uv;
void main() {
    gl_Position = aPosition;
    uv = aPosition.xy * 0.5 + 0.5;
}
