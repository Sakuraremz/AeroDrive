#version 150

// Speed warp (Mach 20+): the edges of the view bend and shimmer like air heated past its limits, the centre stays
// clear. Radial stretch (tunnel), travelling heat-haze ripples, a slow swirl, chromatic fringes and a radial smear.

uniform sampler2D DiffuseSampler;
uniform vec2 InSize;
uniform float Strength; // 0 = off, 1 = full (Mach 50), a little more beyond
uniform float Phase;    // seconds, continuous

in vec2 texCoord;
out vec4 fragColor;

float hash(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
float noise(vec2 p) {
    vec2 i = floor(p), f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + vec2(1, 0)), u.x), mix(hash(i + vec2(0, 1)), hash(i + vec2(1, 1)), u.x), u.y);
}

void main() {
    float aspect = InSize.x / InSize.y;
    vec2 p = texCoord - 0.5;
    vec2 q = vec2(p.x * aspect, p.y);
    float r = length(q);
    float ang = atan(q.y, q.x);
    float s = Strength;
    // weight: nothing in the middle, full toward the rim
    float e = smoothstep(0.16, 0.78, r);
    float e2 = e * e;

    // 1. tunnel: the rim is pulled outward (samples taken further in), stronger with speed
    float stretch = 1.0 - s * 0.10 * e2;
    // 2. heat haze: rings running outward plus noise that streams past
    float t = Phase;
    float ring = sin(r * 46.0 - t * 9.0 + noise(vec2(ang * 3.0, t * 0.7)) * 4.0);
    float n = noise(vec2(ang * 9.0 + t * 0.3, r * 14.0 - t * 4.5)) - 0.5;
    float haze = (ring * 0.55 + n * 1.6) * 0.010 * s * e;
    // 3. slow swirl, the faster the more it twists
    float swirl = s * 0.06 * e2 * sin(t * 0.9);
    float ca = cos(ang + swirl), sa = sin(ang + swirl);
    vec2 dir = vec2(ca, sa);
    float rr = r * stretch + haze;
    vec2 qd = dir * rr;
    vec2 uv = vec2(qd.x / aspect, qd.y) + 0.5;

    // 4. chromatic fringes along the radius + 5. a short radial smear
    vec2 radial = normalize(q + 1e-5);
    radial = vec2(radial.x / aspect, radial.y);
    float fringe = 0.006 * s * e2;
    vec3 col = vec3(0.0);
    float wsum = 0.0;
    for (int i = 0; i < 5; i++) {
        float k = float(i) / 4.0;
        float w = 1.0 - k * 0.6;
        vec2 o = -radial * k * 0.018 * s * e2;
        col.r += texture(DiffuseSampler, clamp(uv + o + radial * fringe, 0.0, 1.0)).r * w;
        col.g += texture(DiffuseSampler, clamp(uv + o, 0.0, 1.0)).g * w;
        col.b += texture(DiffuseSampler, clamp(uv + o - radial * fringe, 0.0, 1.0)).b * w;
        wsum += w;
    }
    col /= wsum;
    // a cold glow where space bends the hardest
    col = mix(col, col * 0.85 + vec3(0.55, 0.7, 1.0) * 0.25, clamp(s * e2 * 0.35 * (0.6 + 0.4 * ring), 0.0, 0.5));
    fragColor = vec4(col, 1.0);
}
