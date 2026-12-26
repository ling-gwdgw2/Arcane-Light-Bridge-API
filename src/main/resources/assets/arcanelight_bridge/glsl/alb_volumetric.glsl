// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
// Arcane Light Bridge — Shared Pure-Math Linear HDR Volumetric Fog & Atmospheric Beam/Cone/Ring Scattering (ABI v2.0)
// Uses 8x6 Screen-Space Tile Bitmasks (Point/Capsule + Extended Spot/Area) + 2-Level 4x4x4 Macro-Skip 3D DDA Voxel Occlusion!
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
const int ALB_HEADER2_OFFSET = 247;
const int ALB_XZ_GRID_META_OFFSET = 248;
const int ALB_REFL_BOUNDS_OFFSET = 249;
const int ALB_SPOT_OFFSET = 256;
const int ALB_AREA_OFFSET = 320;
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

    for (int s = 0; s < 37; s++) {
        if (tCur >= maxT) {
            return 1.0;
        }
        if (vx < 0 || vx >= 64 || vy < 0 || vy >= 64 || vz < 0 || vz >= 64) {
            return 1.0;
        }

        bool jumpedMacro = false;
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
// Smoothly regularizes near-parallel rays (sinSq -> 0) toward the clamped visible midpoint on [0.15, maxRayDist]
// so sweeping across forward-aimed beams never teleports s or creates vertical brightness cliffs.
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
    float denom = max(vv - dv * dv, 0.0);
    float sinSq = denom / vv;

    float sA = da;
    float sB = da + dv;
    float sSegLo = clamp(min(sA, sB), 0.15, maxRayDist);
    float sSegHi = clamp(max(sA, sB), 0.15, maxRayDist);
    float sVisMid = 0.5 * (sSegLo + sSegHi);
    float uMid = clamp(dot(rayDir * sVisMid - a, v) / vv, 0.0, 1.0);

    float wPar = smoothstep(0.04, 0.0, sinSq);
    float reg = vv * 0.01 * wPar + 1.0e-5;
    float u = clamp((dv * da - va + reg * uMid) / (denom + reg), 0.0, 1.0);

    float s = clamp(dot(a + v * u, rayDir), 0.15, maxRayDist);
    u = clamp(dot(rayDir * s - a, v) / vv, 0.0, 1.0);
    s = clamp(dot(a + v * u, rayDir), 0.15, maxRayDist);
    return vec2(length(rayDir * s - (a + v * u)), s);
}

// Analytical intersection of camera ray [0.15, maxRayDist] with a conservative bounding cylinder
// of radius `radius` and axial span [-radius, segLen + radius] around capsule segment [a, b].
// Returns vec2(sLo, sHi) with sHi <= sLo on miss; completely singularity-free for close-up & parallel rays.
vec2 albRayCapsuleInterval(vec3 rayDir, float maxRayDist, vec3 a, vec3 b, float radius) {
    vec3 v = b - a;
    float vv = dot(v, v);
    if (vv <= 1.0e-5) {
        float bSph = dot(a, rayDir);
        float cSph = dot(a, a) - radius * radius;
        float discSph = bSph * bSph - cSph;
        if (discSph <= 0.0) {
            return vec2(1.0, 0.0);
        }
        float sqSph = sqrt(discSph);
        return vec2(max(0.15, bSph - sqSph), min(maxRayDist, bSph + sqSph));
    }

    float segLen = sqrt(vv);
    vec3 axis = v / segLen;
    float dPar = dot(rayDir, axis);
    float oPar = -dot(a, axis);
    vec3 dPerp = rayDir - axis * dPar;
    vec3 oPerp = -a - axis * oPar;

    float A = dot(dPerp, dPerp);
    float B = dot(dPerp, oPerp);
    float C = dot(oPerp, oPerp) - radius * radius;

    float sLo = 0.15;
    float sHi = maxRayDist;

    if (A > 1.0e-6) {
        float disc = B * B - A * C;
        if (disc <= 0.0) {
            return vec2(1.0, 0.0);
        }
        float sq = sqrt(disc);
        float r1 = 0.0;
        float r2 = 0.0;
        if (B >= 0.0) {
            float q = -(B + sq);
            r1 = q / A;
            if (abs(q) > 1.0e-6) {
                r2 = C / q;
            } else {
                r2 = (-B + sq) / A;
            }
        } else {
            float q = -(B - sq);
            r2 = q / A;
            if (abs(q) > 1.0e-6) {
                r1 = C / q;
            } else {
                r1 = (-B - sq) / A;
            }
        }
        if (r1 > r2) {
            float tmp = r1;
            r1 = r2;
            r2 = tmp;
        }
        sLo = max(sLo, r1);
        sHi = min(sHi, r2);
    } else if (C > 0.0) {
        return vec2(1.0, 0.0);
    }

    if (abs(dPar) > 1.0e-5) {
        float t0 = (-radius - oPar) / dPar;
        float t1 = (segLen + radius - oPar) / dPar;
        if (t0 > t1) {
            float tmpT = t0;
            t0 = t1;
            t1 = tmpT;
        }
        sLo = max(sLo, t0);
        sHi = min(sHi, t1);
    } else if (oPar < -radius || oPar > segLen + radius) {
        return vec2(1.0, 0.0);
    }

    return vec2(sLo, sHi);
}

// Analytical intersection of camera ray [0.15, maxRayDist] with sphere(center, radius).
// Returns vec2(sLo, sHi) with sHi <= sLo on miss.
vec2 albRaySphereInterval(vec3 rayDir, float maxRayDist, vec3 center, float radius) {
    float bSph = dot(center, rayDir);
    float cSph = dot(center, center) - radius * radius;
    float disc = bSph * bSph - cSph;
    if (disc <= 0.0) {
        return vec2(1.0, 0.0);
    }
    float sq = sqrt(disc);
    return vec2(max(0.15, bSph - sq), min(maxRayDist, bSph + sq));
}

// Exact analytical intersection of camera ray [0.15, maxRayDist] with a Spot cone + bounding sphere.
// Returns vec2(sLo, sHi) with sHi <= sLo on miss; completely singularity-free for parallel & grazing rays.
vec2 albRaySpotConeInterval(vec3 rayDir, float maxRayDist, vec3 spotPos, vec3 spotDir, float cosOuter, float maxR) {
    float rEff = maxR * 0.92;
    float bSph = dot(spotPos, rayDir);
    float cSph = dot(spotPos, spotPos) - rEff * rEff;
    float discSph = bSph * bSph - cSph;
    if (discSph <= 0.0) {
        return vec2(1.0, 0.0);
    }
    float sqrtSph = sqrt(discSph);
    float sLo = max(0.15, bSph - sqrtSph);
    float sHi = min(maxRayDist, bSph + sqrtSph);
    if (sHi <= sLo + 0.02) {
        return vec2(1.0, 0.0);
    }

    vec3 o = -spotPos;
    float dD = dot(rayDir, spotDir);
    float oD = dot(o, spotDir);
    if (dD > 1.0e-5) {
        sLo = max(sLo, -oD / dD);
    } else if (dD < -1.0e-5) {
        sHi = min(sHi, -oD / dD);
    } else if (oD <= 0.0) {
        return vec2(1.0, 0.0);
    }
    if (sHi <= sLo + 0.02) {
        return vec2(1.0, 0.0);
    }

    float cosO = max(cosOuter, 0.01);
    float c2 = cosO * cosO;
    float A = dD * dD - c2;
    float B = dD * oD - c2 * dot(rayDir, o);
    float C = oD * oD - c2 * dot(o, o);

    if (abs(A) > 1.0e-4) {
        float disc = B * B - A * C;
        if (A > 0.0) {
            if (disc > 0.0) {
                float sq = sqrt(disc);
                float r1 = 0.0;
                float r2 = 0.0;
                if (B >= 0.0) {
                    float q = -(B + sq);
                    r1 = q / A;
                    if (abs(q) > 1.0e-6) {
                        r2 = C / q;
                    } else {
                        r2 = (-B + sq) / A;
                    }
                } else {
                    float q = -(B - sq);
                    r2 = q / A;
                    if (abs(q) > 1.0e-6) {
                        r1 = C / q;
                    } else {
                        r1 = (-B - sq) / A;
                    }
                }
                if (dD > 0.0) {
                    sLo = max(sLo, r2);
                } else {
                    sHi = min(sHi, r1);
                }
            }
        } else {
            if (disc <= 0.0) {
                return vec2(1.0, 0.0);
            }
            float sq = sqrt(disc);
            float r1 = 0.0;
            float r2 = 0.0;
            if (B >= 0.0) {
                float q = -(B + sq);
                r2 = q / A;
                if (abs(q) > 1.0e-6) {
                    r1 = C / q;
                } else {
                    r1 = (-B + sq) / A;
                }
            } else {
                float q = -(B - sq);
                r1 = q / A;
                if (abs(q) > 1.0e-6) {
                    r2 = C / q;
                } else {
                    r2 = (-B - sq) / A;
                }
            }
            if (r1 > r2) {
                float tmp = r1;
                r1 = r2;
                r2 = tmp;
            }
            sLo = max(sLo, r1);
            sHi = min(sHi, r2);
        }
    } else {
        if (B > 1.0e-5) {
            sLo = max(sLo, -C / (2.0 * B));
        } else if (B < -1.0e-5) {
            sHi = min(sHi, -C / (2.0 * B));
        } else if (C < 0.0) {
            return vec2(1.0, 0.0);
        }
    }
    return vec2(sLo, sHi);
}

// Guarded Spot Light cone falloff for volumetric god-rays (GLSL 120 / SPIR-V safe, zero pow(0, y) NaN)
float albVolSpotConeFalloff(vec3 fromSpotDir, vec3 spotDir, float cosOuter, float cosInner, float penumbraExp) {
    float cosTheta = dot(fromSpotDir, spotDir);
    if (cosTheta <= cosOuter) {
        return 0.0;
    }
    float raw = clamp((cosTheta - cosOuter) / max(cosInner - cosOuter, 1.0e-4), 0.0, 1.0);
    float smoothC = raw * raw * (3.0 - 2.0 * raw);
    if (smoothC <= 1.0e-4) {
        return 0.0;
    }
    if (abs(penumbraExp - 1.0) <= 0.02) {
        return smoothC;
    }
    return pow(smoothC, penumbraExp);
}

// Closest point on Disc / Ring / Rect planar emitter for volumetric atmospheric halo
vec3 albVolAreaClosestPoint(vec3 pRel, vec3 center, vec3 normal, vec3 tangent, float outerOrHalfW, float shapeParam) {
    vec3 rel = pRel - center;
    vec3 inPlane = rel - normal * dot(rel, normal);
    if (shapeParam < -1.0e-4) {
        vec3 bitan = cross(normal, tangent);
        float halfH = -shapeParam;
        float u = clamp(dot(inPlane, tangent), -outerOrHalfW, outerOrHalfW);
        float v = clamp(dot(inPlane, bitan), -halfH, halfH);
        return center + tangent * u + bitan * v;
    }
    float rLen = length(inPlane);
    float innerR = max(shapeParam, 0.0);
    if (rLen <= 1.0e-5) {
        if (innerR > 1.0e-4) {
            return center + tangent * innerR;
        }
        return center;
    }
    float clampedR = clamp(rLen, innerR, outerOrHalfW);
    return center + inPlane * (clampedR / rLen);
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

    vec4 vMeta0 = albFetchVec4(ALB_VOXEL_META_OFFSET);
    vec4 vMeta1 = albFetchVec4(ALB_VOXEL_META1_OFFSET);

    int ptCount = int(clamp(h0.y + 0.5, 0.0, 48.0));
    int capCount = int(clamp(h0.z + 0.5, 0.0, 32.0));
    int spotCount = 0;
    int areaCount = 0;
    if (albHasFeatureFlag(vMeta1.w, 5)) {
        vec4 h2 = albFetchVec4(ALB_HEADER2_OFFSET);
        spotCount = int(clamp(h2.y + 0.5, 0.0, 16.0));
        areaCount = int(clamp(h2.z + 0.5, 0.0, 16.0));
    }
    if (ptCount <= 0 && capCount <= 0 && spotCount <= 0 && areaCount <= 0) {
        return vec3(0.0);
    }

    bool useTileMask = albHasFeatureFlag(vMeta1.w, 0) && screenUv.x >= 0.0 && screenUv.y >= 0.0;
    bool useExtTileMask = useTileMask && albHasFeatureFlag(vMeta1.w, 7);
    vec4 tileMask = vec4(0.0);
    vec4 extTileMask = vec4(0.0);
    if (useTileMask) {
        tileMask = albFetchTileMask(screenUv);
        bool ptCapEmpty = (tileMask.x < 0.5 && tileMask.y < 0.5 && tileMask.z < 0.5 && tileMask.w < 0.5);
        bool extEmpty = true;
        if (spotCount > 0 || areaCount > 0) {
            if (useExtTileMask) {
                extTileMask = albFetchExtTileMask(screenUv);
                extEmpty = (extTileMask.x < 0.5 && extTileMask.y < 0.5);
            } else {
                extEmpty = false;
            }
        }
        if (ptCapEmpty && extEmpty) {
            return vec3(0.0);
        }
    }

    int origModX = int(vMeta1.x + 0.5);
    int origModY = int(vMeta1.y + 0.5);
    int origModZ = int(vMeta1.z + 0.5);
    bool macroSkipOn = albHasFeatureFlag(vMeta1.w, 3);
    vec4 ptVolWeights = albFetchVec4(ALB_POINT_VOL_WEIGHTS_OFFSET);

    // Pull slightly back from the depth surface so s==0 catches 1-block walls without self-occluding lights in front
    float maxRayDist = min(max(sceneDist - 0.08, 0.15), 220.0);
    vec3 scatter = vec3(0.0);

    // 1. Top 4 highest-priority Point Lights granted volumetric budget
    bool evalPoints = (ptCount > 0) && (!useTileMask || (tileMask.x >= 0.5));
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
            float rawSoft = abs(p1.w);
            if (rawSoft > 48.0) rawSoft -= 64.0;
            float softR = max(rawSoft, 0.05);
            float glow = exp(-d / haloR) * 0.14 + exp(-(d * d) / max(softR * softR * 4.5 + 0.4, 0.4)) * 0.10;
            float nearFade = smoothstep(0.35, 1.8, s);
            scatter += p1.rgb * (glow * ptVolW * nearFade * edgeFade * vis);
        }
    }

    // 2. Capsule / Beam Lights granted volumetric budget (dual-scale stratified integration: zero close-up nearFade cliff)
    bool evalCapsules = (capCount > 0) && (!useTileMask || (tileMask.z >= 0.5 || tileMask.w >= 0.5));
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
            float rawVol = abs(c2.w);
            if (rawVol > 48.0) rawVol -= 64.0;
            float volW = max(0.0, rawVol - ALB_SIGN_EPS);
            if (volW <= 1.0e-4) continue;

            vec4 c0 = albFetchVec4(base);
            vec4 c1 = albFetchVec4(base + 1);
            float maxR = c0.w;
            float rWide = maxR * 0.90;

            vec2 wideIv = albRayCapsuleInterval(worldRayDir, maxRayDist, c0.xyz, c1.xyz, rWide);
            float segSpan = wideIv.y - wideIv.x;
            if (segSpan <= 0.02) continue;

            vec3 ab = c1.xyz - c0.xyz;
            float abSq = dot(ab, ab);
            float coreR = abs(c1.w);
            bool hasVoidCore = c1.w < 0.0;
            float tightR = clamp(coreR * 2.2 + 0.6, 0.7, 3.2);
            float wideR = clamp(maxR * 0.24, 2.0, 7.5);
            float rTight = min(tightR * 2.6, rWide);
            float wideNorm = segSpan / (segSpan + 2.0 * wideR);

            float wideAccum = 0.0;
            float peakScore = 0.0;
            vec3 peakSamplePt = worldRayDir * (0.5 * (wideIv.x + wideIv.y));
            vec3 peakBeamPt = c0.xyz;

            for (int tIdx = 0; tIdx < 4; tIdx++) {
                float sTap = mix(wideIv.x, wideIv.y, (float(tIdx) + 0.5) * 0.25);
                vec3 tapPt = worldRayDir * sTap;
                float u = 0.0;
                if (abSq > 1.0e-5) {
                    u = clamp(dot(tapPt - c0.xyz, ab) / abSq, 0.0, 1.0);
                }
                vec3 beamPt = c0.xyz + ab * u;
                float d = length(tapPt - beamPt);
                if (d >= rWide) continue;

                float darkMask = 1.0;
                if (hasVoidCore) {
                    darkMask = smoothstep(coreR * 0.78, coreR * 1.42, d);
                }
                float edgeFade = 1.0 - smoothstep(maxR * 0.18, rWide, d);
                float nearFade = smoothstep(0.45, 2.0, sTap);
                float wTap = exp(-d / wideR) * darkMask * nearFade * edgeFade;
                wideAccum += wTap;
                float tapScore = wTap * wideNorm * 0.44;
                if (tapScore > peakScore) {
                    peakScore = tapScore;
                    peakSamplePt = tapPt;
                    peakBeamPt = beamPt;
                }
            }
            float capScatter = (wideAccum * 0.25) * wideNorm * 0.44;

            // Dedicated tight inner-capsule interval captures crisp beam core at any distance without undersampling
            vec2 tightIv = albRayCapsuleInterval(worldRayDir, maxRayDist, c0.xyz, c1.xyz, rTight);
            float tSpan = tightIv.y - tightIv.x;
            if (tSpan > 0.02) {
                float tightNorm = tSpan / (tSpan + 2.0 * tightR);
                float tightDenom = max(tightR * tightR, 0.15);
                float tightAccum = 0.0;
                for (int tIdx = 0; tIdx < 4; tIdx++) {
                    float sTap = mix(tightIv.x, tightIv.y, (float(tIdx) + 0.5) * 0.25);
                    vec3 tapPt = worldRayDir * sTap;
                    float u = 0.0;
                    if (abSq > 1.0e-5) {
                        u = clamp(dot(tapPt - c0.xyz, ab) / abSq, 0.0, 1.0);
                    }
                    vec3 beamPt = c0.xyz + ab * u;
                    float d = length(tapPt - beamPt);
                    if (d >= rTight) continue;

                    float darkMask = 1.0;
                    if (hasVoidCore) {
                        darkMask = smoothstep(coreR * 0.78, coreR * 1.42, d);
                    }
                    float edgeFade = 1.0 - smoothstep(maxR * 0.18, rWide, d);
                    float tightWin = 1.0 - smoothstep(rTight * 0.45, rTight, d);
                    float nearFade = smoothstep(0.45, 2.0, sTap);
                    float tTap = exp(-(d * d) / tightDenom) * darkMask * nearFade * edgeFade * tightWin;
                    tightAccum += tTap;
                    float tapScore = tTap * tightNorm * 0.80;
                    if (tapScore > peakScore) {
                        peakScore = tapScore;
                        peakSamplePt = tapPt;
                        peakBeamPt = beamPt;
                    }
                }
                capScatter += (tightAccum * 0.25) * tightNorm * 0.80;
            }

            if (capScatter <= 1.0e-5) continue;
            float vis = albVolumetricVoxelVisV13(peakSamplePt, peakBeamPt, vMeta0, origModX, origModY, origModZ, macroSkipOn);
            if (vis <= 0.01) continue;

            scatter += c2.rgb * (capScatter * volW * vis);
        }
    }

    // 3. ABI v2.0 Directional Spot Lights (Volumetric God-Ray Cones)
    bool evalSpots = (spotCount > 0) && (!useExtTileMask || (extTileMask.x >= 0.5));
    if (evalSpots) {
        for (int k = 0; k < 16; k++) {
            if (k >= spotCount) break;
            if (useExtTileMask && !albTestMaskBit24(extTileMask.x, k)) continue;

            int base = ALB_SPOT_OFFSET + k * 4;
            vec4 s2 = albFetchVec4(base + 2);
            float rawVol = abs(s2.w);
            if (rawVol > 48.0) rawVol -= 64.0;
            float volW = max(0.0, rawVol - ALB_SIGN_EPS);
            if (volW <= 1.0e-4) continue;

            vec4 s0 = albFetchVec4(base);
            vec4 s1 = albFetchVec4(base + 1);
            vec4 s3 = albFetchVec4(base + 3);
            float maxR = s0.w;
            vec3 spotPos = s0.xyz;
            vec3 spotDir = s1.xyz;
            float cosOuter = s1.w;
            float cosInner = s3.x;
            float penExp = s3.z;
            float sinOuter = max(s3.w, 0.08);

            // Exact ray-cone + bounding-sphere overlap interval [sLo, sHi] (zero parallel-ray cliff)
            vec2 coneIv = albRaySpotConeInterval(worldRayDir, maxRayDist, spotPos, spotDir, cosOuter, maxR);
            float sLo = coneIv.x;
            float sHi = coneIv.y;
            float segSpan = sHi - sLo;
            if (segSpan <= 0.05) continue;
            float span = clamp(maxR * sinOuter * 0.45, 0.55, 3.2);
            float spanRatio = clamp(segSpan / max(2.0 * span, 0.1), 0.0, 1.0);

            // 3 stratified taps strictly inside [sLo, sHi] (prevents wall/near-plane boundary tap stacking)
            float coneAccum = 0.0;
            float peakW = 0.0;
            vec3 peakSamplePt = worldRayDir * (0.5 * (sLo + sHi));

            for (int tIdx = 0; tIdx < 3; tIdx++) {
                float frac = (float(tIdx) + 0.5) / 3.0;
                float sTap = mix(sLo, sHi, frac);
                vec3 tapPt = worldRayDir * sTap;
                vec3 fromSpot = tapPt - spotPos;
                float dSpot = length(fromSpot);
                if (dSpot <= 0.12 || dSpot >= maxR * 0.92) continue;

                float coneAtt = albVolSpotConeFalloff(fromSpot / dSpot, spotDir, cosOuter, cosInner, penExp);
                if (coneAtt <= 1.0e-4) continue;

                float distFade = 1.0 - smoothstep(maxR * 0.15, maxR * 0.92, dSpot);
                float invFalloff = 1.0 / (dSpot * 0.45 + 1.0);
                float nearFade = smoothstep(0.35, 1.8, sTap);
                float wTap = coneAtt * distFade * invFalloff * nearFade;
                coneAccum += wTap;
                if (wTap > peakW) {
                    peakW = wTap;
                    peakSamplePt = tapPt;
                }
            }

            if (coneAccum <= 1.0e-4) continue;
            float vis = albVolumetricVoxelVisV13(peakSamplePt, spotPos, vMeta0, origModX, origModY, origModZ, macroSkipOn);
            if (vis <= 0.01) continue;

            scatter += s2.rgb * (coneAccum * spanRatio * 0.095 * volW * vis);
        }
    }

    // 4. ABI v2.0 Unified Planar Area / Ring / Disc / Rect Volumetric Halo (dual-scale spherical interval: zero close-up cliff)
    bool evalAreas = (areaCount > 0) && (!useExtTileMask || (extTileMask.y >= 0.5));
    if (evalAreas) {
        for (int m = 0; m < 16; m++) {
            if (m >= areaCount) break;
            if (useExtTileMask && !albTestMaskBit24(extTileMask.y, m)) continue;

            int base = ALB_AREA_OFFSET + m * 4;
            vec4 a2 = albFetchVec4(base + 2);
            float rawVol = abs(a2.w);
            if (rawVol > 48.0) rawVol -= 64.0;
            float volW = max(0.0, rawVol - ALB_SIGN_EPS);
            if (volW <= 1.0e-4) continue;

            vec4 a0 = albFetchVec4(base);
            vec4 a1 = albFetchVec4(base + 1);
            vec4 a3 = albFetchVec4(base + 3);
            float maxR = a0.w;
            float outerOrHalfW = abs(a1.w);

            // Evaluate single-sided visibility from camera's signed side of the emitter plane (-dot(a0, a1))
            // so plane-intersection samples never bleed on the dark back or dim the emitting front.
            float sideFade = 1.0;
            if (a1.w < 0.0) {
                float sideDot = -dot(a0.xyz, a1.xyz);
                if (sideDot <= -0.20) continue;
                sideFade = smoothstep(-0.20, 0.25, sideDot);
            }

            float shapeExtent = outerOrHalfW;
            if (a3.w < -1.0e-4) {
                shapeExtent = length(vec2(outerOrHalfW, -a3.w));
            }
            float rCutoff = maxR * 0.85;
            float rWide = rCutoff + shapeExtent;

            vec2 wideIv = albRaySphereInterval(worldRayDir, maxRayDist, a0.xyz, rWide);
            float segSpan = wideIv.y - wideIv.x;
            if (segSpan <= 0.02) continue;

            float haloR = clamp(maxR * 0.22, 1.1, 6.0);
            float coreSpread = clamp(outerOrHalfW * 0.6 + 0.45, 0.5, 3.0);
            float wideNorm = segSpan / (segSpan + 2.0 * haloR);

            float wideAccum = 0.0;
            float peakScore = 0.0;
            vec3 peakSamplePt = worldRayDir * (0.5 * (wideIv.x + wideIv.y));
            vec3 peakEmitPt = a0.xyz;

            for (int tIdx = 0; tIdx < 4; tIdx++) {
                float sTap = mix(wideIv.x, wideIv.y, (float(tIdx) + 0.5) * 0.25);
                vec3 tapPt = worldRayDir * sTap;
                vec3 emitPt = albVolAreaClosestPoint(tapPt, a0.xyz, a1.xyz, a3.xyz, outerOrHalfW, a3.w);
                float d = length(tapPt - emitPt);
                if (d >= rCutoff) continue;

                float edgeFade = 1.0 - smoothstep(maxR * 0.15, rCutoff, d);
                float nearFade = smoothstep(0.35, 1.8, sTap);
                float wTap = exp(-d / haloR) * edgeFade * nearFade;
                wideAccum += wTap;
                float tapScore = wTap * wideNorm * 0.33;
                if (tapScore > peakScore) {
                    peakScore = tapScore;
                    peakSamplePt = tapPt;
                    peakEmitPt = emitPt;
                }
            }
            float areaScatter = (wideAccum * 0.25) * wideNorm * 0.33;

            float tCutoff = min(coreSpread * 2.5, rCutoff);
            float rTight = min(tCutoff + shapeExtent, rWide);
            vec2 tightIv = albRaySphereInterval(worldRayDir, maxRayDist, a0.xyz, rTight);
            float tSpan = tightIv.y - tightIv.x;
            if (tSpan > 0.02) {
                float tightNorm = tSpan / (tSpan + 2.0 * coreSpread);
                float coreDenom = max(coreSpread * coreSpread, 0.25);
                float tightAccum = 0.0;
                for (int tIdx = 0; tIdx < 4; tIdx++) {
                    float sTap = mix(tightIv.x, tightIv.y, (float(tIdx) + 0.5) * 0.25);
                    vec3 tapPt = worldRayDir * sTap;
                    vec3 emitPt = albVolAreaClosestPoint(tapPt, a0.xyz, a1.xyz, a3.xyz, outerOrHalfW, a3.w);
                    float d = length(tapPt - emitPt);
                    if (d >= tCutoff) continue;

                    float edgeFade = 1.0 - smoothstep(maxR * 0.15, rCutoff, d);
                    float tightWin = 1.0 - smoothstep(tCutoff * 0.45, tCutoff, d);
                    float nearFade = smoothstep(0.35, 1.8, sTap);
                    float tTap = exp(-(d * d) / coreDenom) * edgeFade * tightWin * nearFade;
                    tightAccum += tTap;
                    float tapScore = tTap * tightNorm * 0.28;
                    if (tapScore > peakScore) {
                        peakScore = tapScore;
                        peakSamplePt = tapPt;
                        peakEmitPt = emitPt;
                    }
                }
                areaScatter += (tightAccum * 0.25) * tightNorm * 0.28;
            }

            if (areaScatter <= 1.0e-5) continue;
            float vis = albVolumetricVoxelVisV13(peakSamplePt, peakEmitPt, vMeta0, origModX, origModY, origModZ, macroSkipOn);
            if (vis <= 0.01) continue;

            scatter += a2.rgb * (areaScatter * volW * sideFade * vis);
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
