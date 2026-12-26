// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
// Arcane Light Bridge — OpenGL 3.3+ Backend Binding (ABI v2.0: Iris 1.21.1 / Oculus 1.20.1 / macOS)
// Supports GLSL 120 (Bliss / BSL / MakeUp) AND GLSL 130/150/330/400+ (Complementary / Solas / Photon).
// Binds (strictly 2 samplers — safe for macOS 16-sampler limit):
//   - albLightTex: 64x8 GL_RGBA32F (8 KB) dynamic light + 8x6 Screen-Tile + 6x6 World-XZ Grid (arcanelight_bridge:dynamic/light_data)
//   - albVoxelTex: 256x130 GL_R8 (33.28 KB) 64x64x64 Toroidal 8-Y-bit-packed voxel atlas + 4x4x4 macro rows (128..129)

#ifndef ALB_BINDING_GLSL
#define ALB_BINDING_GLSL

uniform sampler2D albLightTex;
uniform sampler2D albVoxelTex;

vec4 albFetchVec4(int idx) {
    int row = idx / 64;
    int col = idx - row * 64;
#if __VERSION__ >= 130
    return texelFetch(albLightTex, ivec2(col, row), 0);
#else
    vec2 uv = vec2((float(col) + 0.5) / 64.0, (float(row) + 0.5) / 8.0);
    return texture2D(albLightTex, uv);
#endif
}

// Fetches one packed 8-Y-layer byte (exact integer 0.0..255.0) at toroidal coords tx, tz in [0..63], slabY in [0..7]
float albFetchVoxelSlabByte(int tx, int slabY, int tz) {
    int tileY = slabY / 4;
    int tileX = slabY - tileY * 4;
    int px = tileX * 64 + tx;
    int py = tileY * 64 + tz;
#if __VERSION__ >= 130
    float raw = texelFetch(albVoxelTex, ivec2(px, py), 0).r;
#else
    vec2 uv = vec2((float(px) + 0.5) / 256.0, (float(py) + 0.5) / 130.0);
    float raw = texture2D(albVoxelTex, uv).r;
#endif
    return floor(raw * 255.0 + 0.5);
}

// ABI v1.3+: Fetches one 4x4x4 macro-occupancy byte (8 macro-Y layers, 0.0..255.0) from rows 128..129
// mx, mz in [0..15], macroSlabY in [0..1] (0 = my 0..7, 1 = my 8..15)
float albFetchMacroSlabByte(int mx, int macroSlabY, int mz) {
    int px = mz * 16 + mx;
    int py = 128 + macroSlabY;
#if __VERSION__ >= 130
    float raw = texelFetch(albVoxelTex, ivec2(px, py), 0).r;
#else
    vec2 uv = vec2((float(px) + 0.5) / 256.0, (float(py) + 0.5) / 130.0);
    float raw = texture2D(albVoxelTex, uv).r;
#endif
    return floor(raw * 255.0 + 0.5);
}

// Tests bit [0..7] of an exact 8-bit integer float (0.0..255.0)
// GLSL 120 branch uses exact IEEE-754 power-of-2 multiplications (0 ULP error; avoids SFU exp2/rcp).
bool albTestByteBit(float byteVal, int bit) {
#if __VERSION__ >= 130
    return (int(byteVal + 0.5) & (1 << bit)) != 0;
#else
    float v = floor(byteVal + 0.5);
    int b = bit;
    if (b >= 4) { v *= 0.0625; b -= 4; }
    if (b >= 2) { v *= 0.25; b -= 2; }
    if (b >= 1) { v *= 0.5; }
    float shifted = floor(v);
    return (shifted - 2.0 * floor(shifted * 0.5)) > 0.5;
#endif
}

// Tests bit [0..23] of an exact 24-bit integer float stored in GL_RGBA32F (0.0..16777215.0)
// NOTE: Do NOT add +0.5 before int() cast because 16777215.0 + 0.5 rounds to 16777216.0 in IEEE-754 float32!
bool albTestMaskBit24(float maskVal, int bit) {
#if __VERSION__ >= 130
    return (int(maskVal) & (1 << bit)) != 0;
#else
    float v = maskVal;
    int b = bit;
    if (b >= 16) { v *= 0.00390625; v *= 0.00390625; b -= 16; }
    if (b >= 8) { v *= 0.00390625; b -= 8; }
    if (b >= 4) { v *= 0.0625; b -= 4; }
    if (b >= 2) { v *= 0.25; b -= 2; }
    if (b >= 1) { v *= 0.5; }
    float shifted = floor(v);
    return (shifted - 2.0 * floor(shifted * 0.5)) > 0.5;
#endif
}

// Checks single power-of-two feature flag bit in Slot 195.w (flagsVal in [0..255])
bool albHasFeatureFlag(float flagsVal, int bitIndex) {
#if __VERSION__ >= 130
    return (int(flagsVal + 0.5) & (1 << bitIndex)) != 0;
#else
    float v = floor(flagsVal + 0.5);
    int b = bitIndex;
    if (b >= 16) { v *= 0.00390625; v *= 0.00390625; b -= 16; }
    if (b >= 8) { v *= 0.00390625; b -= 8; }
    if (b >= 4) { v *= 0.0625; b -= 4; }
    if (b >= 2) { v *= 0.25; b -= 2; }
    if (b >= 1) { v *= 0.5; }
    float shifted = floor(v);
    return (shifted - 2.0 * floor(shifted * 0.5)) > 0.5;
#endif
}

// Fetches 8x6 Screen-Space Tile Bitmask for Point & Capsule (Slots 196..243) in OpenGL bottom-up UV [0..1]
vec4 albFetchTileMask(vec2 screenUv) {
    int tx = int(floor(clamp(screenUv.x, 0.0, 0.9999) * 8.0));
    int ty = int(floor(clamp(screenUv.y, 0.0, 0.9999) * 6.0));
    if (tx < 0) tx = 0;
    if (tx > 7) tx = 7;
    if (ty < 0) ty = 0;
    if (ty > 5) ty = 5;
    return albFetchVec4(196 + ty * 8 + tx);
}

// ABI v2.0: Fetches 8x6 Extended Screen-Space Tile Bitmask for Spot & Area/Ring (Slots 384..431)
vec4 albFetchExtTileMask(vec2 screenUv) {
    int tx = int(floor(clamp(screenUv.x, 0.0, 0.9999) * 8.0));
    int ty = int(floor(clamp(screenUv.y, 0.0, 0.9999) * 6.0));
    if (tx < 0) tx = 0;
    if (tx > 7) tx = 7;
    if (ty < 0) ty = 0;
    if (ty > 5) ty = 5;
    return albFetchVec4(384 + ty * 8 + tx);
}

// ABI v2.0: Fetches 6x6 World-XZ Coarse Grid cell vec0 (ptLo, ptHi, capLo, capHi) from Slots 432..503.
// Returns vec4(-1.0) if posRelXz lies outside the grid bounds (signals conservative unfiltered fallback).
vec4 albFetchXzGridMask0(vec2 posRelXz, vec4 xzMeta) {
    if (xzMeta.z <= 1.0e-6) {
        return vec4(-1.0);
    }
    float fx = (posRelXz.x - xzMeta.x) * xzMeta.z;
    float fz = (posRelXz.y - xzMeta.y) * xzMeta.z;
    if (!(fx >= 0.0 && fx < 6.0 && fz >= 0.0 && fz < 6.0)) {
        return vec4(-1.0);
    }
    int gx = int(floor(fx));
    int gz = int(floor(fz));
    if (gx < 0 || gx >= 6 || gz < 0 || gz >= 6) {
        return vec4(-1.0);
    }
    int cellIdx = gz * 6 + gx;
    return albFetchVec4(432 + cellIdx * 2);
}

// ABI v2.0: Fetches 6x6 World-XZ Coarse Grid cell vec1 (spotMask16, areaMask16, 0, 0) from Slots 432..503.
// Returns vec4(-1.0) if posRelXz lies outside the grid bounds.
vec4 albFetchXzGridMask1(vec2 posRelXz, vec4 xzMeta) {
    if (xzMeta.z <= 1.0e-6) {
        return vec4(-1.0);
    }
    float fx = (posRelXz.x - xzMeta.x) * xzMeta.z;
    float fz = (posRelXz.y - xzMeta.y) * xzMeta.z;
    if (!(fx >= 0.0 && fx < 6.0 && fz >= 0.0 && fz < 6.0)) {
        return vec4(-1.0);
    }
    int gx = int(floor(fx));
    int gz = int(floor(fz));
    if (gx < 0 || gx >= 6 || gz < 0 || gz >= 6) {
        return vec4(-1.0);
    }
    int cellIdx = gz * 6 + gx;
    return albFetchVec4(432 + cellIdx * 2 + 1);
}

// Toroidal 64x64x64 voxel lookup (camera-centered vx, vy, vz in [0..63])
float albFetchVoxelToroidal(int vx, int vy, int vz, int origModX, int origModY, int origModZ) {
    if (vx < 0 || vx >= 64 || vy < 0 || vy >= 64 || vz < 0 || vz >= 64) {
        return 0.0;
    }
    int tx = origModX + vx;
    if (tx >= 64) tx -= 64;
    int ty = origModY + vy;
    if (ty >= 64) ty -= 64;
    int tz = origModZ + vz;
    if (tz >= 64) tz -= 64;

    int slabY = ty / 8;
    int bitY = ty - slabY * 8;
    float byteVal = albFetchVoxelSlabByte(tx, slabY, tz);
    return albTestByteBit(byteVal, bitY) ? 1.0 : 0.0;
}

// Contract-compatible 3-arg voxel fetch (reads toroidal origin from Slot 195)
float albFetchVoxel(int vx, int vy, int vz) {
    vec4 vMeta1 = albFetchVec4(195);
    return albFetchVoxelToroidal(
        vx, vy, vz,
        int(vMeta1.x + 0.5), int(vMeta1.y + 0.5), int(vMeta1.z + 0.5)
    );
}

float albSampleDepth(sampler2D depthSampler, vec2 uv) {
#if __VERSION__ >= 130
    return texture(depthSampler, uv).r;
#else
    return texture2D(depthSampler, uv).r;
#endif
}

// Exact positive linear view-space distance (-viewZ in blocks) for OpenGL Standard-Z [0..1]
float albLinearizeDepth(float depth, mat4 projMat) {
    float zNdc = depth * 2.0 - 1.0;
    float denom = projMat[2][2] + zNdc;
    if (abs(denom) < 1.0e-5) {
        return 1000.0;
    }
    return abs(projMat[3][2] / denom);
}

vec3 albProjectViewToScreen(vec3 viewPos, mat4 projMat) {
    vec4 clip = projMat * vec4(viewPos, 1.0);
    float invW = 1.0 / max(abs(clip.w), 1.0e-5);
    return (clip.xyz * invW) * 0.5 + 0.5;
}

// Standard OpenGL depth [0.0 = near, 1.0 = far]
bool albIsDepthOccluded(float sampledDepth, float rayDepth, float bias, float maxThickness) {
    float diff = rayDepth - sampledDepth;
    return (diff > bias) && (diff < maxThickness);
}

#endif
