// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
// Arcane Light Bridge — Future Vulkan 1.3 Backend Binding (ABI v2.0: MC 26.x+ Blaze3D Vulkan / Iris Aperture)
// Reads bit-identical 8,192-byte (512 x vec4) std430 storage buffer + 256x130 R8 Toroidal 8-Y-bit-packed
// 64x64x64 voxel atlas + 4x4x4 macro rows (128..129) with Reverse-Z depth & Vulkan NDC Y-flip.

#ifndef ALB_BINDING_GLSL
#define ALB_BINDING_GLSL

layout(std430, set = 2, binding = 7) readonly buffer AlbLightBuffer {
    vec4 albData[512];
};
layout(set = 2, binding = 8) uniform sampler2D albVoxelTex;

vec4 albFetchVec4(int idx) {
    return albData[idx];
}

float albFetchVoxelSlabByte(int tx, int slabY, int tz) {
    int tileY = slabY >> 2;
    int tileX = slabY & 3;
    int px = (tileX << 6) + tx;
    int py = (tileY << 6) + tz;
    return floor(texelFetch(albVoxelTex, ivec2(px, py), 0).r * 255.0 + 0.5);
}

// ABI v1.3+: Fetches one 4x4x4 macro-occupancy byte (8 macro-Y layers, 0.0..255.0) from rows 128..129
float albFetchMacroSlabByte(int mx, int macroSlabY, int mz) {
    int px = (mz << 4) + mx;
    int py = 128 + macroSlabY;
    return floor(texelFetch(albVoxelTex, ivec2(px, py), 0).r * 255.0 + 0.5);
}

bool albTestByteBit(float byteVal, int bit) {
    return (int(byteVal + 0.5) & (1 << bit)) != 0;
}

bool albTestMaskBit24(float maskVal, int bit) {
    return (int(maskVal) & (1 << bit)) != 0;
}

// Checks single power-of-two feature flag bit in Slot 195.w (flagsVal in [0..255])
bool albHasFeatureFlag(float flagsVal, int bitIndex) {
    return (int(flagsVal + 0.5) & (1 << bitIndex)) != 0;
}

// Vulkan top-left screen UV -> flip Y to match canonical OpenGL bottom-up 8x6 tile grid
vec4 albFetchTileMask(vec2 screenUv) {
    float flippedY = 1.0 - clamp(screenUv.y, 0.0, 0.9999);
    int tx = clamp(int(floor(clamp(screenUv.x, 0.0, 0.9999) * 8.0)), 0, 7);
    int ty = clamp(int(floor(flippedY * 6.0)), 0, 5);
    return albData[196 + ty * 8 + tx];
}

// ABI v2.0: Fetches 8x6 Extended Screen-Space Tile Bitmask for Spot & Area/Ring (Slots 384..431)
vec4 albFetchExtTileMask(vec2 screenUv) {
    float flippedY = 1.0 - clamp(screenUv.y, 0.0, 0.9999);
    int tx = clamp(int(floor(clamp(screenUv.x, 0.0, 0.9999) * 8.0)), 0, 7);
    int ty = clamp(int(floor(flippedY * 6.0)), 0, 5);
    return albData[384 + ty * 8 + tx];
}

// ABI v2.0: Fetches 6x6 World-XZ Coarse Grid cell vec0 (ptLo, ptHi, capLo, capHi) from Slots 432..503.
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
    return albData[432 + cellIdx * 2];
}

// ABI v2.0: Fetches 6x6 World-XZ Coarse Grid cell vec1 (spotMask16, areaMask16, 0, 0) from Slots 432..503.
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
    return albData[432 + cellIdx * 2 + 1];
}

float albFetchVoxelToroidal(int vx, int vy, int vz, int origModX, int origModY, int origModZ) {
    if (vx < 0 || vx >= 64 || vy < 0 || vy >= 64 || vz < 0 || vz >= 64) {
        return 0.0;
    }
    int tx = (origModX + vx) & 63;
    int ty = (origModY + vy) & 63;
    int tz = (origModZ + vz) & 63;
    int slabY = ty >> 3;
    int bitY = ty & 7;
    float byteVal = albFetchVoxelSlabByte(tx, slabY, tz);
    return albTestByteBit(byteVal, bitY) ? 1.0 : 0.0;
}

float albFetchVoxel(int vx, int vy, int vz) {
    vec4 vMeta1 = albData[195];
    return albFetchVoxelToroidal(
        vx, vy, vz,
        int(vMeta1.x + 0.5), int(vMeta1.y + 0.5), int(vMeta1.z + 0.5)
    );
}

float albSampleDepth(sampler2D depthSampler, vec2 uv) {
    return texture(depthSampler, uv).r;
}

// Exact positive linear view-space distance (-viewZ in blocks) for Vulkan Reverse-Z [1..0]
float albLinearizeDepth(float depth, mat4 projMat) {
    return abs(projMat[3][2] / max(depth + projMat[2][2], 1.0e-5));
}

vec3 albProjectViewToScreen(vec3 viewPos, mat4 projMat) {
    vec4 clip = projMat * vec4(viewPos, 1.0);
    float invW = 1.0 / max(abs(clip.w), 1.0e-5);
    vec3 ndc = clip.xyz * invW;
    // Guard against double-flipping when projMat already bakes Vulkan's Y-down sign (projMat[1][1] < 0.0).
    // Z is [0..1] Reverse-Z (1.0 = near, 0.0 = far).
    float uvY = 0.5 - ndc.y * 0.5;
    if (projMat[1][1] < 0.0) {
        uvY = ndc.y * 0.5 + 0.5;
    }
    return vec3(ndc.x * 0.5 + 0.5, uvY, ndc.z);
}

// Vulkan Reverse-Z depth [1.0 = near, 0.0 = far]: occluder has LARGER depth than marched ray.
bool albIsDepthOccluded(float sampledDepth, float rayDepth, float bias, float maxThickness) {
    float diff = sampledDepth - rayDepth;
    return (diff > bias) && (diff < maxThickness);
}

#endif
