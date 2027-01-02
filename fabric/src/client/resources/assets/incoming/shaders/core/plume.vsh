#version 330
#extension GL_ARB_separate_shader_objects : require
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
layout(location=0) in vec3 Position;
layout(location=1) in vec4 Color;
layout(location=2) in vec2 UV0;
layout(location=3) in ivec2 UV1;
layout(location=4) in ivec2 UV2;
layout(location=5) in vec3 Normal;

layout(location=0) out vec3 boundary;
layout(location=1) flat out vec3 eye;
layout(location=2) flat out vec4 material;
layout(location=3) flat out float age;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    boundary = Normal;
    eye = vec3(UV0, float(UV1.x) / 128.0);
    material = Color;
    age = float(UV1.y) / 32.0;
}
