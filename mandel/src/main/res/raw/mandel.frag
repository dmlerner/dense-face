#version 300 es
// Float32 perturbation Mandelbrot with rebasing + distance estimate; colour = Palette.kt / colour.py.
precision highp float;
precision highp int;
precision highp sampler2D;

uniform sampler2D uRef;   // reference orbit, RG32F, N x 1
uniform int uRefLen;      // entries in the orbit
uniform int uMax;         // iteration cap
uniform float uPitch;     // complex-plane units per output pixel
uniform float uDePitch;   // the same per glow-reference pixel (face: 300 px disc), so the glow width is fixed
uniform vec3 uView;       // centre x, y in px; z = +1 for glReadPixels output (row 0 = image top), -1 on screen
uniform float uRadius;    // radius of the drawn disc in px
uniform vec2 uRot;        // cos, sin of the view angle
uniform vec3 uPal[8];
uniform vec4 uCol;        // CYCLE, FLOOR, PEAK, DE_FALLOFF
out vec4 outColor;

vec2 cmul(vec2 a, vec2 b) { return vec2(a.x * b.x - a.y * b.y, a.x * b.y + a.y * b.x); }

void main() {
    // row 0 of glReadPixels is the image top; on a window surface row 0 is the bottom
    vec2 p = vec2(gl_FragCoord.x - uView.x, (uView.y - gl_FragCoord.y) * uView.z);
    if (dot(p, p) > uRadius * uRadius) discard;
    vec2 dc = vec2(p.x * uRot.x - p.y * uRot.y, p.x * uRot.y + p.y * uRot.x) * uPitch;
    vec2 d = vec2(0.0);
    vec2 zz = vec2(0.0);
    vec2 D = vec2(0.0);   // dz/dc scaled by the glow pitch, so the distance comes out in reference pixels
    int m = 0;
    float res = -1.0;
    float de = 0.0;
    for (int n = 0; n < uMax; n++) {
        D = 2.0 * cmul(zz, D) + vec2(uDePitch, 0.0);
        vec2 Z = texelFetch(uRef, ivec2(m, 0), 0).rg;
        d = 2.0 * cmul(Z, d) + cmul(d, d) + dc;
        m++;
        zz = texelFetch(uRef, ivec2(m, 0), 0).rg + d;
        float a = dot(zz, zz);
        if (a > 1.0e6) {
            res = float(n + 1) - log2(0.5 * log(a));
            float r = sqrt(a);
            de = r * log(r) / length(D);
            break;
        }
        if (a < dot(d, d) || m == uRefLen - 1) {
            d = zz;
            m = 0;
        }
    }
    if (res < 0.0) { outColor = vec4(0.0, 0.0, 0.0, 1.0); return; }
    float t = fract(sqrt(res) * uCol.x);
    float pos = t * 7.0;
    float fi = floor(pos);
    int i = int(fi);
    float f = pos - fi;
    f = f * f * (3.0 - 2.0 * f);
    vec3 col = mix(uPal[i], uPal[i + 1], f);
    float k = 0.0;
    if (de > 1.0) k = clamp(log(de) / uCol.w, 0.0, 1.0);   // NaN/inf/<1 px -> brightest
    col *= (1.0 - (1.0 - uCol.y) * k) * uCol.z;
    outColor = vec4(clamp(col / 255.0, 0.0, 1.0), 1.0);
}
