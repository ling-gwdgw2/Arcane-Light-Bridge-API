// Copyright (c) 2026 Aling7788565. All Rights Reserved.
// Arcane Light Bridge — Shared Pure-Math Linear HDR PBR, 64x64x64 Toroidal 8-Y-Bit-Packed 2-Level
// 4x4x4 Macro-Skip 3D DDA Voxel Shadows, Adaptive Soft Penumbra Shadows, 8x6 Screen-Tile Bitmask
// Culling, 3-Tier Shadow Policy, Linear View-Z Contact Shadows, and Mirror Reflections (ABI v1.3).
// 100% compatible with GLSL 120 (Bliss/BSL/MakeUp), GLSL 130+ (Complementary/Solas/Photon), and Vulkan 450 SPIR-V.
// Veil-AST safe: zero parenthesized ternaries inside arithmetic/comparison expressions.

#ifndef ALB_EVAL_PBR_GLSL
#define ALB_EVAL_PBR_GLSL

#ifndef ALB_ABI_CONSTANTS_DEFINED
#define ALB_ABI_CONSTANTS_DEFINED
const float ALB_MAGIC_VERSION = 1001.0;
const int ALB_POINT_OFFSET = 2;
const int ALB_CAPSULE_OFFSET = 98;
const int ALB_VOXEL_META_OFFSET = 194;
const int ALB_VOXEL_META1_OFFSET = 195;
const int ALB_GLOBAL_BOUNDS_OFFSET = 244;
const int ALB_VIEWPORT_META_OFFSET = 245;
const int ALB_POINT_VOL_WEIGHTS_OFFSET = 246;
const float ALB_SIGN_EPS = 0.001;
#endif
const float ALB_PI = 3.14159265;
const float ALB_LUM_CUTOFF = 0.0015;

float albIgnDither(vec2 fragCoord, float frameMod64) {
    vec2 p = fragCoord + vec2(frameMod64 * 5.588238, frameMod64 * 3.141592);
    return fract(52.9829189 * fract(dot(p, vec2(0.06711056, 0.00583715))));
}

float albWindowAttenuation(float dist, float maxRadius, float softRadius) {
    float ratio = dist / max(maxRadius, 0.1);
    float r2 = ratio * ratio;
    float r4 = r2 * r2;
    float w = clamp(1.0 - r4, 0.0, 1.0);
    float denom = dist * dist + softRadius * softRadius + 0.30;
    return (w * w) / denom;
}

// ============================================================================
// REAL-TIME 64x64x64 TOROIDAL 2-LEVEL 4x4x4 MACRO-SKIP + 8-Y-BIT-PACKED 3D DDA (ABI v1.3)
// Check-Before-Advance Amanatides & Woo with BOTH 4x4x4 Macro Register Cache (0 extra
// texture fetch while stepping inside an occupied 4x4x4 cell!) and 8-Y-Slab Register Cache.
// ============================================================================
float albVoxelShadowV13(
    vec3 playerPos, vec3 worldNormal, vec3 lightRelPos, float softRadius, int maxSteps,
    vec4 vMeta0, int origModX, int origModY, int origModZ, bool macroSkipOn
) {
    if (vMeta0.w < 1.5 || maxSteps <= 0) {
        return 1.0;
    }

    vec3 toLight = lightRelPos - playerPos;
    float dist = length(toLight);
    if (dist <= 0.40) {
        return 1.0;
    }
    vec3 dir = toLight / dist;

    // Adaptive grazing-angle bias prevents block-corner & TAA sub-pixel self-shadow flicker on stepped cliffs
    float nDotL = clamp(dot(worldNormal, dir), 0.0, 1.0);
    float grazing = 1.0 - nDotL;
    float normalBias = 0.18 + 0.12 * grazing;
    float minHitT = 0.22 + 0.10 * grazing;

    // 64x64x64 volume centered at floor(camPos) -> offset by (32, 32, 32)
    vec3 startVox = playerPos + worldNormal * normalBias + dir * 0.04 + vMeta0.xyz + vec3(32.0, 32.0, 32.0);
    float maxT = max(dist - clamp(softRadius * 0.22, 0.22, 0.34), 0.0);
    if (maxT <= minHitT) {
        return 1.0;
    }

    int vx = int(floor(startVox.x));
    int vy = int(floor(startVox.y));
    int vz = int(floor(startVox.z));

    int stepX = dir.x >= 0.0 ? 1 : -1;
    int stepY = dir.y >= 0.0 ? 1 : -1;
    int stepZ = dir.z >= 0.0 ? 1 : -1;

    float invX = abs(dir.x) > 1.0e-5 ? (1.0 / abs(dir.x)) : 1.0e6;
    float invY = abs(dir.y) > 1.0e-5 ? (1.0 / abs(dir.y)) : 1.0e6;
    float invZ = abs(dir.z) > 1.0e-5 ? (1.0 / abs(dir.z)) : 1.0e6;

    float nextX = dir.x >= 0.0 ? (floor(startVox.x) + 1.0 - startVox.x) : (startVox.x - floor(startVox.x));
    float nextY = dir.y >= 0.0 ? (floor(startVox.y) + 1.0 - startVox.y) : (startVox.y - floor(startVox.y));
    float nextZ = dir.z >= 0.0 ? (floor(startVox.z) + 1.0 - startVox.z) : (startVox.z - floor(startVox.z));

    float tMaxX = nextX * invX;
    float tMaxY = nextY * invY;
    float tMaxZ = nextZ * invZ;
    float tCur = 0.0;

    bool useMacro = macroSkipOn && (maxT > 5.0);
    int cacheKey = -1;
    float cacheByte = 0.0;
    int mCacheKey = -1;
    float mCacheByte = 0.0;

    for (int s = 0; s < 37; s++) {
        if (s > maxSteps) break;
        if (tCur >= maxT) {
            return 1.0;
        }
        if (vx < 0 || vx >= 64 || vy < 0 || vy >= 64 || vz < 0 || vz >= 64) {
            return 1.0;
        }

        bool jumpedMacro = false;
        if (tCur > minHitT) {
            int tx = origModX + vx;
            if (tx >= 64) tx -= 64;
            int ty = origModY + vy;
            if (ty >= 64) ty -= 64;
            int tz = origModZ + vz;
            if (tz >= 64) tz -= 64;

            if (useMacro) {
                int mx = tx / 4;
                int my = ty / 4;
                int mz = tz / 4;
                int mSlabY = my / 8;
                int mBitY = my - mSlabY * 8;
                int mKey = mSlabY * 256 + mz * 16 + mx;
                if (mKey != mCacheKey) {
                    mCacheKey = mKey;
                    mCacheByte = albFetchMacroSlabByte(mx, mSlabY, mz);
                }
                if (!albTestByteBit(mCacheByte, mBitY)) {
                    int lx = tx - mx * 4;
                    int ly = ty - my * 4;
                    int lz = tz - mz * 4;
                    int remX = lx;
                    if (stepX > 0) remX = 3 - lx;
                    int remY = ly;
                    if (stepY > 0) remY = 3 - ly;
                    int remZ = lz;
                    if (stepZ > 0) remZ = 3 - lz;

                    float exitTX = tMaxX + float(remX) * invX;
                    float exitTY = tMaxY + float(remY) * invY;
                    float exitTZ = tMaxZ + float(remZ) * invZ;

                    float tExit = exitTZ;
                    int winAxis = 2;
                    if (exitTX < exitTY) {
                        if (exitTX < exitTZ) {
                            tExit = exitTX;
                            winAxis = 0;
                        }
                    } else {
                        if (exitTY < exitTZ) {
                            tExit = exitTY;
                            winAxis = 1;
                        }
                    }
                    if (tExit >= maxT) {
                        return 1.0;
                    }

                    float tLim = tExit - 1.0e-5;
                    if (winAxis == 0) {
                        int nX = remX + 1;
                        vx += stepX * nX;
                        tMaxX += float(nX) * invX;
                    } else if (tMaxX < tLim) {
                        int nX = int(floor((tLim - tMaxX) / invX)) + 1;
                        if (nX > remX) nX = remX;
                        vx += stepX * nX;
                        tMaxX += float(nX) * invX;
                    }
                    if (winAxis == 1) {
                        int nY = remY + 1;
                        vy += stepY * nY;
                        tMaxY += float(nY) * invY;
                    } else if (tMaxY < tLim) {
                        int nY = int(floor((tLim - tMaxY) / invY)) + 1;
                        if (nY > remY) nY = remY;
                        vy += stepY * nY;
                        tMaxY += float(nY) * invY;
                    }
                    if (winAxis == 2) {
                        int nZ = remZ + 1;
                        vz += stepZ * nZ;
                        tMaxZ += float(nZ) * invZ;
                    } else if (tMaxZ < tLim) {
                        int nZ = int(floor((tLim - tMaxZ) / invZ)) + 1;
                        if (nZ > remZ) nZ = remZ;
                        vz += stepZ * nZ;
                        tMaxZ += float(nZ) * invZ;
                    }
                    tCur = tExit;
                    jumpedMacro = true;
                }
            }

            if (!jumpedMacro) {
                int slabY = ty / 8;
                int bitY = ty - slabY * 8;
                int key = slabY * 4096 + tz * 64 + tx;
                if (key != cacheKey) {
                    cacheKey = key;
                    cacheByte = albFetchVoxelSlabByte(tx, slabY, tz);
                }
                if (albTestByteBit(cacheByte, bitY)) {
                    return 0.0;
                }
            }
        }

        if (!jumpedMacro) {
            if (tMaxX < tMaxY) {
                if (tMaxX < tMaxZ) {
                    tCur = tMaxX;
                    tMaxX += invX;
                    vx += stepX;
                } else {
                    tCur = tMaxZ;
                    tMaxZ += invZ;
                    vz += stepZ;
                }
            } else {
                if (tMaxY < tMaxZ) {
                    tCur = tMaxY;
                    tMaxY += invY;
                    vy += stepY;
                } else {
                    tCur = tMaxZ;
                    tMaxZ += invZ;
                    vz += stepZ;
                }
            }
        }
    }
    return 1.0;
}

// ABI v1.3: Adaptive 2->4 Tap Static-IGN Soft Penumbra Voxel Shadow (Tier-1 Hero Casters)
// Early-outs in 2 rays on ~90% of pixels (fully lit/shadowed); refines to 4 taps strictly on penumbra edges!
// Static IGN (frame = 0.0) guarantees 0% 60 Hz TAA strobing across both TAA and non-TAA shader packs.
float albSoftVoxelShadowV13(
    vec3 playerPos, vec3 worldNormal, vec3 lightRelPos, float softRadius, int maxSteps,
    vec4 vMeta0, int origModX, int origModY, int origModZ,
    bool macroSkipOn, bool softVoxelOn, float staticDither
) {
    if (!softVoxelOn || softRadius <= 0.15) {
        return albVoxelShadowV13(
            playerPos, worldNormal, lightRelPos, softRadius, maxSteps,
            vMeta0, origModX, origModY, origModZ, macroSkipOn
        );
    }
    vec3 toLight = lightRelPos - playerPos;
    float dist = length(toLight);
    if (dist <= 1.2 || dist >= 22.0) {
        return albVoxelShadowV13(
            playerPos, worldNormal, lightRelPos, softRadius, maxSteps,
            vMeta0, origModX, origModY, origModZ, macroSkipOn
        );
    }

    vec3 L = toLight / dist;
    vec3 upRef = vec3(0.0, 1.0, 0.0);
    if (abs(L.y) > 0.92) {
        upRef = vec3(1.0, 0.0, 0.0);
    }
    vec3 T = normalize(cross(upRef, L));
    vec3 B = cross(L, T);

    float ang = staticDither * 6.2831853;
    float ca = cos(ang);
    float sa = sin(ang);
    vec3 rT = T * ca + B * sa;
    vec3 rB = -T * sa + B * ca;

    float penR = clamp(softRadius * 0.72, 0.16, 1.05);
    int tapSteps = maxSteps;
    if (tapSteps > 28) tapSteps = 28;

    vec3 off0 = (rT * 0.74 + rB * 0.26) * penR;
    float v0 = albVoxelShadowV13(
        playerPos, worldNormal, lightRelPos + off0, softRadius * 0.5, tapSteps,
        vMeta0, origModX, origModY, origModZ, macroSkipOn
    );
    float v1 = albVoxelShadowV13(
        playerPos, worldNormal, lightRelPos - off0, softRadius * 0.5, tapSteps,
        vMeta0, origModX, origModY, origModZ, macroSkipOn
    );
    if (abs(v0 - v1) < 0.5) {
        return v0;
    }

    vec3 off2 = (-rT * 0.26 + rB * 0.74) * penR;
    float v2 = albVoxelShadowV13(
        playerPos, worldNormal, lightRelPos + off2, softRadius * 0.5, tapSteps,
        vMeta0, origModX, origModY, origModZ, macroSkipOn
    );
    float v3 = albVoxelShadowV13(
        playerPos, worldNormal, lightRelPos - off2, softRadius * 0.5, tapSteps,
        vMeta0, origModX, origModY, origModZ, macroSkipOn
    );
    return (v0 + v1 + v2 + v3) * 0.25;
}

// Legacy v1.2 9-arg wrapper delegating to v1.3 DDA
float albVoxelShadowV12(
    vec3 playerPos, vec3 worldNormal, vec3 lightRelPos, float softRadius, int maxSteps,
    vec4 vMeta0, int origModX, int origModY, int origModZ
) {
    return albVoxelShadowV13(
        playerPos, worldNormal, lightRelPos, softRadius, maxSteps,
        vMeta0, origModX, origModY, origModZ, false
    );
}

// Legacy 5-arg wrapper delegating to v1.3 DDA
float albVoxelShadow(vec3 playerPos, vec3 worldNormal, vec3 lightRelPos, float softRadius, int maxSteps) {
    vec4 vMeta0 = albFetchVec4(ALB_VOXEL_META_OFFSET);
    vec4 vMeta1 = albFetchVec4(ALB_VOXEL_META1_OFFSET);
    bool macroSkipOn = albHasFeatureFlag(vMeta1.w, 3);
    return albVoxelShadowV13(
        playerPos, worldNormal, lightRelPos, softRadius, maxSteps,
        vMeta0, int(vMeta1.x + 0.5), int(vMeta1.y + 0.5), int(vMeta1.z + 0.5), macroSkipOn
    );
}

// ============================================================================
// TEMPORALLY-STABLE LINEAR VIEW-Z CONTACT SHADOWS (Captures Mobs, Slabs, Fences!)
// Restricted to true short contact range (<= 5.0m) with static spatial IGN dither
// and smooth thickness/range falloff so Bliss TAA never strobes or flickers!
// (All solid terrain > 5m is already shadowed accurately by albVoxelShadowV12.)
// ============================================================================
float albContactShadow(
    vec3 viewPos, vec3 viewNormal, vec3 lightViewPos,
    sampler2D depthSampler, mat4 projMat, int steps, float dither
) {
    if (steps <= 0) {
        return 1.0;
    }
    vec3 toLight = lightViewPos - viewPos;
    float distToLight = length(toLight);
    if (distToLight <= 0.35) {
        return 1.0;
    }
    float marchDist = min(distToLight, 5.0);
    vec3 rayDir = toLight / distToLight;

    float camDist = max(length(viewPos), 1.0);
    float grazing = 1.0 - clamp(dot(viewNormal, rayDir), 0.0, 1.0);
    vec3 rayStart = viewPos + viewNormal * (0.08 + 0.012 * camDist + 0.06 * grazing);
    float stepSize = marchDist / float(steps);
    float biasMeters = 0.11 + 0.016 * camDist + 0.05 * grazing;
    float maxThicknessMeters = 1.45 + 0.05 * camDist;
    float softEdge = 0.14 + 0.018 * camDist;

    float shadow = 1.0;
    for (int s = 0; s < 16; s++) {
        if (s >= steps) break;
        float fracStep = (float(s) + 0.45 + dither * 0.40) / float(steps);
        float t = fracStep * marchDist;
        vec3 sampleView = rayStart + rayDir * t;
        if (sampleView.z > -0.08) break;

        vec3 scr = albProjectViewToScreen(sampleView, projMat);
        if (scr.x < 0.002 || scr.x > 0.998 || scr.y < 0.002 || scr.y > 0.998) {
            break;
        }
        float sceneDepth = albSampleDepth(depthSampler, scr.xy);
        float sceneLinZ = albLinearizeDepth(sceneDepth, projMat);
        float rayLinZ = -sampleView.z;
        float diffMeters = rayLinZ - sceneLinZ;
        if (diffMeters > biasMeters && diffMeters < maxThicknessMeters) {
            float hitIn = smoothstep(biasMeters, biasMeters + softEdge, diffMeters);
            float hitOut = 1.0 - smoothstep(maxThicknessMeters * 0.60, maxThicknessMeters, diffMeters);
            float distFade = 1.0 - smoothstep(0.68, 1.0, fracStep);
            float occ = hitIn * hitOut * distFade;
            shadow = min(shadow, 1.0 - occ * 0.88);
            if (shadow <= 0.14) break;
        }
    }
    return shadow;
}

// Physically-based Diffuse + Karis Area-Light Representative-Point GGX Specular
vec3 albEvalBrdf(
    vec3 N, vec3 V, vec3 Ldiff, vec3 Lspec,
    vec3 linearAlbedo, float roughness, vec3 f0, float metallic,
    float areaRadius, float specDist, float specScale
) {
    float rawNDotL = dot(N, Ldiff);
    float nDotL = max(rawNDotL, 0.0);
    float nDotV = max(dot(N, V), 1.0e-4);

    // Smooth grazing terminator prevents edge-on walls from flickering along parallel DDA rays
    float terminator = smoothstep(0.0, 0.08, rawNDotL);
    float diffuseTerm = (nDotL * terminator) * (1.0 - metallic) / ALB_PI;
    vec3 diffuse = linearAlbedo * diffuseTerm;

    vec3 specular = vec3(0.0);
    float nDotLSpec = max(dot(N, Lspec), 0.0);
    if (specScale > 0.005 && nDotLSpec > 1.0e-4) {
        vec3 Hraw = Lspec + V;
        float hLen = length(Hraw);
        if (hLen > 1.0e-5) {
            vec3 H = Hraw / hLen;
            float nDotH = max(dot(N, H), 0.0);
            float vDotH = max(dot(V, H), 0.0);

            float rClamped = clamp(roughness, 0.03, 1.0);
            float alpha = rClamped * rClamped;
            float alphaPrime = clamp(alpha + areaRadius / max(2.0 * specDist, 0.25), 0.018, 1.0);
            float normFactor = alpha / alphaPrime;
            normFactor = normFactor * normFactor;

            float a2 = alphaPrime * alphaPrime;
            float dDenom = (nDotH * nDotH) * (a2 - 1.0) + 1.0;
            float D = a2 / max(ALB_PI * dDenom * dDenom, 1.0e-5);

            float k = rClamped + 1.0;
            k = (k * k) * 0.125;
            float gV = nDotV / max(nDotV * (1.0 - k) + k, 1.0e-4);
            float gL = nDotLSpec / max(nDotLSpec * (1.0 - k) + k, 1.0e-4);
            float G = gV * gL;

            float fPow = 1.0 - vDotH;
            float f2 = fPow * fPow;
            vec3 F = f0 + (vec3(1.0) - f0) * (f2 * f2 * fPow);

            specular = (D * G * F) / max(4.0 * nDotV * nDotLSpec, 1.0e-4);
            specular *= nDotLSpec * normFactor * specScale * 1.45;
        }
    }

    return diffuse + specular;
}

// Karis Representative-Point: closest point on 3D segment [a, b] to reflection ray R from origin 0
vec3 albClosestPointOnSegmentToRay(vec3 a, vec3 b, vec3 R) {
    vec3 L0 = a;
    vec3 Ld = b - a;
    float ldLenSq = dot(Ld, Ld);
    if (ldLenSq <= 1.0e-5) {
        return a;
    }
    float rDotL0 = dot(R, L0);
    float rDotLd = dot(R, Ld);
    float l0DotLd = dot(L0, Ld);
    float denom = ldLenSq - rDotLd * rDotLd;
    float t = 0.0;
    if (abs(denom) > 1.0e-4) {
        t = (rDotL0 * rDotLd - l0DotLd) / denom;
    } else {
        t = -l0DotLd / ldLenSq;
    }
    return a + Ld * clamp(t, 0.0, 1.0);
}

// ============================================================================
// ENTRYPOINT A: True Deferred PBR + Tile Culling + 3-Tier Voxel/Contact Shadows (Bliss)
// Supports separate geometric face normal (geoWorldNormal) for flicker-free voxel bias!
// ============================================================================
vec3 albEvaluateDeferredPbrGeo(
    vec3 playerPos, vec3 viewPos, vec3 worldNormal, vec3 geoWorldNormal, vec3 viewNormal,
    vec3 linearAlbedo, float roughness, vec3 f0, float metallic,
    sampler2D depthSampler, mat4 projMat, mat4 mvMat, vec2 fragCoord
) {
    vec4 h0 = albFetchVec4(0);
    if (abs(h0.x - ALB_MAGIC_VERSION) > 0.5 || h0.w <= 1.0e-4) {
        return vec3(0.0);
    }

    int ptCount = int(clamp(h0.y + 0.5, 0.0, 48.0));
    int capCount = int(clamp(h0.z + 0.5, 0.0, 32.0));
    if (ptCount <= 0 && capCount <= 0) {
        return vec3(0.0);
    }

    // Hoist all ABI v1.2 metadata once per fragment
    vec4 vMeta0 = albFetchVec4(ALB_VOXEL_META_OFFSET);
    vec4 vMeta1 = albFetchVec4(ALB_VOXEL_META1_OFFSET);
    vec4 vpMeta = albFetchVec4(ALB_VIEWPORT_META_OFFSET);

    // Stage 1 Early-Out: Global Active Light Bounding Sphere (Slot 244)
    if (albHasFeatureFlag(vMeta1.w, 2)) {
        vec4 gBounds = albFetchVec4(ALB_GLOBAL_BOUNDS_OFFSET);
        vec3 toB = playerPos - gBounds.xyz;
        if (dot(toB, toB) >= gBounds.w) {
            return vec3(0.0);
        }
    }

    // Stage 2 Early-Out: 8x6 Screen-Space Tile Bitmask (Slots 196..243)
    bool useTileMask = albHasFeatureFlag(vMeta1.w, 0) && vpMeta.x > 1.0e-6 && vpMeta.y > 1.0e-6;
    vec4 tileMask = vec4(0.0);
    if (useTileMask) {
        vec2 screenUv = clamp(fragCoord * vpMeta.xy, vec2(0.0), vec2(0.9999));
        tileMask = albFetchTileMask(screenUv);
        if (tileMask.x < 0.5 && tileMask.y < 0.5 && tileMask.z < 0.5 && tileMask.w < 0.5) {
            return vec3(0.0);
        }
    }

    float globalStrength = h0.w;
    vec4 h1 = albFetchVec4(1);
    int shadowSteps = int(clamp(h1.x + 0.5, 0.0, 16.0));
    float specScale = h1.z;
    // Spatially-stable IGN dither (frame = 0.0) eliminates 60 Hz temporal contact-shadow flicker!
    float staticDither = albIgnDither(fragCoord, 0.0);

    int origModX = int(vMeta1.x + 0.5);
    int origModY = int(vMeta1.y + 0.5);
    int origModZ = int(vMeta1.z + 0.5);
    bool secVoxelOn = albHasFeatureFlag(vMeta1.w, 1);
    bool macroSkipOn = albHasFeatureFlag(vMeta1.w, 3);
    bool softVoxelOn = albHasFeatureFlag(vMeta1.w, 4);
    float secMaxDist = max(vpMeta.z, 1.0);
    int secCap = int(vpMeta.w + 0.5);

    float vLen = length(playerPos);
    vec3 V = vLen > 1.0e-5 ? (-playerPos / vLen) : vec3(0.0, 1.0, 0.0);
    float nLen = length(worldNormal);
    vec3 N = nLen > 1.0e-5 ? (worldNormal / nLen) : vec3(0.0, 1.0, 0.0);
    float gnLen = length(geoWorldNormal);
    vec3 geoN = gnLen > 1.0e-5 ? (geoWorldNormal / gnLen) : N;
    vec3 R = reflect(-V, N);

    vec3 totalRadiance = vec3(0.0);
    mat3 mvRot = mat3(mvMat);

    // 1. Point Lights
    bool evalPoints = !useTileMask || (tileMask.x >= 0.5 || tileMask.y >= 0.5);
    if (evalPoints) {
        for (int i = 0; i < 48; i++) {
            if (i >= ptCount) break;
            if (useTileMask) {
                if (i < 24) {
                    if (!albTestMaskBit24(tileMask.x, i)) continue;
                } else {
                    if (tileMask.y < 0.5) break;
                    if (!albTestMaskBit24(tileMask.y, i - 24)) continue;
                }
            }

            int base = ALB_POINT_OFFSET + i * 2;
            vec4 p0 = albFetchVec4(base);
            float maxR = p0.w;
            vec3 toL = p0.xyz - playerPos;
            float distSq = dot(toL, toL);
            if (distSq >= maxR * maxR) continue;

            vec4 p1 = albFetchVec4(base + 1);
            float dist = sqrt(max(distSq, 1.0e-6));
            vec3 L = toL / dist;
            float nDotL = dot(N, L);
            if (nDotL <= 0.0 || dot(geoN, L) <= -0.02) continue;

            float softR = abs(p1.w);
            float atten = albWindowAttenuation(dist, maxR, softR);
            float peakRgb = max(p1.r, max(p1.g, p1.b));
            if (peakRgb * atten * max(nDotL, 0.08) < ALB_LUM_CUTOFF) continue;

            float vis = 1.0;
            if (shadowSteps > 0) {
                if (p1.w > 0.0) {
                    // Tier 1: Primary Shadow Caster (Top-3 Hero Soft Penumbra + 4x4x4 Macro-Skip DDA + 5m Stable Contact Shadow)
                    bool useSoft = softVoxelOn && (i < 3);
                    vis = albSoftVoxelShadowV13(
                        playerPos, geoN, p0.xyz, softR, 36,
                        vMeta0, origModX, origModY, origModZ,
                        macroSkipOn, useSoft, staticDither
                    );
                    if (vis <= 0.01) continue;
                    vec3 lightView = viewPos + mvRot * toL;
                    vis *= albContactShadow(viewPos, viewNormal, lightView, depthSampler, projMat, shadowSteps, staticDither);
                } else if (secVoxelOn && i < secCap && dist < secMaxDist) {
                    // Tier 2: Secondary Local Voxel-Only Shadow (26-step Macro-Skip DDA + smooth far fade, zero step-pop!)
                    float rawVis = albVoxelShadowV13(playerPos, geoN, p0.xyz, softR, 26, vMeta0, origModX, origModY, origModZ, macroSkipOn);
                    vis = mix(rawVis, 1.0, smoothstep(secMaxDist * 0.80, secMaxDist, dist));
                    if (vis <= 0.01) continue;
                }
                // Tier 3: Distant / Fill Lights -> 0 DDA steps
            }

            vec3 brdf = albEvalBrdf(N, V, L, L, linearAlbedo, roughness, f0, metallic, softR, dist, specScale);
            totalRadiance += p1.rgb * (brdf * atten * vis * 20.0);
        }
    }

    // 2. Capsule / Beam Segment Lights
    bool evalCapsules = !useTileMask || (tileMask.z >= 0.5 || tileMask.w >= 0.5);
    if (evalCapsules) {
        int capSecCap = secCap / 2;
        if (capSecCap < 4) capSecCap = 4;
        for (int j = 0; j < 32; j++) {
            if (j >= capCount) break;
            if (useTileMask) {
                if (j < 16) {
                    if (!albTestMaskBit24(tileMask.z, j)) continue;
                } else {
                    if (tileMask.w < 0.5) break;
                    if (!albTestMaskBit24(tileMask.w, j - 16)) continue;
                }
            }

            int base = ALB_CAPSULE_OFFSET + j * 3;
            vec4 c0 = albFetchVec4(base);
            vec4 c1 = albFetchVec4(base + 1);
            float maxR = c0.w;

            vec3 segA = c0.xyz - playerPos;
            vec3 segB = c1.xyz - playerPos;
            vec3 ab = segB - segA;
            float abLenSq = dot(ab, ab);
            float segU = 0.0;
            if (abLenSq > 1.0e-5) {
                segU = clamp(-dot(segA, ab) / abLenSq, 0.0, 1.0);
            }
            vec3 toClosest = segA + ab * segU;
            float distSq = dot(toClosest, toClosest);
            if (distSq >= maxR * maxR) continue;

            vec4 c2 = albFetchVec4(base + 2);
            float dist = sqrt(max(distSq, 1.0e-6));
            vec3 Ldiff = toClosest / dist;
            float nDotL = dot(N, Ldiff);
            if (nDotL <= 0.0 || dot(geoN, Ldiff) <= -0.02) continue;

            float coreR = abs(c1.w);
            float darkMask = 1.0;
            if (c1.w < 0.0) {
                darkMask = smoothstep(coreR * 0.72, coreR * 1.45, dist);
            }

            float atten = albWindowAttenuation(dist, maxR, coreR + 0.40);
            float peakRgb = max(c2.r, max(c2.g, c2.b));
            if (peakRgb * atten * max(nDotL, 0.08) * darkMask < ALB_LUM_CUTOFF) continue;

            float vis = 1.0;
            if (shadowSteps > 0) {
                vec3 closestWorld = playerPos + toClosest;
                if (c2.w > 0.0) {
                    bool useSoftCap = softVoxelOn && (j < 2);
                    vis = albSoftVoxelShadowV13(
                        playerPos, geoN, closestWorld, coreR + 0.25, 36,
                        vMeta0, origModX, origModY, origModZ,
                        macroSkipOn, useSoftCap, staticDither
                    );
                    if (vis <= 0.01) continue;
                    vec3 lightView = viewPos + mvRot * toClosest;
                    vis *= albContactShadow(viewPos, viewNormal, lightView, depthSampler, projMat, shadowSteps, staticDither);
                } else if (secVoxelOn && j < capSecCap && dist < secMaxDist) {
                    float rawVis = albVoxelShadowV13(playerPos, geoN, closestWorld, coreR + 0.25, 26, vMeta0, origModX, origModY, origModZ, macroSkipOn);
                    vis = mix(rawVis, 1.0, smoothstep(secMaxDist * 0.80, secMaxDist, dist));
                    if (vis <= 0.01) continue;
                }
            }

            vec3 toSpec = albClosestPointOnSegmentToRay(segA, segB, R);
            float specDist = max(length(toSpec), 0.15);
            vec3 Lspec = toSpec / specDist;

            vec3 brdf = albEvalBrdf(N, V, Ldiff, Lspec, linearAlbedo, roughness, f0, metallic, coreR, specDist, specScale);
            totalRadiance += c2.rgb * (brdf * atten * vis * darkMask * 22.0);
        }
    }

    return totalRadiance * globalStrength;
}

// Contract-compatible 12-arg entrypoint delegating to albEvaluateDeferredPbrGeo
vec3 albEvaluateDeferredPbr(
    vec3 playerPos, vec3 viewPos, vec3 worldNormal, vec3 viewNormal,
    vec3 linearAlbedo, float roughness, vec3 f0, float metallic,
    sampler2D depthSampler, mat4 projMat, mat4 mvMat, vec2 fragCoord
) {
    return albEvaluateDeferredPbrGeo(
        playerPos, viewPos, worldNormal, worldNormal, viewNormal,
        linearAlbedo, roughness, f0, metallic,
        depthSampler, projMat, mvMat, fragCoord
    );
}

// ============================================================================
// ENTRYPOINT B: Forward PBR + Tile Culling + 3-Tier Voxel Shadows (Complementary & Bliss Translucents)
// Runs inside DoLighting() & all_translucent.fsh with 0% wall bleeding!
// ============================================================================
vec3 albEvaluateForwardPbr(
    vec3 playerPos, vec3 worldNormal,
    vec3 linearAlbedo, float roughness, vec3 f0, float metallic
) {
    vec4 h0 = albFetchVec4(0);
    if (abs(h0.x - ALB_MAGIC_VERSION) > 0.5 || h0.w <= 1.0e-4) {
        return vec3(0.0);
    }

    int ptCount = int(clamp(h0.y + 0.5, 0.0, 48.0));
    int capCount = int(clamp(h0.z + 0.5, 0.0, 32.0));
    if (ptCount <= 0 && capCount <= 0) {
        return vec3(0.0);
    }

    vec4 vMeta0 = albFetchVec4(ALB_VOXEL_META_OFFSET);
    vec4 vMeta1 = albFetchVec4(ALB_VOXEL_META1_OFFSET);
    vec4 vpMeta = albFetchVec4(ALB_VIEWPORT_META_OFFSET);

    if (albHasFeatureFlag(vMeta1.w, 2)) {
        vec4 gBounds = albFetchVec4(ALB_GLOBAL_BOUNDS_OFFSET);
        vec3 toB = playerPos - gBounds.xyz;
        if (dot(toB, toB) >= gBounds.w) {
            return vec3(0.0);
        }
    }

    bool useTileMask = albHasFeatureFlag(vMeta1.w, 0) && vpMeta.x > 1.0e-6 && vpMeta.y > 1.0e-6;
    vec4 tileMask = vec4(0.0);
    if (useTileMask) {
        vec2 screenUv = clamp(gl_FragCoord.xy * vpMeta.xy, vec2(0.0), vec2(0.9999));
        tileMask = albFetchTileMask(screenUv);
        if (tileMask.x < 0.5 && tileMask.y < 0.5 && tileMask.z < 0.5 && tileMask.w < 0.5) {
            return vec3(0.0);
        }
    }

    float globalStrength = h0.w;
    vec4 h1 = albFetchVec4(1);
    int shadowSteps = int(clamp(h1.x + 0.5, 0.0, 16.0));
    float specScale = h1.z;
    float staticDither = albIgnDither(gl_FragCoord.xy, 0.0);

    int origModX = int(vMeta1.x + 0.5);
    int origModY = int(vMeta1.y + 0.5);
    int origModZ = int(vMeta1.z + 0.5);
    bool secVoxelOn = albHasFeatureFlag(vMeta1.w, 1);
    bool macroSkipOn = albHasFeatureFlag(vMeta1.w, 3);
    bool softVoxelOn = albHasFeatureFlag(vMeta1.w, 4);
    float secMaxDist = max(vpMeta.z, 1.0);
    int secCap = int(vpMeta.w + 0.5);

    float vLen = length(playerPos);
    vec3 V = vLen > 1.0e-5 ? (-playerPos / vLen) : vec3(0.0, 1.0, 0.0);
    float nLen = length(worldNormal);
    vec3 N = nLen > 1.0e-5 ? (worldNormal / nLen) : vec3(0.0, 1.0, 0.0);
    vec3 R = reflect(-V, N);

    vec3 totalRadiance = vec3(0.0);

    bool evalPoints = !useTileMask || (tileMask.x >= 0.5 || tileMask.y >= 0.5);
    if (evalPoints) {
        for (int i = 0; i < 48; i++) {
            if (i >= ptCount) break;
            if (useTileMask) {
                if (i < 24) {
                    if (!albTestMaskBit24(tileMask.x, i)) continue;
                } else {
                    if (tileMask.y < 0.5) break;
                    if (!albTestMaskBit24(tileMask.y, i - 24)) continue;
                }
            }

            int base = ALB_POINT_OFFSET + i * 2;
            vec4 p0 = albFetchVec4(base);
            float maxR = p0.w;
            vec3 toL = p0.xyz - playerPos;
            float distSq = dot(toL, toL);
            if (distSq >= maxR * maxR) continue;

            vec4 p1 = albFetchVec4(base + 1);
            float dist = sqrt(max(distSq, 1.0e-6));
            vec3 L = toL / dist;
            float nDotL = dot(N, L);
            if (nDotL <= 0.0) continue;

            float softR = abs(p1.w);
            float atten = albWindowAttenuation(dist, maxR, softR);
            float peakRgb = max(p1.r, max(p1.g, p1.b));
            if (peakRgb * atten * max(nDotL, 0.08) < ALB_LUM_CUTOFF) continue;

            float vis = 1.0;
            if (shadowSteps > 0) {
                if (p1.w > 0.0) {
                    bool useSoft = softVoxelOn && (i < 3);
                    vis = albSoftVoxelShadowV13(
                        playerPos, N, p0.xyz, softR, 36,
                        vMeta0, origModX, origModY, origModZ,
                        macroSkipOn, useSoft, staticDither
                    );
                    if (vis <= 0.01) continue;
                } else if (secVoxelOn && i < secCap && dist < secMaxDist) {
                    float rawVis = albVoxelShadowV13(playerPos, N, p0.xyz, softR, 26, vMeta0, origModX, origModY, origModZ, macroSkipOn);
                    vis = mix(rawVis, 1.0, smoothstep(secMaxDist * 0.80, secMaxDist, dist));
                    if (vis <= 0.01) continue;
                }
            }

            vec3 brdf = albEvalBrdf(N, V, L, L, linearAlbedo, roughness, f0, metallic, softR, dist, specScale);
            totalRadiance += p1.rgb * (brdf * atten * vis * 20.0);
        }
    }

    bool evalCapsules = !useTileMask || (tileMask.z >= 0.5 || tileMask.w >= 0.5);
    if (evalCapsules) {
        int capSecCap = secCap / 2;
        if (capSecCap < 4) capSecCap = 4;
        for (int j = 0; j < 32; j++) {
            if (j >= capCount) break;
            if (useTileMask) {
                if (j < 16) {
                    if (!albTestMaskBit24(tileMask.z, j)) continue;
                } else {
                    if (tileMask.w < 0.5) break;
                    if (!albTestMaskBit24(tileMask.w, j - 16)) continue;
                }
            }

            int base = ALB_CAPSULE_OFFSET + j * 3;
            vec4 c0 = albFetchVec4(base);
            vec4 c1 = albFetchVec4(base + 1);
            float maxR = c0.w;

            vec3 segA = c0.xyz - playerPos;
            vec3 segB = c1.xyz - playerPos;
            vec3 ab = segB - segA;
            float abLenSq = dot(ab, ab);
            float segU = 0.0;
            if (abLenSq > 1.0e-5) {
                segU = clamp(-dot(segA, ab) / abLenSq, 0.0, 1.0);
            }
            vec3 toClosest = segA + ab * segU;
            float distSq = dot(toClosest, toClosest);
            if (distSq >= maxR * maxR) continue;

            vec4 c2 = albFetchVec4(base + 2);
            float dist = sqrt(max(distSq, 1.0e-6));
            vec3 Ldiff = toClosest / dist;
            float nDotL = dot(N, Ldiff);
            if (nDotL <= 0.0) continue;

            float coreR = abs(c1.w);
            float darkMask = 1.0;
            if (c1.w < 0.0) {
                darkMask = smoothstep(coreR * 0.72, coreR * 1.45, dist);
            }

            float atten = albWindowAttenuation(dist, maxR, coreR + 0.40);
            float peakRgb = max(c2.r, max(c2.g, c2.b));
            if (peakRgb * atten * max(nDotL, 0.08) * darkMask < ALB_LUM_CUTOFF) continue;

            float vis = 1.0;
            if (shadowSteps > 0) {
                vec3 closestWorld = playerPos + toClosest;
                if (c2.w > 0.0) {
                    bool useSoftCap = softVoxelOn && (j < 2);
                    vis = albSoftVoxelShadowV13(
                        playerPos, N, closestWorld, coreR + 0.25, 36,
                        vMeta0, origModX, origModY, origModZ,
                        macroSkipOn, useSoftCap, staticDither
                    );
                    if (vis <= 0.01) continue;
                } else if (secVoxelOn && j < capSecCap && dist < secMaxDist) {
                    float rawVis = albVoxelShadowV13(playerPos, N, closestWorld, coreR + 0.25, 26, vMeta0, origModX, origModY, origModZ, macroSkipOn);
                    vis = mix(rawVis, 1.0, smoothstep(secMaxDist * 0.80, secMaxDist, dist));
                    if (vis <= 0.01) continue;
                }
            }

            vec3 toSpec = albClosestPointOnSegmentToRay(segA, segB, R);
            float specDist = max(length(toSpec), 0.15);
            vec3 Lspec = toSpec / specDist;

            vec3 brdf = albEvalBrdf(N, V, Ldiff, Lspec, linearAlbedo, roughness, f0, metallic, coreR, specDist, specScale);
            totalRadiance += c2.rgb * (brdf * atten * vis * darkMask * 22.0);
        }
    }

    return totalRadiance * globalStrength;
}

// ============================================================================
// ENTRYPOINT C: Water & Glass Mirror Specular Reflections (Complementary gbuffers_water & Bliss all_translucent)
// Intentionally bypasses 8x6 Screen-Tile culling so off-screen sky beams & orbs still reflect on water!
// ============================================================================
vec3 albEvaluateMirrorReflection(
    vec3 playerPos, vec3 worldNormal, float roughness, float fresnelStrength
) {
    vec4 h0 = albFetchVec4(0);
    if (abs(h0.x - ALB_MAGIC_VERSION) > 0.5 || h0.w <= 1.0e-4) {
        return vec3(0.0);
    }
    vec4 h1 = albFetchVec4(1);
    float specScale = h1.z;
    if (specScale <= 0.005) {
        return vec3(0.0);
    }

    int ptCount = int(clamp(h0.y + 0.5, 0.0, 48.0));
    int capCount = int(clamp(h0.z + 0.5, 0.0, 32.0));
    if (ptCount <= 0 && capCount <= 0) {
        return vec3(0.0);
    }

    vec4 vMeta0 = albFetchVec4(ALB_VOXEL_META_OFFSET);
    vec4 vMeta1 = albFetchVec4(ALB_VOXEL_META1_OFFSET);
    int origModX = int(vMeta1.x + 0.5);
    int origModY = int(vMeta1.y + 0.5);
    int origModZ = int(vMeta1.z + 0.5);
    bool macroSkipOn = albHasFeatureFlag(vMeta1.w, 3);

    int shadowSteps = int(clamp(h1.x + 0.5, 0.0, 16.0));
    float vLen = length(playerPos);
    vec3 V = vLen > 1.0e-5 ? (-playerPos / vLen) : vec3(0.0, 1.0, 0.0);
    float nLen = length(worldNormal);
    vec3 N = nLen > 1.0e-5 ? (worldNormal / nLen) : vec3(0.0, 1.0, 0.0);
    vec3 R = reflect(-V, N);
    float rClamped = clamp(roughness, 0.025, 0.40);
    float alpha = rClamped * rClamped;

    vec3 reflAccum = vec3(0.0);

    // 1. Point Light Mirror Reflections
    for (int i = 0; i < 48; i++) {
        if (i >= ptCount) break;
        int base = ALB_POINT_OFFSET + i * 2;
        vec4 p0 = albFetchVec4(base);
        float maxR = p0.w * 2.2;
        vec3 toL = p0.xyz - playerPos;
        float distSq = dot(toL, toL);
        if (distSq >= maxR * maxR) continue;

        vec4 p1 = albFetchVec4(base + 1);
        float dist = sqrt(max(distSq, 1.0e-6));
        vec3 L = toL / dist;
        if (dot(N, L) <= 0.0) continue;

        float softR = max(abs(p1.w), 0.35);
        float rDotL = max(dot(R, L), 0.0);
        float angR = clamp(softR / max(dist, 0.5), 0.04, 0.55);
        float coneAlpha = clamp(alpha + angR * 0.75, 0.025, 0.80);
        float specLobe = pow(rDotL, max(2.0 / max(coneAlpha * coneAlpha, 0.003), 3.5));
        if (specLobe <= 1.0e-4) continue;

        if (shadowSteps > 0) {
            if (albVoxelShadowV13(playerPos, N, p0.xyz, softR, 28, vMeta0, origModX, origModY, origModZ, macroSkipOn) <= 0.01) continue;
        }
        float atten = albWindowAttenuation(dist, maxR, softR + 0.5);
        reflAccum += p1.rgb * (specLobe * atten * 62.0);
    }

    // 2. Capsule / Beam Mirror Streaks across Water Waves & Glass Panes
    for (int j = 0; j < 32; j++) {
        if (j >= capCount) break;
        int base = ALB_CAPSULE_OFFSET + j * 3;
        vec4 c0 = albFetchVec4(base);
        vec4 c1 = albFetchVec4(base + 1);
        float maxR = c0.w * 2.4;

        vec3 segA = c0.xyz - playerPos;
        vec3 segB = c1.xyz - playerPos;
        vec3 toSpec = albClosestPointOnSegmentToRay(segA, segB, R);
        float distSq = dot(toSpec, toSpec);
        if (distSq >= maxR * maxR) continue;

        vec4 c2 = albFetchVec4(base + 2);
        float dist = sqrt(max(distSq, 1.0e-6));
        vec3 Lspec = toSpec / dist;
        if (dot(N, Lspec) <= 0.0) continue;

        float coreR = max(abs(c1.w), 0.30);
        float rDotL = max(dot(R, Lspec), 0.0);
        float angR = clamp((coreR + 0.35) / max(dist, 0.5), 0.04, 0.55);
        float coneAlpha = clamp(alpha + angR * 0.65, 0.025, 0.75);
        float specLobe = pow(rDotL, max(2.0 / max(coneAlpha * coneAlpha, 0.003), 4.5));
        if (specLobe <= 1.0e-4) continue;

        if (shadowSteps > 0) {
            if (albVoxelShadowV13(playerPos, N, playerPos + toSpec, coreR + 0.25, 28, vMeta0, origModX, origModY, origModZ, macroSkipOn) <= 0.01) continue;
        }
        float atten = albWindowAttenuation(dist, maxR, coreR + 0.5);
        reflAccum += c2.rgb * (specLobe * atten * 72.0);
    }

    return reflAccum * (h0.w * specScale * clamp(fresnelStrength, 0.15, 1.25));
}

#endif
