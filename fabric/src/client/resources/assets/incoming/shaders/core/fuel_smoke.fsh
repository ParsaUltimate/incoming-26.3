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

// Integrate the original soot column optical depth through each oriented Gaussian tube.
void main() {
    vec3 dir = normalize(boundary - eye);
    vec3 inv = 1.0 / mix(dir,vec3(0.000001),lessThan(abs(dir),vec3(0.000001)));
    vec3 a = (-1.0-eye)*inv, b = (1.0-eye)*inv;
    vec3 lo = min(a,b), hi = max(a,b);
    float nearT = max(0.0,max(lo.x,max(lo.y,lo.z)));
    float farT = min(hi.x,min(hi.y,hi.z));
    if (nearT >= farT) discard;
    float tau = material.r / max(1.0/255.0,1.0-material.r);
    float aspect = material.b / max(1.0/255.0,1.0-material.b);
    float ds = (farT-nearT) / 16.0;
    float thickness = length(dir*vec3(1.0,1.0,aspect))*ds*2.75*0.39894228;
    vec3 p = eye + dir*(nearT+0.5*ds);
    float trans = 1.0;
    vec3 light = vec3(0.0);
    for (int i=0; i<16; i++) {
        vec3 q = vec3(p.xy, p.z*aspect)*3.5;
        q.z -= age*1.45;
        float n = 0.68*plumeNoise(q) + 0.32*plumeNoise(q.yzx*2.43);
        float r = length(p.xy);
        float rho = exp(-3.78125*r*r) * smoothstep(0.12,0.84,n) * 2.0;
        rho *= (1.0-smoothstep(0.74,1.0,r)) * (1.0-smoothstep(0.58,1.0,abs(p.z)));
        float alpha = 1.0-exp(-tau*thickness*rho);
        float glow = material.g*material.g;
        vec3 scatter = vec3(0.102,0.099,0.098) + vec3(0.20,0.205,0.21)*(1.0-trans*0.76)*(1.0-0.5*p.y);
        light += trans*alpha*(scatter + glow*vec3(1.0,0.38,0.065));
        trans *= 1.0-alpha;
        if (trans<0.01) break;
        p += dir*ds;
    }
    if (trans>0.998) discard;
    fragColor = vec4(light/(1.0-trans),1.0-trans);
}
