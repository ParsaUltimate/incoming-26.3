#version 330
#extension GL_ARB_separate_shader_objects : require
layout(location=0) in vec3 boundary;
layout(location=1) flat in vec3 eye;
layout(location=2) flat in vec4 material;
layout(location=3) flat in float age;
layout(location=0) out vec4 fragColor;

float hash3(vec3 p) {
    p = fract(p * vec3(0.1031, 0.11369, 0.13787));
    p += dot(p, p.yxz + 19.19);
    return fract((p.x + p.y) * p.z);
}

float plumeNoise(vec3 p) {
    vec3 i = floor(p), f = fract(p);
    f = f*f*(3.0-2.0*f);
    vec4 v = vec4(hash3(i),hash3(i+vec3(1,0,0)),hash3(i+vec3(0,1,0)),hash3(i+vec3(1,1,0)));
    i.z += 1.0;
    v = mix(v, vec4(hash3(i),hash3(i+vec3(1,0,0)),hash3(i+vec3(0,1,0)),hash3(i+vec3(1,1,0))), f.z);
    vec2 row = mix(v.xz, v.yw, f.x);
    return mix(row.x,row.y,f.y);
}

float density(vec3 p, int kind) {
    p *= 1.23;
    float radius = length(p.xz);
    float crossSection = (radius-material.r) / max(0.035, 1.0-material.r);
    float d = length(vec2(crossSection,p.y));
    if (kind == 2) d = max(radius / (0.61+0.47*p.y*p.y), abs(p.y));
    if (d > 1.21) return 0.0;
    vec3 q = p*4.8;
    q.y -= age * (kind == 2 ? 0.95 : 0.21);
    q.xz += p.xz * sin(2.6*p.y-age*0.42) * 0.75;
    float n = 0.66*plumeNoise(q) + 0.25*plumeNoise(q.yzx*2.31) + 0.09*plumeNoise(q.zxy*5.51);
    return (1.0-smoothstep(0.60,1.05,d+0.68*(n-0.5))) * (0.36+0.64*n);
}

void main() {
    vec3 dir = normalize(boundary - eye);
    vec3 inv = 1.0 / mix(dir,vec3(0.000001),lessThan(abs(dir),vec3(0.000001)));
    vec3 a = (-1.0-eye)*inv, b = (1.0-eye)*inv;
    vec3 nearT = min(a,b), farT = max(a,b);
    float t0 = max(0.0,max(nearT.x,max(nearT.y,nearT.z)));
    float t1 = min(farT.x,min(farT.y,farT.z));
    if (t1 <= t0) discard;
    int kind = int(material.b * 3.0 + 0.5);
    float stepSize = (t1-t0)/24.0;
    float trans = 1.0;
    vec3 light = vec3(0.0);
    vec3 p = eye + dir * (t0 + stepSize * (0.25 + 0.5*hash3(vec3(floor(gl_FragCoord.xy),1.0))));
    for (int i=0; i<24; ++i) {
        float rho = density(p,kind);
        if (rho > 0.01) {
            float cover = density(p+vec3(0.085,0.16,-0.045),kind);
            float sun = exp(-2.8*cover);
            float alpha = 1.0-exp(-rho * stepSize * (kind == 3 ? 4.0 : 9.0));
            vec3 ash = mix(vec3(0.18,0.145,0.135),vec3(0.96,0.91,0.81),
                           (0.65*sun + 0.25 + 0.10*p.y)*(kind >= 2 ? 0.68 : 1.0));
            float glow = material.g*(0.52 + rho);
            vec3 emission = vec3(1.65*glow,0.84*glow*glow,0.42*pow(glow,4.0));
            light += trans*alpha*(ash + emission);
            trans *= 1.0-alpha;
            if (trans < 0.015) break;
        }
        p += dir*stepSize;
    }
    if (trans > 0.997) discard;
    fragColor = vec4(light/(1.0-trans), (1.0-trans)*material.a);
}
