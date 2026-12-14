#version 150
// Emissive particles into the half-float HDR buffer (see HdrFx): radiance = texture * vertex colour * Intensity.
// The buffer has no depth attachment; fragments behind the scene are discarded against the world's depth texture.
uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform vec4 ColorModulator;
uniform int MaskType;
uniform float Intensity;
in vec2 texCoord0;
in vec4 vertexColor;
out vec4 fragColor;
void main() {
    if (gl_FragCoord.z > texelFetch(Sampler1, ivec2(gl_FragCoord.xy), 0).r) discard;
    vec4 texel = texture(Sampler0, texCoord0);
    vec4 tint = vertexColor * ColorModulator;
    float opacity = texel.a * tint.a;
    vec2 p = (MaskType == 2 ? fract(texCoord0 * 2.0) : texCoord0) * 2.0 - 1.0;
    if (MaskType == 1 || MaskType == 2)
        opacity *= 1.0 - smoothstep(0.48, 0.99, dot(p, p));
    if (MaskType == 3)
        opacity *= 1.0 - smoothstep(0.48, 1.0, abs(p.y));
    if (opacity < 0.00196) discard;
    fragColor = vec4(texel.rgb * tint.rgb * opacity * Intensity, opacity);
}
