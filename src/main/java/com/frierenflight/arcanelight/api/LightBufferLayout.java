// Copyright (c) 2026 Aling7788565. All Rights Reserved.
package com.frierenflight.arcanelight.api;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.List;

/**
 * Canonical 16-byte {@code vec4}-aligned GPU Light Buffer Layout (ALB ABI v1.2).
 *
 * <p>Produces a bit-identical 4,096-byte ({@code 256 x vec4}) layout shared across:
 * <ul>
 *   <li>OpenGL 3.3+ {@code GL_RGBA32F} {@code 64 x 4} Data Texture (Iris 1.21.1 / Oculus 1.20.1 / macOS)</li>
 *   <li>OpenGL 4.3+ {@code std140} UBO / {@code std430} SSBO</li>
 *   <li>Future Vulkan 1.3 {@code VkBuffer} / Blaze3D {@code GpuBuffer} / Iris Aperture</li>
 * </ul>
 *
 * <p>ABI v1.2 extends the reserved region ({@code 195..246}) with zero extra texture samplers:
 * <ul>
 *   <li>Slot {@code 194}: Voxel Meta 0 {@code (camFracX, camFracY, camFracZ, voxelMode)}</li>
 *   <li>Slot {@code 195}: Voxel &amp; Feature Meta 1 {@code (originModX, originModY, originModZ, featureFlags)}</li>
 *   <li>Slots {@code 196..243}: CPU-binned {@code 8 x 6} Screen-Space Tile Bitmasks ({@code 48 x vec4})</li>
 *   <li>Slot {@code 244}: Global Active Light Bounding Sphere {@code (centerRel.xyz, radiusSq)}</li>
 *   <li>Slot {@code 245}: Viewport &amp; Shadow Tier Meta {@code (invRtW, invRtH, secVoxelMaxDist, secVoxelCap)}</li>
 *   <li>Slot {@code 246}: Top-4 Point Volumetric Weights {@code (ptVolW0..3)}</li>
 *   <li>Slots {@code 247..255}: Reserved (9 slots)</li>
 * </ul>
 */
public final class LightBufferLayout {

    public static final float MAGIC_VERSION = 1001.0f;
    public static final String ABI_VERSION = "1.3";

    public static final int TEX_WIDTH = 64;
    public static final int TEX_HEIGHT = 4;
    public static final int TOTAL_VEC4_COUNT = TEX_WIDTH * TEX_HEIGHT; // 256
    public static final int TOTAL_FLOAT_COUNT = TOTAL_VEC4_COUNT * 4;  // 1024
    public static final int TOTAL_BYTE_SIZE = TOTAL_FLOAT_COUNT * 4;   // 4096

    public static final int HEADER_OFFSET = 0;
    public static final int POINT_OFFSET = 2;
    public static final int POINT_STRIDE = 2;
    public static final int MAX_POINT_LIGHTS_ABI = 48;

    public static final int CAPSULE_OFFSET = 98;
    public static final int CAPSULE_STRIDE = 3;
    public static final int MAX_CAPSULE_LIGHTS_ABI = 32;

    public static final int RESERVED_OFFSET = 194;
    /** Slot 194: (camFracX, camFracY, camFracZ, voxelMode). */
    public static final int VOXEL_META_OFFSET = 194;
    /** Slot 195 (v1.2): (originModX, originModY, originModZ, featureFlags). */
    public static final int VOXEL_META1_OFFSET = 195;

    /** Slots 196..243 (v1.2): 8x6 screen-space tile light bitmasks (48 vec4s). */
    public static final int TILE_GRID_COLS = 8;
    public static final int TILE_GRID_ROWS = 6;
    public static final int TILE_GRID_COUNT = TILE_GRID_COLS * TILE_GRID_ROWS; // 48
    public static final int TILE_MASK_OFFSET = 196;

    /** Slot 244 (v1.2): (boundsCenterRelX, boundsCenterRelY, boundsCenterRelZ, boundsRadiusSq). */
    public static final int GLOBAL_BOUNDS_OFFSET = 244;
    /** Slot 245 (v1.2): (invRtWidth, invRtHeight, secondaryVoxelMaxDist, secondaryVoxelCap). */
    public static final int VIEWPORT_META_OFFSET = 245;
    /** Slot 246 (v1.2): (ptVolW0, ptVolW1, ptVolW2, ptVolW3). */
    public static final int POINT_VOL_WEIGHTS_OFFSET = 246;
    /** Slots 247..255: remaining 9 reserved slots for future v1.x extensions. */
    public static final int FREE_RESERVED_OFFSET = 247;

    public static final float VOXEL_MODE_OFF = 0.0f;
    public static final float VOXEL_MODE_LEGACY_V11 = 1.0f;
    public static final float VOXEL_MODE_TOROIDAL_Y8_64 = 2.0f;

    public static final int FEATURE_TILE_CULLING = 1;
    public static final int FEATURE_SECONDARY_VOXEL_TIER = 2;
    public static final int FEATURE_GLOBAL_BOUNDS = 4;
    /** Bit 3 (v1.3): 4x4x4 macro-empty voxel skip packed into rows 128..129 of 256x130 albVoxelTex. */
    public static final int FEATURE_MACRO_VOXEL_SKIP = 8;
    /** Bit 4 (v1.3): Adaptive 2->4 tap static-IGN soft penumbra shadows on Tier-1 hero casters. */
    public static final int FEATURE_SOFT_VOXEL_SHADOWS = 16;

    public static final float DEFAULT_SECONDARY_VOXEL_MAX_DIST = 28.0f;
    public static final int DEFAULT_SECONDARY_VOXEL_CAP = 8;

    public static final float SIGN_EPSILON = 0.001f;
    /** Offset applied to negative point/capsule shadow channel when {@code castShadow == false} (distinguishes from Tier-2 eligible lights). */
    public static final float NO_SHADOW_ENCODING_OFFSET = 64.0f;
    public static final int MAX_POINT_VOLUMETRIC_SLOTS = 4;
    public static final float MIN_SOFT_RADIUS = 0.05f;
    public static final float MIN_CORE_RADIUS = 0.05f;

    private static final float NEAR_CLIP_Z = -0.05f;
    private static final float TILE_UV_PAD = 0.035f;

    public enum UploadStage {
        AFTER_SKY,
        AFTER_BLOCK_ENTITIES
    }

    public record PackConfig(
            int maxActivePoints,
            int maxActiveCapsules,
            int maxShadowLights,
            int maxVolumetricLights,
            int shadowSteps,
            float volumetricScale,
            float specularScale,
            float globalStrength
    ) {
        public static final PackConfig DEFAULT = new PackConfig(
                16, 8, 6, 4, 10, 1.0f, 1.0f, 1.0f
        );

        public PackConfig {
            maxActivePoints = clampInt(maxActivePoints, 0, MAX_POINT_LIGHTS_ABI);
            maxActiveCapsules = clampInt(maxActiveCapsules, 0, MAX_CAPSULE_LIGHTS_ABI);
            maxShadowLights = clampInt(maxShadowLights, 0, 16);
            maxVolumetricLights = clampInt(maxVolumetricLights, 0, 16);
            shadowSteps = clampInt(shadowSteps, 0, 16);
            volumetricScale = clampFloat(sanitizeFinite(volumetricScale, 1.0f), 0.0f, 2.0f);
            specularScale = clampFloat(sanitizeFinite(specularScale, 1.0f), 0.0f, 2.0f);
            globalStrength = clampFloat(sanitizeFinite(globalStrength, 1.0f), 0.0f, 2.0f);
        }
    }

    public record PackResult(
            int packedPointCount,
            int packedCapsuleCount,
            int shadowCasterCount,
            int volumetricLightCount
    ) {
        public static final PackResult EMPTY = new PackResult(0, 0, 0, 0);
    }

    /**
     * Reusable per-frame ABI v1.2 packing parameters (Zero-GC, Pure-Java with no JOML/GL dependency).
     * Matrices use standard OpenGL column-major {@code float[16]} layout ({@code m[col * 4 + row]}).
     */
    public static final class FramePackContext {
        public double camX;
        public double camY;
        public double camZ;
        public int frameIndex;
        public float voxelMode = VOXEL_MODE_OFF;
        public int toroidalOriginX;
        public int toroidalOriginY;
        public int toroidalOriginZ;
        public boolean allowTileCulling = true;
        public boolean enableSecondaryVoxelTier = true;
        public boolean enableMacroVoxelSkip = false;
        public boolean enableSoftVoxelShadows = false;
        public float secondaryVoxelMaxDist = DEFAULT_SECONDARY_VOXEL_MAX_DIST;
        public int secondaryVoxelCap = DEFAULT_SECONDARY_VOXEL_CAP;
        public float invRtWidth;
        public float invRtHeight;
        public float[] modelView16;
        public float[] projection16;

        public void resetForFrame(
                double camX, double camY, double camZ, int frameIndex,
                float voxelMode, int toroidalOriginX, int toroidalOriginY, int toroidalOriginZ,
                boolean allowTileCulling, float invRtWidth, float invRtHeight,
                float[] modelView16, float[] projection16
        ) {
            this.camX = camX;
            this.camY = camY;
            this.camZ = camZ;
            this.frameIndex = frameIndex;
            this.voxelMode = voxelMode;
            this.toroidalOriginX = toroidalOriginX & 63;
            this.toroidalOriginY = toroidalOriginY & 63;
            this.toroidalOriginZ = toroidalOriginZ & 63;
            this.allowTileCulling = allowTileCulling;
            this.enableMacroVoxelSkip = false;
            this.enableSoftVoxelShadows = false;
            this.invRtWidth = invRtWidth;
            this.invRtHeight = invRtHeight;
            this.modelView16 = modelView16;
            this.projection16 = projection16;
        }
    }

    private static final int MAX_COMBINED_SLOTS = MAX_POINT_LIGHTS_ABI + MAX_CAPSULE_LIGHTS_ABI;

    /** Per-thread reusable scratch buffers eliminating all per-frame heap allocations during packing. */
    private static final class PackScratch {
        final LightStagingBuffer legacyStaging = new LightStagingBuffer();
        final FramePackContext legacyCtx = new FramePackContext();

        int[] ptOrder = new int[128];
        double[] ptEffScore = new double[128];
        int[] capOrder = new int[64];
        double[] capEffScore = new double[64];

        final boolean[] pointShadowGrant = new boolean[MAX_POINT_LIGHTS_ABI];
        final boolean[] pointVolGrant = new boolean[MAX_POINT_LIGHTS_ABI];
        final boolean[] capsuleShadowGrant = new boolean[MAX_CAPSULE_LIGHTS_ABI];
        final boolean[] capsuleVolGrant = new boolean[MAX_CAPSULE_LIGHTS_ABI];

        final boolean[] slotIsCapsule = new boolean[MAX_COMBINED_SLOTS];
        final int[] slotIndex = new int[MAX_COMBINED_SLOTS];
        final double[] slotScore = new double[MAX_COMBINED_SLOTS];
        final boolean[] slotWantsShadow = new boolean[MAX_COMBINED_SLOTS];
        final boolean[] slotWantsVol = new boolean[MAX_COMBINED_SLOTS];
        final int[] order = new int[MAX_COMBINED_SLOTS];

        final int[] tilePtLo = new int[TILE_GRID_COUNT];
        final int[] tilePtHi = new int[TILE_GRID_COUNT];
        final int[] tileCapLo = new int[TILE_GRID_COUNT];
        final int[] tileCapHi = new int[TILE_GRID_COUNT];

        final float[] packedPtRelX = new float[MAX_POINT_LIGHTS_ABI];
        final float[] packedPtRelY = new float[MAX_POINT_LIGHTS_ABI];
        final float[] packedPtRelZ = new float[MAX_POINT_LIGHTS_ABI];
        final float[] packedPtMaxR = new float[MAX_POINT_LIGHTS_ABI];

        final float[] packedCapSX = new float[MAX_CAPSULE_LIGHTS_ABI];
        final float[] packedCapSY = new float[MAX_CAPSULE_LIGHTS_ABI];
        final float[] packedCapSZ = new float[MAX_CAPSULE_LIGHTS_ABI];
        final float[] packedCapEX = new float[MAX_CAPSULE_LIGHTS_ABI];
        final float[] packedCapEY = new float[MAX_CAPSULE_LIGHTS_ABI];
        final float[] packedCapEZ = new float[MAX_CAPSULE_LIGHTS_ABI];
        final float[] packedCapMaxR = new float[MAX_CAPSULE_LIGHTS_ABI];

        void ensurePtOrderCap(int n) {
            if (n > ptOrder.length) {
                int cap = Math.max(n, ptOrder.length * 2);
                ptOrder = new int[cap];
                ptEffScore = new double[cap];
            }
        }

        void ensureCapOrderCap(int n) {
            if (n > capOrder.length) {
                int cap = Math.max(n, capOrder.length * 2);
                capOrder = new int[cap];
                capEffScore = new double[cap];
            }
        }
    }

    private static final ThreadLocal<PackScratch> SCRATCH = ThreadLocal.withInitial(PackScratch::new);

    private LightBufferLayout() {}

    /** Allocates a single reusable 4,096-byte direct native-order buffer (never allocate per frame). */
    public static ByteBuffer allocateReusableDirectBuffer() {
        return ByteBuffer.allocateDirect(TOTAL_BYTE_SIZE).order(ByteOrder.nativeOrder());
    }

    public static PackResult pack(
            ByteBuffer directByteBuffer,
            List<PointLightDesc> points,
            List<CapsuleLightDesc> capsules,
            double camX, double camY, double camZ,
            int frameIndex,
            PackConfig config
    ) {
        return pack(directByteBuffer, points, capsules, camX, camY, camZ, frameIndex, config, false);
    }

    public static PackResult pack(
            ByteBuffer directByteBuffer,
            List<PointLightDesc> points,
            List<CapsuleLightDesc> capsules,
            double camX, double camY, double camZ,
            int frameIndex,
            PackConfig config,
            boolean voxelGridActive
    ) {
        if (directByteBuffer == null || directByteBuffer.capacity() < TOTAL_BYTE_SIZE) {
            throw new IllegalArgumentException("directByteBuffer capacity must be >= " + TOTAL_BYTE_SIZE + " bytes");
        }
        directByteBuffer.clear();
        return pack(directByteBuffer.asFloatBuffer(), points, capsules, camX, camY, camZ, frameIndex, config, voxelGridActive);
    }

    public static PackResult pack(
            FloatBuffer out,
            List<PointLightDesc> points,
            List<CapsuleLightDesc> capsules,
            double camX, double camY, double camZ,
            int frameIndex,
            PackConfig config
    ) {
        return pack(out, points, capsules, camX, camY, camZ, frameIndex, config, false);
    }

    public static PackResult pack(
            FloatBuffer out,
            List<PointLightDesc> points,
            List<CapsuleLightDesc> capsules,
            double camX, double camY, double camZ,
            int frameIndex,
            PackConfig config,
            boolean voxelGridActive
    ) {
        PackScratch scratch = SCRATCH.get();
        LightStagingBuffer st = scratch.legacyStaging;
        st.clear();
        if (points != null) {
            for (int i = 0; i < points.size(); i++) {
                st.addPoint(points.get(i));
            }
        }
        if (capsules != null) {
            for (int i = 0; i < capsules.size(); i++) {
                st.addCapsule(capsules.get(i));
            }
        }
        FramePackContext ctx = scratch.legacyCtx;
        ctx.resetForFrame(
                camX, camY, camZ, frameIndex,
                voxelGridActive ? VOXEL_MODE_LEGACY_V11 : VOXEL_MODE_OFF,
                0, 0, 0,
                false, 0.0f, 0.0f,
                null, null
        );
        ctx.enableSecondaryVoxelTier = true;
        ctx.secondaryVoxelMaxDist = DEFAULT_SECONDARY_VOXEL_MAX_DIST;
        ctx.secondaryVoxelCap = DEFAULT_SECONDARY_VOXEL_CAP;
        return packSoA(out, st, config, ctx);
    }

    /**
     * Zero-GC ABI v1.2 packer operating directly on a reusable {@link LightStagingBuffer}
     * and {@link FramePackContext}, including CPU frustum visibility weighting, global bounding
     * sphere computation, and {@code 8 x 6} screen-space tile bitmask binning.
     */
    public static PackResult packSoA(
            FloatBuffer out,
            LightStagingBuffer staging,
            PackConfig config,
            FramePackContext ctx
    ) {
        if (out == null || out.capacity() < TOTAL_FLOAT_COUNT) {
            throw new IllegalArgumentException("FloatBuffer capacity must be >= " + TOTAL_FLOAT_COUNT + " floats");
        }
        PackConfig cfg = (config != null) ? config : PackConfig.DEFAULT;
        double camX = ctx != null ? ctx.camX : 0.0;
        double camY = ctx != null ? ctx.camY : 0.0;
        double camZ = ctx != null ? ctx.camZ : 0.0;
        int frameIndex = ctx != null ? ctx.frameIndex : 0;
        float frameMod64 = (float) (frameIndex & 63);

        for (int i = 0; i < TOTAL_FLOAT_COUNT; i++) {
            out.put(i, 0.0f);
        }

        boolean noInput = (staging == null || staging.isEmpty());
        if (noInput || cfg.globalStrength() <= 1.0e-4f
                || !Double.isFinite(camX) || !Double.isFinite(camY) || !Double.isFinite(camZ)) {
            writeVec4(out, 0, MAGIC_VERSION, 0.0f, 0.0f, 0.0f);
            writeVec4(out, 1, (float) cfg.shadowSteps(), cfg.volumetricScale(), cfg.specularScale(), frameMod64);
            return PackResult.EMPTY;
        }

        float[] mv = (ctx != null && ctx.modelView16 != null && ctx.modelView16.length >= 16) ? ctx.modelView16 : null;
        float[] proj = (ctx != null && ctx.projection16 != null && ctx.projection16.length >= 16) ? ctx.projection16 : null;
        boolean hasMatrices = (mv != null && proj != null
                && Float.isFinite(proj[0]) && Float.isFinite(proj[5])
                && Math.abs(proj[0]) > 1.0e-4f && Math.abs(proj[5]) > 1.0e-4f
                && Float.isFinite(mv[0]) && Float.isFinite(mv[10]));
        boolean doTileCulling = hasMatrices && ctx.allowTileCulling;

        PackScratch scratch = SCRATCH.get();

        // 1. Collect & CPU-frustum-cull candidate Point Lights
        int rawPtCount = staging.pointCount;
        int candPtCount = 0;
        if (rawPtCount > 0 && cfg.maxActivePoints() > 0) {
            scratch.ensurePtOrderCap(rawPtCount);
            for (int i = 0; i < rawPtCount; i++) {
                float relX = (float) (staging.ptX[i] - camX);
                float relY = (float) (staging.ptY[i] - camY);
                float relZ = (float) (staging.ptZ[i] - camZ);
                float maxR = clampFloat(sanitizeNonNeg(staging.ptRadius[i]), 0.1f, 512.0f);
                double effScore = sanitizeScore(staging.ptPriority[i]);

                if (hasMatrices) {
                    float vz = mv[2] * relX + mv[6] * relY + mv[10] * relZ + mv[14];
                    // Strictly behind camera: cannot affect direct lighting; cull only when depth
                    // behind camera plane exceeds forward water reflection reach (avoids dropping side-offset reflections).
                    if (vz - maxR > 0.0f) {
                        if (vz - maxR > maxR * 2.2f) {
                            continue;
                        }
                        effScore *= 0.25;
                    }
                }
                scratch.ptOrder[candPtCount] = i;
                scratch.ptEffScore[candPtCount] = effScore;
                candPtCount++;
            }
            sortCandidatesDesc(scratch.ptOrder, scratch.ptEffScore, candPtCount);
        }

        // 2. Collect & CPU-frustum-cull candidate Capsule Lights
        int rawCapCount = staging.capsuleCount;
        int candCapCount = 0;
        if (rawCapCount > 0 && cfg.maxActiveCapsules() > 0) {
            scratch.ensureCapOrderCap(rawCapCount);
            for (int i = 0; i < rawCapCount; i++) {
                float sX = (float) (staging.capSX[i] - camX);
                float sY = (float) (staging.capSY[i] - camY);
                float sZ = (float) (staging.capSZ[i] - camZ);
                float eX = (float) (staging.capEX[i] - camX);
                float eY = (float) (staging.capEY[i] - camY);
                float eZ = (float) (staging.capEZ[i] - camZ);
                float maxR = clampFloat(sanitizeNonNeg(staging.capRadius[i]), 0.1f, 512.0f);
                double effScore = sanitizeScore(staging.capPriority[i]);

                if (hasMatrices) {
                    float svz = mv[2] * sX + mv[6] * sY + mv[10] * sZ + mv[14];
                    float evz = mv[2] * eX + mv[6] * eY + mv[10] * eZ + mv[14];
                    float minBehindZ = Math.min(svz, evz);
                    if (minBehindZ - maxR > 0.0f) {
                        // Use view-space depth behind camera plane so side-offset beams reflect on forward water.
                        if (minBehindZ - maxR > maxR * 2.2f) {
                            continue;
                        }
                        effScore *= 0.25;
                    }
                }
                scratch.capOrder[candCapCount] = i;
                scratch.capEffScore[candCapCount] = effScore;
                candCapCount++;
            }
            sortCandidatesDesc(scratch.capOrder, scratch.capEffScore, candCapCount);
        }

        int pointCount = Math.min(candPtCount, cfg.maxActivePoints());
        int capsuleCount = Math.min(candCapCount, cfg.maxActiveCapsules());
        if (pointCount == 0 && capsuleCount == 0) {
            writeVec4(out, 0, MAGIC_VERSION, 0.0f, 0.0f, 0.0f);
            writeVec4(out, 1, (float) cfg.shadowSteps(), cfg.volumetricScale(), cfg.specularScale(), frameMod64);
            return PackResult.EMPTY;
        }

        // 3. Global combined priority ranking for Shadow and Volumetric budgets
        Arrays.fill(scratch.pointShadowGrant, 0, pointCount, false);
        Arrays.fill(scratch.pointVolGrant, 0, pointCount, false);
        Arrays.fill(scratch.capsuleShadowGrant, 0, capsuleCount, false);
        Arrays.fill(scratch.capsuleVolGrant, 0, capsuleCount, false);

        int total = 0;
        for (int i = 0; i < pointCount; i++) {
            int srcIdx = scratch.ptOrder[i];
            scratch.slotIsCapsule[total] = false;
            scratch.slotIndex[total] = i;
            scratch.slotScore[total] = scratch.ptEffScore[i];
            scratch.slotWantsShadow[total] = staging.ptCastShadow[srcIdx];
            scratch.slotWantsVol[total] = sanitizeNonNeg(staging.ptVolWeight[srcIdx]) > 1.0e-4f;
            scratch.order[total] = total;
            total++;
        }
        for (int i = 0; i < capsuleCount; i++) {
            int srcIdx = scratch.capOrder[i];
            scratch.slotIsCapsule[total] = true;
            scratch.slotIndex[total] = i;
            scratch.slotScore[total] = scratch.capEffScore[i];
            scratch.slotWantsShadow[total] = staging.capCastShadow[srcIdx];
            scratch.slotWantsVol[total] = sanitizeNonNeg(staging.capVolWeight[srcIdx]) > 1.0e-4f;
            scratch.order[total] = total;
            total++;
        }

        // Stable insertion sort descending by priorityScore (N <= 80, zero allocations)
        for (int i = 1; i < total; i++) {
            int key = scratch.order[i];
            double keyScore = scratch.slotScore[key];
            int j = i - 1;
            while (j >= 0 && scratch.slotScore[scratch.order[j]] < keyScore) {
                scratch.order[j + 1] = scratch.order[j];
                j--;
            }
            scratch.order[j + 1] = key;
        }

        int shadowUsed = 0;
        int volUsed = 0;
        for (int i = 0; i < total; i++) {
            int slot = scratch.order[i];
            boolean isCap = scratch.slotIsCapsule[slot];
            int idx = scratch.slotIndex[slot];
            if (scratch.slotWantsShadow[slot] && shadowUsed < cfg.maxShadowLights() && cfg.shadowSteps() > 0) {
                if (isCap) {
                    scratch.capsuleShadowGrant[idx] = true;
                } else {
                    scratch.pointShadowGrant[idx] = true;
                }
                shadowUsed++;
            }
            if (scratch.slotWantsVol[slot] && volUsed < cfg.maxVolumetricLights() && cfg.volumetricScale() > 1.0e-4f) {
                if (isCap) {
                    scratch.capsuleVolGrant[idx] = true;
                    volUsed++;
                } else if (idx < MAX_POINT_VOLUMETRIC_SLOTS) {
                    // Slot 246 stores volumetric weights only for top-4 Point Lights (0..3);
                    // never burn volumetric quota on Point indices >= 4.
                    scratch.pointVolGrant[idx] = true;
                    volUsed++;
                }
            }
        }

        // 4. Write Headers & Voxel Meta 0
        writeVec4(out, 0, MAGIC_VERSION, (float) pointCount, (float) capsuleCount, cfg.globalStrength());
        writeVec4(out, 1, (float) cfg.shadowSteps(), cfg.volumetricScale(), cfg.specularScale(), frameMod64);

        float fracX = (float) (camX - Math.floor(camX));
        float fracY = (float) (camY - Math.floor(camY));
        float fracZ = (float) (camZ - Math.floor(camZ));
        float voxelMode = ctx != null ? ctx.voxelMode : VOXEL_MODE_OFF;
        writeVec4(out, VOXEL_META_OFFSET, fracX, fracY, fracZ, voxelMode);

        // 5. Pack Point Lights & accumulate global bounding box
        float minBX = Float.POSITIVE_INFINITY, minBY = Float.POSITIVE_INFINITY, minBZ = Float.POSITIVE_INFINITY;
        float maxBX = Float.NEGATIVE_INFINITY, maxBY = Float.NEGATIVE_INFINITY, maxBZ = Float.NEGATIVE_INFINITY;

        float ptVolW0 = 0.0f, ptVolW1 = 0.0f, ptVolW2 = 0.0f, ptVolW3 = 0.0f;

        for (int i = 0; i < pointCount; i++) {
            int src = scratch.ptOrder[i];
            int base = POINT_OFFSET + i * POINT_STRIDE;

            float relX = (float) (staging.ptX[src] - camX);
            float relY = (float) (staging.ptY[src] - camY);
            float relZ = (float) (staging.ptZ[src] - camZ);
            float maxR = clampFloat(sanitizeNonNeg(staging.ptRadius[src]), 0.1f, 512.0f);

            scratch.packedPtRelX[i] = relX;
            scratch.packedPtRelY[i] = relY;
            scratch.packedPtRelZ[i] = relZ;
            scratch.packedPtMaxR[i] = maxR;

            minBX = Math.min(minBX, relX - maxR);
            maxBX = Math.max(maxBX, relX + maxR);
            minBY = Math.min(minBY, relY - maxR);
            maxBY = Math.max(maxBY, relY + maxR);
            minBZ = Math.min(minBZ, relZ - maxR);
            maxBZ = Math.max(maxBZ, relZ + maxR);

            float inten = clampFloat(sanitizeNonNeg(staging.ptIntensity[src]), 0.0f, 32.0f);
            float linR = clampFloat(sanitizeNonNeg(staging.ptR[src]) * inten, 0.0f, 64.0f);
            float linG = clampFloat(sanitizeNonNeg(staging.ptG[src]) * inten, 0.0f, 64.0f);
            float linB = clampFloat(sanitizeNonNeg(staging.ptB[src]) * inten, 0.0f, 64.0f);

            float softR = clampFloat(sanitizeNonNeg(staging.ptSoftRadius[src]), MIN_SOFT_RADIUS, 32.0f);
            float signedSoftR;
            if (scratch.pointShadowGrant[i]) {
                signedSoftR = softR;
            } else if (staging.ptCastShadow[src]) {
                signedSoftR = -softR;
            } else {
                signedSoftR = -(softR + NO_SHADOW_ENCODING_OFFSET);
            }

            writeVec4(out, base, relX, relY, relZ, maxR);
            writeVec4(out, base + 1, linR, linG, linB, signedSoftR);

            if (i < 4 && scratch.pointVolGrant[i]) {
                float vw = clampFloat(sanitizeNonNeg(staging.ptVolWeight[src]), 0.0f, 8.0f);
                if (i == 0) ptVolW0 = vw;
                else if (i == 1) ptVolW1 = vw;
                else if (i == 2) ptVolW2 = vw;
                else ptVolW3 = vw;
            }
        }

        // 6. Pack Capsule Lights & expand global bounding box
        for (int i = 0; i < capsuleCount; i++) {
            int src = scratch.capOrder[i];
            int base = CAPSULE_OFFSET + i * CAPSULE_STRIDE;

            float sX = (float) (staging.capSX[src] - camX);
            float sY = (float) (staging.capSY[src] - camY);
            float sZ = (float) (staging.capSZ[src] - camZ);
            float maxR = clampFloat(sanitizeNonNeg(staging.capRadius[src]), 0.1f, 512.0f);

            float eX = (float) (staging.capEX[src] - camX);
            float eY = (float) (staging.capEY[src] - camY);
            float eZ = (float) (staging.capEZ[src] - camZ);

            scratch.packedCapSX[i] = sX;
            scratch.packedCapSY[i] = sY;
            scratch.packedCapSZ[i] = sZ;
            scratch.packedCapEX[i] = eX;
            scratch.packedCapEY[i] = eY;
            scratch.packedCapEZ[i] = eZ;
            scratch.packedCapMaxR[i] = maxR;

            minBX = Math.min(minBX, Math.min(sX, eX) - maxR);
            maxBX = Math.max(maxBX, Math.max(sX, eX) + maxR);
            minBY = Math.min(minBY, Math.min(sY, eY) - maxR);
            maxBY = Math.max(maxBY, Math.max(sY, eY) + maxR);
            minBZ = Math.min(minBZ, Math.min(sZ, eZ) - maxR);
            maxBZ = Math.max(maxBZ, Math.max(sZ, eZ) + maxR);

            float coreR = clampFloat(sanitizeNonNeg(staging.capCoreRadius[src]), MIN_CORE_RADIUS, 32.0f);
            float signedCoreR = staging.capVoidDarkCore[src] ? -coreR : coreR;

            float inten = clampFloat(sanitizeNonNeg(staging.capIntensity[src]), 0.0f, 32.0f);
            float linR = clampFloat(sanitizeNonNeg(staging.capR[src]) * inten, 0.0f, 64.0f);
            float linG = clampFloat(sanitizeNonNeg(staging.capG[src]) * inten, 0.0f, 64.0f);
            float linB = clampFloat(sanitizeNonNeg(staging.capB[src]) * inten, 0.0f, 64.0f);

            float volW = scratch.capsuleVolGrant[i]
                    ? clampFloat(sanitizeNonNeg(staging.capVolWeight[src]), 0.0f, 8.0f)
                    : 0.0f;
            float encodedVol = volW + SIGN_EPSILON;
            float signedVolAndShadow;
            if (scratch.capsuleShadowGrant[i]) {
                signedVolAndShadow = encodedVol;
            } else if (staging.capCastShadow[src]) {
                signedVolAndShadow = -encodedVol;
            } else {
                signedVolAndShadow = -(encodedVol + NO_SHADOW_ENCODING_OFFSET);
            }

            writeVec4(out, base, sX, sY, sZ, maxR);
            writeVec4(out, base + 1, eX, eY, eZ, signedCoreR);
            writeVec4(out, base + 2, linR, linG, linB, signedVolAndShadow);
        }

        // 7. Compute Global Active Bounding Sphere (Slot 244)
        float bCx = 0.5f * (minBX + maxBX);
        float bCy = 0.5f * (minBY + maxBY);
        float bCz = 0.5f * (minBZ + maxBZ);
        float maxBoundR = 0.0f;
        for (int i = 0; i < pointCount; i++) {
            float dx = scratch.packedPtRelX[i] - bCx;
            float dy = scratch.packedPtRelY[i] - bCy;
            float dz = scratch.packedPtRelZ[i] - bCz;
            float r = (float) Math.sqrt(dx * dx + dy * dy + dz * dz) + scratch.packedPtMaxR[i];
            if (r > maxBoundR) maxBoundR = r;
        }
        for (int i = 0; i < capsuleCount; i++) {
            float dsx = scratch.packedCapSX[i] - bCx;
            float dsy = scratch.packedCapSY[i] - bCy;
            float dsz = scratch.packedCapSZ[i] - bCz;
            float dex = scratch.packedCapEX[i] - bCx;
            float dey = scratch.packedCapEY[i] - bCy;
            float dez = scratch.packedCapEZ[i] - bCz;
            float rs = (float) Math.sqrt(dsx * dsx + dsy * dsy + dsz * dsz) + scratch.packedCapMaxR[i];
            float re = (float) Math.sqrt(dex * dex + dey * dey + dez * dez) + scratch.packedCapMaxR[i];
            float r = Math.max(rs, re);
            if (r > maxBoundR) maxBoundR = r;
        }
        maxBoundR += 0.25f;
        writeVec4(out, GLOBAL_BOUNDS_OFFSET, bCx, bCy, bCz, maxBoundR * maxBoundR);

        // 8. CPU 8x6 Screen-Space Tile Bitmask Binning (Slots 196..243)
        if (doTileCulling) {
            Arrays.fill(scratch.tilePtLo, 0);
            Arrays.fill(scratch.tilePtHi, 0);
            Arrays.fill(scratch.tileCapLo, 0);
            Arrays.fill(scratch.tileCapHi, 0);

            for (int i = 0; i < pointCount; i++) {
                float rx = scratch.packedPtRelX[i];
                float ry = scratch.packedPtRelY[i];
                float rz = scratch.packedPtRelZ[i];
                float r = scratch.packedPtMaxR[i];
                float vx = mv[0] * rx + mv[4] * ry + mv[8] * rz + mv[12];
                float vy = mv[1] * rx + mv[5] * ry + mv[9] * rz + mv[13];
                float vz = mv[2] * rx + mv[6] * ry + mv[10] * rz + mv[14];
                binViewBoxIntoTiles(
                        vx - r, vx + r, vy - r, vy + r, vz - r, vz + r,
                        proj, false, i, scratch
                );
            }

            for (int j = 0; j < capsuleCount; j++) {
                float sx = scratch.packedCapSX[j];
                float sy = scratch.packedCapSY[j];
                float sz = scratch.packedCapSZ[j];
                float ex = scratch.packedCapEX[j];
                float ey = scratch.packedCapEY[j];
                float ez = scratch.packedCapEZ[j];
                float r = scratch.packedCapMaxR[j];

                float vsx = mv[0] * sx + mv[4] * sy + mv[8] * sz + mv[12];
                float vsy = mv[1] * sx + mv[5] * sy + mv[9] * sz + mv[13];
                float vsz = mv[2] * sx + mv[6] * sy + mv[10] * sz + mv[14];
                float vex = mv[0] * ex + mv[4] * ey + mv[8] * ez + mv[12];
                float vey = mv[1] * ex + mv[5] * ey + mv[9] * ez + mv[13];
                float vez = mv[2] * ex + mv[6] * ey + mv[10] * ez + mv[14];

                // Split long diagonal beams into up to 8 tight sub-segment AABBs for sharp tile culling
                float segDx = vex - vsx, segDy = vey - vsy, segDz = vez - vsz;
                float segLen = (float) Math.sqrt(segDx * segDx + segDy * segDy + segDz * segDz);
                int subDivs = clampInt((int) Math.ceil(segLen / Math.max(r, 1.0f)), 1, 8);
                for (int s = 0; s < subDivs; s++) {
                    float t0 = (float) s / (float) subDivs;
                    float t1 = (float) (s + 1) / (float) subDivs;
                    float ax = vsx + segDx * t0, ay = vsy + segDy * t0, az = vsz + segDz * t0;
                    float bx = vsx + segDx * t1, by = vsy + segDy * t1, bz = vsz + segDz * t1;
                    binViewBoxIntoTiles(
                            Math.min(ax, bx) - r, Math.max(ax, bx) + r,
                            Math.min(ay, by) - r, Math.max(ay, by) + r,
                            Math.min(az, bz) - r, Math.max(az, bz) + r,
                            proj, true, j, scratch
                    );
                }
            }

            for (int t = 0; t < TILE_GRID_COUNT; t++) {
                writeVec4(
                        out,
                        TILE_MASK_OFFSET + t,
                        (float) scratch.tilePtLo[t],
                        (float) scratch.tilePtHi[t],
                        (float) scratch.tileCapLo[t],
                        (float) scratch.tileCapHi[t]
                );
            }
        }

        // 9. Write ABI v1.2/v1.3 Metadata Slots 195, 245, 246
        int featureFlags = FEATURE_GLOBAL_BOUNDS;
        if (doTileCulling) {
            featureFlags |= FEATURE_TILE_CULLING;
        }
        boolean shadowsAllowed = cfg.maxShadowLights() > 0 && cfg.shadowSteps() > 0;
        boolean secVoxelEnabled = shadowsAllowed && (ctx == null || ctx.enableSecondaryVoxelTier);
        if (secVoxelEnabled) {
            featureFlags |= FEATURE_SECONDARY_VOXEL_TIER;
        }
        if (ctx != null && voxelMode >= VOXEL_MODE_TOROIDAL_Y8_64) {
            if (ctx.enableMacroVoxelSkip) {
                featureFlags |= FEATURE_MACRO_VOXEL_SKIP;
            }
            if (ctx.enableSoftVoxelShadows) {
                featureFlags |= FEATURE_SOFT_VOXEL_SHADOWS;
            }
        }

        int origModX = ctx != null ? (ctx.toroidalOriginX & 63) : 0;
        int origModY = ctx != null ? (ctx.toroidalOriginY & 63) : 0;
        int origModZ = ctx != null ? (ctx.toroidalOriginZ & 63) : 0;
        writeVec4(out, VOXEL_META1_OFFSET, (float) origModX, (float) origModY, (float) origModZ, (float) featureFlags);

        float invRtW = ctx != null ? sanitizeNonNeg(ctx.invRtWidth) : 0.0f;
        float invRtH = ctx != null ? sanitizeNonNeg(ctx.invRtHeight) : 0.0f;
        float secMaxDist = ctx != null ? clampFloat(sanitizeNonNeg(ctx.secondaryVoxelMaxDist), 1.0f, 64.0f) : DEFAULT_SECONDARY_VOXEL_MAX_DIST;
        int secCap = secVoxelEnabled
                ? (ctx != null ? clampInt(ctx.secondaryVoxelCap, 0, MAX_POINT_LIGHTS_ABI) : DEFAULT_SECONDARY_VOXEL_CAP)
                : 0;
        writeVec4(out, VIEWPORT_META_OFFSET, invRtW, invRtH, secMaxDist, (float) secCap);
        writeVec4(out, POINT_VOL_WEIGHTS_OFFSET, ptVolW0, ptVolW1, ptVolW2, ptVolW3);

        return new PackResult(pointCount, capsuleCount, shadowUsed, volUsed);
    }

    /**
     * Conservatively projects a view-space AABB (clamped to {@code z <= NEAR_CLIP_Z}) onto the
     * canonical {@code 8 x 6} bottom-up UV tile grid and ORs the light's bit into all covered tiles.
     */
    private static void binViewBoxIntoTiles(
            float minX, float maxX, float minY, float maxY, float minZ, float maxZ,
            float[] proj, boolean isCapsule, int lightIdx, PackScratch scratch
    ) {
        // Entire box strictly behind near plane -> 0 screen tiles
        if (minZ >= NEAR_CLIP_Z) {
            return;
        }
        float clampedMaxZ = Math.min(maxZ, NEAR_CLIP_Z);

        float minUvX = Float.POSITIVE_INFINITY;
        float maxUvX = Float.NEGATIVE_INFINITY;
        float minUvY = Float.POSITIVE_INFINITY;
        float maxUvY = Float.NEGATIVE_INFINITY;

        boolean coverAll = false;
        for (int c = 0; c < 8; c++) {
            float x = (c & 1) == 0 ? minX : maxX;
            float y = (c & 2) == 0 ? minY : maxY;
            float z = (c & 4) == 0 ? minZ : clampedMaxZ;

            float clipX = proj[0] * x + proj[4] * y + proj[8] * z + proj[12];
            float clipY = proj[1] * x + proj[5] * y + proj[9] * z + proj[13];
            float clipW = proj[3] * x + proj[7] * y + proj[11] * z + proj[15];

            if (!Float.isFinite(clipW) || clipW <= 1.0e-5f) {
                coverAll = true;
                break;
            }
            float invW = 1.0f / clipW;
            float uvX = (clipX * invW) * 0.5f + 0.5f;
            float uvY = (clipY * invW) * 0.5f + 0.5f;
            if (uvX < minUvX) minUvX = uvX;
            if (uvX > maxUvX) maxUvX = uvX;
            if (uvY < minUvY) minUvY = uvY;
            if (uvY > maxUvY) maxUvY = uvY;
        }

        int tx0, tx1, ty0, ty1;
        if (coverAll) {
            tx0 = 0;
            tx1 = TILE_GRID_COLS - 1;
            ty0 = 0;
            ty1 = TILE_GRID_ROWS - 1;
        } else {
            minUvX -= TILE_UV_PAD;
            maxUvX += TILE_UV_PAD;
            minUvY -= TILE_UV_PAD;
            maxUvY += TILE_UV_PAD;
            if (maxUvX < 0.0f || minUvX > 1.0f || maxUvY < 0.0f || minUvY > 1.0f) {
                return;
            }
            tx0 = clampInt((int) Math.floor(minUvX * TILE_GRID_COLS), 0, TILE_GRID_COLS - 1);
            tx1 = clampInt((int) Math.floor(maxUvX * TILE_GRID_COLS), 0, TILE_GRID_COLS - 1);
            ty0 = clampInt((int) Math.floor(minUvY * TILE_GRID_ROWS), 0, TILE_GRID_ROWS - 1);
            ty1 = clampInt((int) Math.floor(maxUvY * TILE_GRID_ROWS), 0, TILE_GRID_ROWS - 1);
        }

        if (!isCapsule) {
            if (lightIdx < 24) {
                int bit = 1 << lightIdx;
                for (int ty = ty0; ty <= ty1; ty++) {
                    int rowBase = ty * TILE_GRID_COLS;
                    for (int tx = tx0; tx <= tx1; tx++) {
                        scratch.tilePtLo[rowBase + tx] |= bit;
                    }
                }
            } else {
                int bit = 1 << (lightIdx - 24);
                for (int ty = ty0; ty <= ty1; ty++) {
                    int rowBase = ty * TILE_GRID_COLS;
                    for (int tx = tx0; tx <= tx1; tx++) {
                        scratch.tilePtHi[rowBase + tx] |= bit;
                    }
                }
            }
        } else {
            if (lightIdx < 16) {
                int bit = 1 << lightIdx;
                for (int ty = ty0; ty <= ty1; ty++) {
                    int rowBase = ty * TILE_GRID_COLS;
                    for (int tx = tx0; tx <= tx1; tx++) {
                        scratch.tileCapLo[rowBase + tx] |= bit;
                    }
                }
            } else {
                int bit = 1 << (lightIdx - 16);
                for (int ty = ty0; ty <= ty1; ty++) {
                    int rowBase = ty * TILE_GRID_COLS;
                    for (int tx = tx0; tx <= tx1; tx++) {
                        scratch.tileCapHi[rowBase + tx] |= bit;
                    }
                }
            }
        }
    }

    /** Stable insertion sort descending on parallel (index, score) arrays (zero allocations). */
    private static void sortCandidatesDesc(int[] indices, double[] scores, int count) {
        for (int i = 1; i < count; i++) {
            int keyIdx = indices[i];
            double keyScore = scores[i];
            int j = i - 1;
            while (j >= 0 && scores[j] < keyScore) {
                indices[j + 1] = indices[j];
                scores[j + 1] = scores[j];
                j--;
            }
            indices[j + 1] = keyIdx;
            scores[j + 1] = keyScore;
        }
    }

    private static void writeVec4(FloatBuffer buf, int vec4Index, float x, float y, float z, float w) {
        int off = vec4Index * 4;
        buf.put(off, x);
        buf.put(off + 1, y);
        buf.put(off + 2, z);
        buf.put(off + 3, w);
    }

    private static double sanitizeScore(double v) {
        return Double.isFinite(v) ? v : 0.0;
    }

    private static float sanitizeFinite(float v, float fallback) {
        return Float.isFinite(v) ? v : fallback;
    }

    private static float sanitizeNonNeg(float v) {
        return (Float.isFinite(v) && v > 0.0f) ? v : 0.0f;
    }

    private static float clampFloat(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static int clampInt(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
