uniform sampler2D DiffuseSampler0;

uniform vec4 ColorModulator;
uniform vec2 BlackHoleCenter;
uniform float BlackHoleSize;

in vec2 texCoord;

out vec4 fragColor;

void main() {
    vec2 p = texCoord - BlackHoleCenter;
    float r = length(p);
    float R = BlackHoleSize;

    // Light bending: the background is pulled around the core
    float pull = (R * R) / (r * r + 0.0001);
    vec2 src = BlackHoleCenter + p * (1.0 + 0.6 * pull);
    vec3 col = texture(DiffuseSampler0, clamp(src, 0.0, 1.0)).rgb;

    // Black sphere
    if (r < R) {
        fragColor = vec4(0.0, 0.0, 0.0, 1.0);
        return;
    }

    // Thin bright photon ring
    float ring = exp(-pow((r - R * 1.35) / (R * 0.06), 2.0));
    col += vec3(1.0, 0.95, 0.85) * ring * 2.0;

    // Glowing disk around it
    float disk = exp(-pow((r - R * 2.4) / (R * 0.9), 2.0));
    col += vec3(1.0, 0.6, 0.25) * disk * 0.8;

    fragColor = vec4(col, 1.0);
}
