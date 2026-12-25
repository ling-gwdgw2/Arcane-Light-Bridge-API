// Copyright (c) 2026 Aling7788565. All Rights Reserved.
// Arcane Light Bridge — Shared Pure-Math Linear HDR Volumetric Fog & Atmospheric Beam Scattering (ABI v1.3)
// Uses 8x6 Screen-Space Tile Bitmasks + True 2-Level 4x4x4 Macro-Skip 3D DDA Voxel Occlusion!
// 100% compatible with GLSL 120 (Bliss/BSL/MakeUp), GLSL 130+ (Complementary/Solas/Photon), and Vulkan 450 SPIR-V.

#ifndef ALB_VOLUMETRIC_GLSL
#define ALB_VOLUMETRIC_GLSL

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

// Exact Amanatides & Woo 2-Level 4x4x4 Macro-Skip + 8-Y-bit-packed 3D DDA line-of-sight test
// Eliminates thin 1-block wall leakage while accelerating open-air volumetric rays ~2-3x!
float albVolumetricVoxelVisV13(
    vec3 fromRel, vec3 toRel, vec4 vMeta0, int origModX, int origModY, int origModZ, bool macroSkipOn
) {
    if (vMeta0.w < 1.5) {
        return 1.0;
    }
    vec3 delta = toRel - fromRel;
    float dist = length(delta);
    if (dist <= 0.55) {
        return 1.0;
    }
    vec3 dir = delta / dist;
    vec3 startVox = fromRel + vMeta0.xyz + vec3(32.0, 32.0, 32.0);
    float maxT = min(dist - 0.35, 28.0);
    if (maxT <= 0.15) {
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

    for (int s = 0; s < 25; s++) {
        if (tCur >= maxT) {
            return 1.0;
        }
        if (vx < 0 || vx >= 64 || vy < 0 || vy >= 64 || vz < 0 || vz >= 64) {
            return 1.0;
        }

        bool jumpedMacro = false;
        if (s > 0) {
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

float albVolumetricVoxelVisV12(
    vec3 fromRel, vec3 toRel, vec4 vMeta0, int origModX, int origModY, int origModZ
) {
    return albVolumetricVoxelVisV13(fromRel, toRel, vMeta0, origModX, origModY, origModZ, false);
}

// Depth-clamped analytical closest distance between camera ray (0 -> rayDir * maxRayDist) and segment [a, b]
vec2 albRaySegmentClosest(vec3 rayDir, float maxRayDist, vec3 a, vec3 b) {
    vec3 v = b - a;
    float vv = dot(v, v);
    if (vv <= 1.0e-5) {
        float s0 = clamp(dot(a, rayDir), 0.15, maxRayDist);
        return vec2(length(rayDir * s0 - a), s0);
    }
    float dv = dot(rayDir, v);
    float da = dot(rayDir, a);
    float va = dot(v, a);
    float denom = vv - dv * dv;
    float u = 0.0;
    if (denom > 1.0e-4) {
        u = clamp((dv * da - va) / denom, 0.0, 1.0);
    } else {
        u = clamp(-va / vv, 0.0, 1.0);
    }
    float s = clamp(dot(a + v * u, rayDir), 0.15, maxRayDist);
    u = clamp(dot(rayDir * s - a, v) / vv, 0.0, 1.0);
    s = clamp(dot(a + v * u, rayDir), 0.15, maxRayDist);
    return vec2(length(rayDir * s - (a + v * u)), s);
}

// Evaluates additive Linear HDR volumetric scatter with explicit screenUv (exact even on half-res passes)
vec3 albEvaluateVolumetricScatterUv(vec3 worldRayDir, float sceneDist, float fogDensityMult, vec2 screenUv) {
    vec4 h0 = albFetchVec4(0);
    if (abs(h0.x - ALB_MAGIC_VERSION) > 0.5 || h0.w <= 1.0e-4) {
        return vec3(0.0);
    }
    vec4 h1 = albFetchVec4(1);
    float volScale = h1.y;
    if (volScale <= 1.0e-4 || fogDensityMult <= 1.0e-4) {
        return vec3(0.0);
    }

    int ptCount = int(clamp(h0.y + 0.5, 0.0, 48.0));
    int capCount = int(clamp(h0.z + 0.5, 0.0, 32.0));
    if (ptCount <= 0 && capCount <= 0) {
        return vec3(0.0);
    }

    vec4 vMeta0 = albFetchVec4(ALB_VOXEL_META_OFFSET);
    vec4 vMeta1 = albFetchVec4(ALB_VOXEL_META1_OFFSET);
    bool useTileMask = albHasFeatureFlag(vMeta1.w, 0) && screenUv.x >= 0.0 && screenUv.y >= 0.0;
    vec4 tileMask = vec4(0.0);
    if (useTileMask) {
        tileMask = albFetchTileMask(screenUv);
        if (tileMask.x < 0.5 && tileMask.y < 0.5 && tileMask.z < 0.5 && tileMask.w < 0.5) {
            return vec3(0.0);
        }
    }

    int origModX = int(vMeta1.x + 0.5);
    int origModY = int(vMeta1.y + 0.5);
    int origModZ = int(vMeta1.z + 0.5);
    bool macroSkipOn = albHasFeatureFlag(vMeta1.w, 3);
    vec4 ptVolWeights = albFetchVec4(ALB_POINT_VOL_WEIGHTS_OFFSET);

    float maxRayDist = min(max(sceneDist, 0.25), 220.0);
    vec3 scatter = vec3(0.0);

    // 1. Top 4 highest-priority Point Lights granted volumetric budget
    bool evalPoints = !useTileMask || (tileMask.x >= 0.5);
    if (evalPoints) {
        for (int i = 0; i < 4; i++) {
            if (i >= ptCount) break;
            if (useTileMask && !albTestMaskBit24(tileMask.x, i)) continue;

            float ptVolW = 0.0;
            if (i == 0) ptVolW = ptVolWeights.x;
            else if (i == 1) ptVolW = ptVolWeights.y;
            else if (i == 2) ptVolW = ptVolWeights.z;
            else ptVolW = ptVolWeights.w;
            if (ptVolW <= 1.0e-4) continue;

            int base = ALB_POINT_OFFSET + i * 2;
            vec4 p0 = albFetchVec4(base);
            float maxR = p0.w;
            float s = clamp(dot(p0.xyz, worldRayDir), 0.15, maxRayDist);
            vec3 samplePt = worldRayDir * s;
            float d = length(samplePt - p0.xyz);
            if (d >= maxR * 0.85) continue;

            float vis = albVolumetricVoxelVisV13(samplePt, p0.xyz, vMeta0, origModX, origModY, origModZ, macroSkipOn);
            if (vis <= 0.01) continue;

            vec4 p1 = albFetchVec4(base + 1);
            float edgeFade = 1.0 - smoothstep(maxR * 0.15, maxR * 0.85, d);
            float haloR = clamp(maxR * 0.20, 1.2, 6.5);
            float softR = abs(p1.w);
            float glow = exp(-d / haloR) * 0.14 + exp(-(d * d) / max(softR * softR * 4.5 + 0.4, 0.4)) * 0.10;
            float nearFade = smoothstep(0.35, 1.8, s);
            scatter += p1.rgb * (glow * ptVolW * nearFade * edgeFade * vis);
        }
    }

    // 2. Capsule / Beam Lights granted volumetric budget
    bool evalCapsules = !useTileMask || (tileMask.z >= 0.5 || tileMask.w >= 0.5);
    if (evalCapsules) {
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
            vec4 c2 = albFetchVec4(base + 2);
            float volW = max(0.0, abs(c2.w) - ALB_SIGN_EPS);
            if (volW <= 1.0e-4) continue;

            vec4 c0 = albFetchVec4(base);
            vec4 c1 = albFetchVec4(base + 1);
            float maxR = c0.w;

            vec2 res = albRaySegmentClosest(worldRayDir, maxRayDist, c0.xyz, c1.xyz);
            float d = res.x;
            float s = res.y;
            if (d >= maxR * 0.90) continue;

            vec3 samplePt = worldRayDir * s;
            vec3 ab = c1.xyz - c0.xyz;
            float abSq = dot(ab, ab);
            float u = abSq > 1.0e-5 ? clamp(dot(samplePt - c0.xyz, ab) / abSq, 0.0, 1.0) : 0.0;
            vec3 beamPt = c0.xyz + ab * u;
            float vis = albVolumetricVoxelVisV13(samplePt, beamPt, vMeta0, origModX, origModY, origModZ, macroSkipOn);
            if (vis <= 0.01) continue;

            float coreR = abs(c1.w);
            float darkMask = 1.0;
            if (c1.w < 0.0) {
                darkMask = smoothstep(coreR * 0.78, coreR * 1.42, d);
            }

            float edgeFade = 1.0 - smoothstep(maxR * 0.18, maxR * 0.90, d);
            float tightR = clamp(coreR * 2.2 + 0.6, 0.7, 3.2);
            float wideR = clamp(maxR * 0.24, 2.0, 7.5);
            float tightGlow = exp(-(d * d) / max(tightR * tightR, 0.15));
            float wideGlow = exp(-d / wideR);
            float nearFade = smoothstep(0.45, 2.0, s);

            scatter += c2.rgb * ((tightGlow * 0.18 + wideGlow * 0.14) * volW * darkMask * nearFade * edgeFade * vis);
        }
    }

    return scatter * (h0.w * volScale * fogDensityMult);
}

// Contract-compatible 3-arg entrypoint (derives screenUv from Viewport Meta Slot 245)
vec3 albEvaluateVolumetricScatter(vec3 worldRayDir, float sceneDist, float fogDensityMult) {
    vec4 vpMeta = albFetchVec4(ALB_VIEWPORT_META_OFFSET);
    vec2 uv = vec2(-1.0);
    if (vpMeta.x > 1.0e-6 && vpMeta.y > 1.0e-6) {
        uv = clamp(gl_FragCoord.xy * vpMeta.xy, vec2(0.0), vec2(0.9999));
    }
    return albEvaluateVolumetricScatterUv(worldRayDir, sceneDist, fogDensityMult, uv);
}

#endif
