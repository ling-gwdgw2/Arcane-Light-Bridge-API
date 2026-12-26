// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.api;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.List;

/**
 * Canonical 16-byte {@code vec4}-aligned GPU Light Buffer Layout (ALB ABI v2.0 with v1.x compatibility).
 *
 * <p>Produces a bit-identical layout shared across:
 * <ul>
 *   <li>OpenGL 3.3+ {@code GL_RGBA32F} {@code 64 x 8} (8,192 B, ABI v2.0) or {@code 64 x 4} (4,096 B, legacy v1.x)</li>
 *   <li>OpenGL 4.3+ {@code std140} UBO / {@code std430} SSBO</li>
 *   <li>Future Vulkan 1.3 {@code VkBuffer} / Blaze3D {@code GpuBuffer} / Iris Aperture ({@code vec4 albData[512]})</li>
 * </ul>
 *
 * <p>ABI v2.0 layout ({@code 512 x vec4} = 8,192 bytes, zero extra texture samplers):
 * <ul>
 *   <li>Slots {@code 0..246}: 100% bit-identical superset of ABI v1.3 (Headers, 48 Points, 32 Capsules, Voxel Meta, 8x6 Pt/Cap Tiles, Global Bounds, Viewport Meta, Top-4 Point Volumetric Weights)</li>
 *   <li>Slot {@code 247}: ABI v2.0 Header 2 {@code (2.0, spotCount, areaCount, extFlags)}</li>
 *   <li>Slot {@code 248}: 2D World-XZ Coarse Grid Meta {@code (gridOriginRelX, gridOriginRelZ, invCellSize, 6.0)}</li>
 *   <li>Slot {@code 249}: Global Reflection Bounding Sphere {@code (reflCenterRel.xyz, reflRadiusSq)}</li>
 *   <li>Slots {@code 250..255}: Reserved v2.x Meta (6 slots)</li>
 *   <li>Slots {@code 256..319}: 16 Directional Spot Lights ({@code 16 x 4 vec4})</li>
 *   <li>Slots {@code 320..383}: 16 Unified Planar Area / Ring / Disc / Rect Lights ({@code 16 x 4 vec4})</li>
 *   <li>Slots {@code 384..431}: 8x6 Extended Screen-Space Tile Bitmasks ({@code (spotMask16, areaMask16, 0, 0)})</li>
 *   <li>Slots {@code 432..503}: 6x6 2D World-XZ Coarse Grid ({@code 36 x 2 vec4} — exact 1-bit-per-light for all 112 lights)</li>
 *   <li>Slots {@code 504..511}: Reserved v2.x Buffer Tail (8 slots)</li>
 * </ul>
 */
public final class LightBufferLayout {

    public static final float MAGIC_VERSION = 1001.0f;
    public static final float ABI_V20_MARKER = 2.0f;
    public static final String ABI_VERSION = "2.0";

    public static final int TEX_WIDTH = 64;
    public static final int TEX_HEIGHT_V1 = 4;
    public static final int TEX_HEIGHT_V2 = 8;
    public static final int TEX_HEIGHT = TEX_HEIGHT_V2;

    public static final int TOTAL_VEC4_COUNT_V1 = TEX_WIDTH * TEX_HEIGHT_V1;       // 256
    public static final int TOTAL_FLOAT_COUNT_V1 = TOTAL_VEC4_COUNT_V1 * 4;        // 1024
    public static final int TOTAL_BYTE_SIZE_V1 = TOTAL_FLOAT_COUNT_V1 * 4;         // 4096

    public static final int TOTAL_VEC4_COUNT = TEX_WIDTH * TEX_HEIGHT_V2;          // 512
    public static final int TOTAL_FLOAT_COUNT = TOTAL_VEC4_COUNT * 4;              // 2048
    public static final int TOTAL_BYTE_SIZE = TOTAL_FLOAT_COUNT * 4;               // 8192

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
    /** Slot 195: (originModX, originModY, originModZ, featureFlags). */
    public static final int VOXEL_META1_OFFSET = 195;

    /** Slots 196..243: 8x6 screen-space tile light bitmasks for Point &amp; Capsule (48 vec4s). */
    public static final int TILE_GRID_COLS = 8;
    public static final int TILE_GRID_ROWS = 6;
    public static final int TILE_GRID_COUNT = TILE_GRID_COLS * TILE_GRID_ROWS; // 48
    public static final int TILE_MASK_OFFSET = 196;

    /** Slot 244: Global Active Light Bounding Sphere (centerRel.xyz, radiusSq) across all 4 light types. */
    public static final int GLOBAL_BOUNDS_OFFSET = 244;
    /** Slot 245: Viewport &amp; Shadow Tier Meta (invRtWidth, invRtHeight, secondaryVoxelMaxDist, secondaryVoxelCap). */
    public static final int VIEWPORT_META_OFFSET = 245;
    /** Slot 246: Top-4 Point Volumetric Weights (ptVolW0..3). */
    public static final int POINT_VOL_WEIGHTS_OFFSET = 246;

    /** Slot 247 (v2.0): Header 2 (abiVersion=2.0, spotCount, areaCount, extFlags). */
    public static final int HEADER2_OFFSET = 247;
    /** Slot 248 (v2.0): 6x6 World-XZ Coarse Grid Meta (gridOriginRelX, gridOriginRelZ, invCellSize, 6.0). */
    public static final int XZ_GRID_META_OFFSET = 248;
    /** Slot 249 (v2.0): Global Reflection Bounding Sphere (reflCenterRel.xyz, reflRadiusSq). */
    public static final int REFL_BOUNDS_OFFSET = 249;
    /** Slots 250..255: remaining 6 reserved header-tail slots. */
    public static final int FREE_RESERVED_OFFSET = 250;

    /** Slots 256..319 (v2.0): 16 Directional Spot Lights (4 vec4 per light). */
    public static final int SPOT_OFFSET = 256;
    public static final int SPOT_STRIDE = 4;
    public static final int MAX_SPOT_LIGHTS_ABI = 16;

    /** Slots 320..383 (v2.0): 16 Unified Planar Area / Ring / Disc / Rect Lights (4 vec4 per light). */
    public static final int AREA_OFFSET = 320;
    public static final int AREA_STRIDE = 4;
    public static final int MAX_AREA_LIGHTS_ABI = 16;

    /** Slots 384..431 (v2.0): 8x6 Extended Screen-Space Tile Bitmasks (spotMask16, areaMask16, 0, 0). */
    public static final int EXT_TILE_MASK_OFFSET = 384;

    /** Slots 432..503 (v2.0): 6x6 World-XZ Coarse Grid (36 cells x 2 vec4 = 72 vec4s). */
    public static final int XZ_GRID_DIM = 6;
    public static final int XZ_GRID_CELL_COUNT = XZ_GRID_DIM * XZ_GRID_DIM; // 36
    public static final int XZ_GRID_STRIDE = 2;
    public static final int XZ_GRID_OFFSET = 432;

    /** Slots 504..511 (v2.0): remaining 8 reserved tail slots. */
    public static final int FREE_TAIL_RESERVED_OFFSET = 504;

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
    /** Bit 5 (v2.0): Extended Spot &amp; Area/Ring light pools active (Slots 256..383). */
    public static final int FEATURE_SPOT_AREA_LIGHTS = 32;
    /** Bit 6 (v2.0): 6x6 World-XZ Coarse Grid active for Water/Glass Reflections (Slots 432..503). */
    public static final int FEATURE_XZ_COARSE_GRID = 64;
    /** Bit 7 (v2.0): 8x6 Extended Screen-Tile Bitmasks active for Spot &amp; Area/Ring lights (Slots 384..431). */
    public static final int FEATURE_EXTENDED_TILE_MASKS = 128;

    public static final float DEFAULT_SECONDARY_VOXEL_MAX_DIST = 28.0f;
    public static final int DEFAULT_SECONDARY_VOXEL_CAP = 8;

    public static final float SIGN_EPSILON = 0.001f;
    /** Offset applied to negative shadow channel when {@code castShadow == false} (distinguishes from Tier-2 eligible lights). */
    public static final float NO_SHADOW_ENCODING_OFFSET = 64.0f;
    public static final int MAX_POINT_VOLUMETRIC_SLOTS = 4;
    public static final float MIN_SOFT_RADIUS = 0.05f;
    public static final float MIN_CORE_RADIUS = 0.05f;

    private static final float NEAR_CLIP_Z = -0.05f;
    private static final float TILE_UV_PAD = 0.035f;
    private static final float REFL_POINT_MULT = 2.2f;
    private static final float REFL_CAPSULE_MULT = 2.4f;
    private static final float REFL_SPOT_MULT = 2.2f;
    private static final float REFL_AREA_MULT = 2.2f;
    private static final float COS_45 = 0.70710678f;

    private static final byte SLOT_POINT = 0;
    private static final byte SLOT_CAPSULE = 1;
    private static final byte SLOT_SPOT = 2;
    private static final byte SLOT_AREA = 3;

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
            float globalStrength,
            int maxActiveSpots,
            int maxActiveAreas
    ) {
        public static final PackConfig DEFAULT = new PackConfig(
                16, 8, 6, 4, 10, 1.0f, 1.0f, 1.0f, 8, 8
        );

        /** Backward-compatible ABI v1.x 8-argument constructor (defaults Spots=8, Areas=8). */
        public PackConfig(
                int maxActivePoints,
                int maxActiveCapsules,
                int maxShadowLights,
                int maxVolumetricLights,
                int shadowSteps,
                float volumetricScale,
                float specularScale,
                float globalStrength
        ) {
            this(
                    maxActivePoints, maxActiveCapsules, maxShadowLights, maxVolumetricLights,
                    shadowSteps, volumetricScale, specularScale, globalStrength,
                    8, 8
            );
        }

        public PackConfig {
            maxActivePoints = clampInt(maxActivePoints, 0, MAX_POINT_LIGHTS_ABI);
            maxActiveCapsules = clampInt(maxActiveCapsules, 0, MAX_CAPSULE_LIGHTS_ABI);
            maxShadowLights = clampInt(maxShadowLights, 0, 16);
            maxVolumetricLights = clampInt(maxVolumetricLights, 0, 16);
            shadowSteps = clampInt(shadowSteps, 0, 16);
            volumetricScale = clampFloat(sanitizeFinite(volumetricScale, 1.0f), 0.0f, 2.0f);
            specularScale = clampFloat(sanitizeFinite(specularScale, 1.0f), 0.0f, 2.0f);
            globalStrength = clampFloat(sanitizeFinite(globalStrength, 1.0f), 0.0f, 2.0f);
            maxActiveSpots = clampInt(maxActiveSpots, 0, MAX_SPOT_LIGHTS_ABI);
            maxActiveAreas = clampInt(maxActiveAreas, 0, MAX_AREA_LIGHTS_ABI);
        }
    }

    public record PackResult(
            int packedPointCount,
            int packedCapsuleCount,
            int shadowCasterCount,
            int volumetricLightCount,
            int packedSpotCount,
            int packedAreaCount
    ) {
        public static final PackResult EMPTY = new PackResult(0, 0, 0, 0, 0, 0);

        /** Backward-compatible ABI v1.x 4-argument constructor. */
        public PackResult(int packedPointCount, int packedCapsuleCount, int shadowCasterCount, int volumetricLightCount) {
            this(packedPointCount, packedCapsuleCount, shadowCasterCount, volumetricLightCount, 0, 0);
        }

        public int totalActiveLights() {
            return packedPointCount + packedCapsuleCount + packedSpotCount + packedAreaCount;
        }
    }

    /**
     * Reusable per-frame ABI v2.0 / v1.x packing parameters (Zero-GC, Pure-Java with no JOML/GL dependency).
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
        /** Enables ABI v2.0 8 KB packing (Spot + Area/Ring lights, Extended Tiles, 6x6 XZ Grid, Reflection Bounds). */
        public boolean abiV20Enabled = true;
        /** Enables 6x6 World-XZ Coarse Grid binning for Water/Glass Mirror Reflections (requires RGBA32F + ABI v2.0). */
        public boolean allowXzGridCulling = true;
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
            this.enableSecondaryVoxelTier = true;
            this.enableMacroVoxelSkip = false;
            this.enableSoftVoxelShadows = false;
            this.abiV20Enabled = true;
            this.allowXzGridCulling = allowTileCulling;
            this.secondaryVoxelMaxDist = DEFAULT_SECONDARY_VOXEL_MAX_DIST;
            this.secondaryVoxelCap = DEFAULT_SECONDARY_VOXEL_CAP;
            this.invRtWidth = invRtWidth;
            this.invRtHeight = invRtHeight;
            this.modelView16 = modelView16;
            this.projection16 = projection16;
        }
    }

    private static final int MAX_COMBINED_SLOTS =
            MAX_POINT_LIGHTS_ABI + MAX_CAPSULE_LIGHTS_ABI + MAX_SPOT_LIGHTS_ABI + MAX_AREA_LIGHTS_ABI; // 112

    /** Per-thread reusable scratch buffers eliminating all per-frame heap allocations during packing. */
    private static final class PackScratch {
        final LightStagingBuffer legacyStaging = new LightStagingBuffer();
        final FramePackContext legacyCtx = new FramePackContext();

        int[] ptOrder = new int[128];
        double[] ptEffScore = new double[128];
        boolean[] ptBehindCam = new boolean[128];
        int[] capOrder = new int[64];
        double[] capEffScore = new double[64];
        boolean[] capBehindCam = new boolean[64];
        int[] spOrder = new int[32];
        double[] spEffScore = new double[32];
        boolean[] spBehindCam = new boolean[32];
        int[] arOrder = new int[32];
        double[] arEffScore = new double[32];
        boolean[] arBehindCam = new boolean[32];

        final boolean[] pointShadowGrant = new boolean[MAX_POINT_LIGHTS_ABI];
        final boolean[] pointVolGrant = new boolean[MAX_POINT_LIGHTS_ABI];
        final boolean[] capsuleShadowGrant = new boolean[MAX_CAPSULE_LIGHTS_ABI];
        final boolean[] capsuleVolGrant = new boolean[MAX_CAPSULE_LIGHTS_ABI];
        final boolean[] spotShadowGrant = new boolean[MAX_SPOT_LIGHTS_ABI];
        final boolean[] spotVolGrant = new boolean[MAX_SPOT_LIGHTS_ABI];
        final boolean[] areaShadowGrant = new boolean[MAX_AREA_LIGHTS_ABI];
        final boolean[] areaVolGrant = new boolean[MAX_AREA_LIGHTS_ABI];

        final byte[] slotType = new byte[MAX_COMBINED_SLOTS];
        final int[] slotIndex = new int[MAX_COMBINED_SLOTS];
        final double[] slotScore = new double[MAX_COMBINED_SLOTS];
        final boolean[] slotWantsShadow = new boolean[MAX_COMBINED_SLOTS];
        final boolean[] slotWantsVol = new boolean[MAX_COMBINED_SLOTS];
        final int[] order = new int[MAX_COMBINED_SLOTS];

        final int[] tilePtLo = new int[TILE_GRID_COUNT];
        final int[] tilePtHi = new int[TILE_GRID_COUNT];
        final int[] tileCapLo = new int[TILE_GRID_COUNT];
        final int[] tileCapHi = new int[TILE_GRID_COUNT];
        final int[] tileSpot = new int[TILE_GRID_COUNT];
        final int[] tileArea = new int[TILE_GRID_COUNT];

        final int[] xzPtLo = new int[XZ_GRID_CELL_COUNT];
        final int[] xzPtHi = new int[XZ_GRID_CELL_COUNT];
        final int[] xzCapLo = new int[XZ_GRID_CELL_COUNT];
        final int[] xzCapHi = new int[XZ_GRID_CELL_COUNT];
        final int[] xzSpot = new int[XZ_GRID_CELL_COUNT];
        final int[] xzArea = new int[XZ_GRID_CELL_COUNT];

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

        // Tight direct-lighting and reflection bounding spheres for packed Spot Lights
        final float[] packedSpBsX = new float[MAX_SPOT_LIGHTS_ABI];
        final float[] packedSpBsY = new float[MAX_SPOT_LIGHTS_ABI];
        final float[] packedSpBsZ = new float[MAX_SPOT_LIGHTS_ABI];
        final float[] packedSpBsR = new float[MAX_SPOT_LIGHTS_ABI];
        final float[] packedSpReflX = new float[MAX_SPOT_LIGHTS_ABI];
        final float[] packedSpReflY = new float[MAX_SPOT_LIGHTS_ABI];
        final float[] packedSpReflZ = new float[MAX_SPOT_LIGHTS_ABI];
        final float[] packedSpReflR = new float[MAX_SPOT_LIGHTS_ABI];

        // Direct-lighting and reflection bounding spheres for packed Area/Ring Lights
        final float[] packedArRelX = new float[MAX_AREA_LIGHTS_ABI];
        final float[] packedArRelY = new float[MAX_AREA_LIGHTS_ABI];
        final float[] packedArRelZ = new float[MAX_AREA_LIGHTS_ABI];
        final float[] packedArDirectR = new float[MAX_AREA_LIGHTS_ABI];
        final float[] packedArReflR = new float[MAX_AREA_LIGHTS_ABI];

        void ensurePtOrderCap(int n) {
            if (n > ptOrder.length) {
                int cap = Math.max(n, ptOrder.length * 2);
                ptOrder = new int[cap];
                ptEffScore = new double[cap];
                ptBehindCam = new boolean[cap];
            }
        }

        void ensureCapOrderCap(int n) {
            if (n > capOrder.length) {
                int cap = Math.max(n, capOrder.length * 2);
                capOrder = new int[cap];
                capEffScore = new double[cap];
                capBehindCam = new boolean[cap];
            }
        }

        void ensureSpOrderCap(int n) {
            if (n > spOrder.length) {
                int cap = Math.max(n, spOrder.length * 2);
                spOrder = new int[cap];
                spEffScore = new double[cap];
                spBehindCam = new boolean[cap];
            }
        }

        void ensureArOrderCap(int n) {
            if (n > arOrder.length) {
                int cap = Math.max(n, arOrder.length * 2);
                arOrder = new int[cap];
                arEffScore = new double[cap];
                arBehindCam = new boolean[cap];
            }
        }
    }

    private static final ThreadLocal<PackScratch> SCRATCH = ThreadLocal.withInitial(PackScratch::new);

    private LightBufferLayout() {}

    /** Allocates a single reusable 8,192-byte ABI v2.0 direct native-order buffer (never allocate per frame). */
    public static ByteBuffer allocateReusableDirectBuffer() {
        return ByteBuffer.allocateDirect(TOTAL_BYTE_SIZE).order(ByteOrder.nativeOrder());
    }

    /** Allocates a legacy 4,096-byte ABI v1.x direct native-order buffer (primarily for compatibility tests). */
    public static ByteBuffer allocateLegacy4KbDirectBuffer() {
        return ByteBuffer.allocateDirect(TOTAL_BYTE_SIZE_V1).order(ByteOrder.nativeOrder());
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
        if (directByteBuffer == null || directByteBuffer.capacity() < TOTAL_BYTE_SIZE_V1) {
            throw new IllegalArgumentException("directByteBuffer capacity must be >= " + TOTAL_BYTE_SIZE_V1 + " bytes");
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
        ctx.abiV20Enabled = (out != null && out.limit() >= TOTAL_FLOAT_COUNT);
        ctx.allowXzGridCulling = false;
        ctx.secondaryVoxelMaxDist = DEFAULT_SECONDARY_VOXEL_MAX_DIST;
        ctx.secondaryVoxelCap = DEFAULT_SECONDARY_VOXEL_CAP;
        return packSoA(out, st, config, ctx);
    }

    /**
     * Zero-GC ABI v2.0 / v1.x packer operating directly on a reusable {@link LightStagingBuffer}
     * and {@link FramePackContext}.
     *
     * <p>When {@code ctx.abiV20Enabled} is {@code true} and {@code out.limit() >= 2048}, emits
     * the full 8,192-byte ({@code 64x8}) ABI v2.0 layout including Spot + Area/Ring lights,
     * 8x6 Extended Screen-Tile Bitmasks, Global Reflection Bounding Sphere, and 6x6 World-XZ Coarse Grid.
     * Otherwise emits the strictly 4,096-byte ({@code 64x4}) ABI v1.x layout without touching slots {@code >= 256}.
     */
    public static PackResult packSoA(
            FloatBuffer out,
            LightStagingBuffer staging,
            PackConfig config,
            FramePackContext ctx
    ) {
        if (out == null || out.limit() < TOTAL_FLOAT_COUNT_V1) {
            throw new IllegalArgumentException("FloatBuffer limit must be >= " + TOTAL_FLOAT_COUNT_V1 + " floats");
        }
        boolean abiV20 = (ctx == null || ctx.abiV20Enabled) && out.limit() >= TOTAL_FLOAT_COUNT;
        int clearFloats = abiV20 ? TOTAL_FLOAT_COUNT : TOTAL_FLOAT_COUNT_V1;

        PackConfig cfg = (config != null) ? config : PackConfig.DEFAULT;
        double camX = ctx != null ? ctx.camX : 0.0;
        double camY = ctx != null ? ctx.camY : 0.0;
        double camZ = ctx != null ? ctx.camZ : 0.0;
        int frameIndex = ctx != null ? ctx.frameIndex : 0;
        float frameMod64 = (float) (frameIndex & 63);

        for (int i = 0; i < clearFloats; i++) {
            out.put(i, 0.0f);
        }

        boolean noInput = (staging == null || staging.isEmpty());
        if (noInput || cfg.globalStrength() <= 1.0e-4f
                || !Double.isFinite(camX) || !Double.isFinite(camY) || !Double.isFinite(camZ)) {
            writeVec4(out, 0, MAGIC_VERSION, 0.0f, 0.0f, 0.0f);
            writeVec4(out, 1, (float) cfg.shadowSteps(), cfg.volumetricScale(), cfg.specularScale(), frameMod64);
            if (abiV20) {
                writeVec4(out, HEADER2_OFFSET, ABI_V20_MARKER, 0.0f, 0.0f, 0.0f);
            }
            return PackResult.EMPTY;
        }

        float[] mv = (ctx != null && ctx.modelView16 != null && ctx.modelView16.length >= 16) ? ctx.modelView16 : null;
        float[] proj = (ctx != null && ctx.projection16 != null && ctx.projection16.length >= 16) ? ctx.projection16 : null;
        boolean hasMatrices = (mv != null && proj != null
                && Float.isFinite(proj[0]) && Float.isFinite(proj[5])
                && Math.abs(proj[0]) > 1.0e-4f && Math.abs(proj[5]) > 1.0e-4f
                && Float.isFinite(mv[0]) && Float.isFinite(mv[10]));
        boolean doTileCulling = hasMatrices && (ctx == null || ctx.allowTileCulling);
        boolean doXzGrid = abiV20 && (ctx == null || ctx.allowXzGridCulling);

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
                if (!Float.isFinite(relX) || !Float.isFinite(relY) || !Float.isFinite(relZ)) {
                    continue;
                }
                float maxR = clampFloat(sanitizeNonNeg(staging.ptRadius[i]), 0.1f, 512.0f);
                float distToCam = dist3(relX, relY, relZ);
                double effScore = computeFairPriority(staging.ptPriority[i], distToCam, maxR);
                boolean behindCam = false;

                if (hasMatrices) {
                    double vz = (double) mv[2] * relX + (double) mv[6] * relY + (double) mv[10] * relZ + mv[14];
                    if (!Double.isFinite(vz)) {
                        continue;
                    }
                    if (vz - maxR > 0.0) {
                        if (vz > maxR * REFL_POINT_MULT) {
                            continue;
                        }
                        behindCam = true;
                        effScore *= 0.25;
                    }
                }
                scratch.ptBehindCam[i] = behindCam;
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
                if (!Float.isFinite(sX) || !Float.isFinite(sY) || !Float.isFinite(sZ)
                        || !Float.isFinite(eX) || !Float.isFinite(eY) || !Float.isFinite(eZ)) {
                    continue;
                }
                float maxR = clampFloat(sanitizeNonNeg(staging.capRadius[i]), 0.1f, 512.0f);
                float distToCam = originToSegmentDist(sX, sY, sZ, eX, eY, eZ);
                double effScore = computeFairPriority(staging.capPriority[i], distToCam, maxR);
                boolean behindCam = false;

                if (hasMatrices) {
                    double svz = (double) mv[2] * sX + (double) mv[6] * sY + (double) mv[10] * sZ + mv[14];
                    double evz = (double) mv[2] * eX + (double) mv[6] * eY + (double) mv[10] * eZ + mv[14];
                    if (!Double.isFinite(svz) || !Double.isFinite(evz)) {
                        continue;
                    }
                    double minBehindZ = Math.min(svz, evz);
                    if (minBehindZ - maxR > 0.0) {
                        if (minBehindZ > maxR * REFL_CAPSULE_MULT) {
                            continue;
                        }
                        behindCam = true;
                        effScore *= 0.25;
                    }
                }
                scratch.capBehindCam[i] = behindCam;
                scratch.capOrder[candCapCount] = i;
                scratch.capEffScore[candCapCount] = effScore;
                candCapCount++;
            }
            sortCandidatesDesc(scratch.capOrder, scratch.capEffScore, candCapCount);
        }

        // 2b. Collect & CPU-frustum-cull candidate Spot Lights (ABI v2.0)
        int candSpCount = 0;
        if (abiV20 && staging.spotCount > 0 && cfg.maxActiveSpots() > 0) {
            scratch.ensureSpOrderCap(staging.spotCount);
            for (int i = 0; i < staging.spotCount; i++) {
                float relX = (float) (staging.spX[i] - camX);
                float relY = (float) (staging.spY[i] - camY);
                float relZ = (float) (staging.spZ[i] - camZ);
                if (!Float.isFinite(relX) || !Float.isFinite(relY) || !Float.isFinite(relZ)) {
                    continue;
                }
                float maxR = clampFloat(sanitizeNonNeg(staging.spRadius[i]), 0.1f, 512.0f);
                float outerRad = (float) Math.toRadians(clampFloat(staging.spOuterDeg[i], 1.0f, 89.5f));
                float cosOuter = Math.min((float) Math.cos(outerRad), 0.99985f);
                float sinOuter = (float) Math.sin(outerRad);
                float softR = clampFloat(sanitizeNonNeg(staging.spSoftRadius[i]), MIN_SOFT_RADIUS, 32.0f);
                float coneOff = spotConeSphereOffset(maxR, cosOuter);
                float coneR = spotConeSphereRadius(maxR, cosOuter, sinOuter) + softR;
                float cx = relX + staging.spDirX[i] * coneOff;
                float cy = relY + staging.spDirY[i] * coneOff;
                float cz = relZ + staging.spDirZ[i] * coneOff;
                if (!Float.isFinite(cx) || !Float.isFinite(cy) || !Float.isFinite(cz)) {
                    continue;
                }
                float distToCam = dist3(cx, cy, cz);
                double effScore = computeFairPriority(staging.spPriority[i], distToCam, Math.max(coneR, maxR * 0.5f));
                boolean behindCam = false;

                if (hasMatrices) {
                    double vz = (double) mv[2] * cx + (double) mv[6] * cy + (double) mv[10] * cz + mv[14];
                    if (!Double.isFinite(vz)) {
                        continue;
                    }
                    if (vz - coneR > 0.0) {
                        float rMax = maxR * REFL_SPOT_MULT;
                        float rOff = spotConeSphereOffset(rMax, cosOuter);
                        float rConeR = spotConeSphereRadius(rMax, cosOuter, sinOuter) + softR;
                        double rcx = (double) relX + (double) staging.spDirX[i] * rOff;
                        double rcy = (double) relY + (double) staging.spDirY[i] * rOff;
                        double rcz = (double) relZ + (double) staging.spDirZ[i] * rOff;
                        double rvz = (double) mv[2] * rcx + (double) mv[6] * rcy + (double) mv[10] * rcz + mv[14];
                        if (!Double.isFinite(rvz) || rvz - rConeR > 0.0) {
                            continue;
                        }
                        behindCam = true;
                        effScore *= 0.25;
                    }
                }
                scratch.spBehindCam[i] = behindCam;
                scratch.spOrder[candSpCount] = i;
                scratch.spEffScore[candSpCount] = effScore;
                candSpCount++;
            }
            sortCandidatesDesc(scratch.spOrder, scratch.spEffScore, candSpCount);
        }

        // 2c. Collect & CPU-frustum-cull candidate Planar Area / Ring / Disc / Rect Lights (ABI v2.0)
        int candArCount = 0;
        if (abiV20 && staging.areaCount > 0 && cfg.maxActiveAreas() > 0) {
            scratch.ensureArOrderCap(staging.areaCount);
            for (int i = 0; i < staging.areaCount; i++) {
                float relX = (float) (staging.arX[i] - camX);
                float relY = (float) (staging.arY[i] - camY);
                float relZ = (float) (staging.arZ[i] - camZ);
                if (!Float.isFinite(relX) || !Float.isFinite(relY) || !Float.isFinite(relZ)) {
                    continue;
                }
                float maxR = clampFloat(sanitizeNonNeg(staging.arMaxRadius[i]), 0.1f, 512.0f);
                float shapeR = computeAreaShapeRadius(staging.arShape[i], staging.arOuterOrHalfW[i], staging.arInnerOrHalfH[i]);
                float effR = maxR + shapeR;
                float distToCam = dist3(relX, relY, relZ);
                double effScore = computeFairPriority(staging.arPriority[i], distToCam, effR);
                boolean behindCam = false;

                if (hasMatrices) {
                    double vz = (double) mv[2] * relX + (double) mv[6] * relY + (double) mv[10] * relZ + mv[14];
                    if (!Double.isFinite(vz)) {
                        continue;
                    }
                    if (vz - effR > 0.0) {
                        if (vz > maxR * REFL_AREA_MULT + shapeR) {
                            continue;
                        }
                        behindCam = true;
                        effScore *= 0.25;
                    }
                }
                scratch.arBehindCam[i] = behindCam;
                scratch.arOrder[candArCount] = i;
                scratch.arEffScore[candArCount] = effScore;
                candArCount++;
            }
            sortCandidatesDesc(scratch.arOrder, scratch.arEffScore, candArCount);
        }

        int pointCount = Math.min(candPtCount, cfg.maxActivePoints());
        int capsuleCount = Math.min(candCapCount, cfg.maxActiveCapsules());
        int spotCount = abiV20 ? Math.min(candSpCount, cfg.maxActiveSpots()) : 0;
        int areaCount = abiV20 ? Math.min(candArCount, cfg.maxActiveAreas()) : 0;

        if (pointCount == 0 && capsuleCount == 0 && spotCount == 0 && areaCount == 0) {
            writeVec4(out, 0, MAGIC_VERSION, 0.0f, 0.0f, 0.0f);
            writeVec4(out, 1, (float) cfg.shadowSteps(), cfg.volumetricScale(), cfg.specularScale(), frameMod64);
            if (abiV20) {
                writeVec4(out, HEADER2_OFFSET, ABI_V20_MARKER, 0.0f, 0.0f, 0.0f);
            }
            return PackResult.EMPTY;
        }

        // 3. Global combined priority ranking across all 4 light types for Shadow & Volumetric budgets
        Arrays.fill(scratch.pointShadowGrant, 0, pointCount, false);
        Arrays.fill(scratch.pointVolGrant, 0, pointCount, false);
        Arrays.fill(scratch.capsuleShadowGrant, 0, capsuleCount, false);
        Arrays.fill(scratch.capsuleVolGrant, 0, capsuleCount, false);
        Arrays.fill(scratch.spotShadowGrant, 0, spotCount, false);
        Arrays.fill(scratch.spotVolGrant, 0, spotCount, false);
        Arrays.fill(scratch.areaShadowGrant, 0, areaCount, false);
        Arrays.fill(scratch.areaVolGrant, 0, areaCount, false);

        int total = 0;
        for (int i = 0; i < pointCount; i++) {
            int srcIdx = scratch.ptOrder[i];
            scratch.slotType[total] = SLOT_POINT;
            scratch.slotIndex[total] = i;
            scratch.slotScore[total] = scratch.ptEffScore[i];
            scratch.slotWantsShadow[total] = staging.ptCastShadow[srcIdx];
            scratch.slotWantsVol[total] = !scratch.ptBehindCam[srcIdx] && sanitizeNonNeg(staging.ptVolWeight[srcIdx]) > 1.0e-4f;
            scratch.order[total] = total;
            total++;
        }
        for (int i = 0; i < capsuleCount; i++) {
            int srcIdx = scratch.capOrder[i];
            scratch.slotType[total] = SLOT_CAPSULE;
            scratch.slotIndex[total] = i;
            scratch.slotScore[total] = scratch.capEffScore[i];
            scratch.slotWantsShadow[total] = staging.capCastShadow[srcIdx];
            scratch.slotWantsVol[total] = !scratch.capBehindCam[srcIdx] && sanitizeNonNeg(staging.capVolWeight[srcIdx]) > 1.0e-4f;
            scratch.order[total] = total;
            total++;
        }
        for (int i = 0; i < spotCount; i++) {
            int srcIdx = scratch.spOrder[i];
            scratch.slotType[total] = SLOT_SPOT;
            scratch.slotIndex[total] = i;
            scratch.slotScore[total] = scratch.spEffScore[i];
            scratch.slotWantsShadow[total] = staging.spCastShadow[srcIdx];
            scratch.slotWantsVol[total] = !scratch.spBehindCam[srcIdx] && sanitizeNonNeg(staging.spVolWeight[srcIdx]) > 1.0e-4f;
            scratch.order[total] = total;
            total++;
        }
        for (int i = 0; i < areaCount; i++) {
            int srcIdx = scratch.arOrder[i];
            scratch.slotType[total] = SLOT_AREA;
            scratch.slotIndex[total] = i;
            scratch.slotScore[total] = scratch.arEffScore[i];
            scratch.slotWantsShadow[total] = staging.arCastShadow[srcIdx];
            scratch.slotWantsVol[total] = !scratch.arBehindCam[srcIdx] && sanitizeNonNeg(staging.arVolWeight[srcIdx]) > 1.0e-4f;
            scratch.order[total] = total;
            total++;
        }

        // Stable insertion sort descending by priorityScore (N <= 112, zero allocations)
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
            byte type = scratch.slotType[slot];
            int idx = scratch.slotIndex[slot];
            if (scratch.slotWantsShadow[slot] && shadowUsed < cfg.maxShadowLights() && cfg.shadowSteps() > 0) {
                if (type == SLOT_POINT) scratch.pointShadowGrant[idx] = true;
                else if (type == SLOT_CAPSULE) scratch.capsuleShadowGrant[idx] = true;
                else if (type == SLOT_SPOT) scratch.spotShadowGrant[idx] = true;
                else scratch.areaShadowGrant[idx] = true;
                shadowUsed++;
            }
            if (scratch.slotWantsVol[slot] && volUsed < cfg.maxVolumetricLights() && cfg.volumetricScale() > 1.0e-4f) {
                if (type == SLOT_POINT) {
                    if (idx < MAX_POINT_VOLUMETRIC_SLOTS) {
                        scratch.pointVolGrant[idx] = true;
                        volUsed++;
                    }
                } else if (type == SLOT_CAPSULE) {
                    scratch.capsuleVolGrant[idx] = true;
                    volUsed++;
                } else if (type == SLOT_SPOT) {
                    scratch.spotVolGrant[idx] = true;
                    volUsed++;
                } else {
                    scratch.areaVolGrant[idx] = true;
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

        // Track both direct lighting AABB (Slot 244) and expanded reflection AABB (Slot 249) in double
        double minBX = Double.POSITIVE_INFINITY, minBY = Double.POSITIVE_INFINITY, minBZ = Double.POSITIVE_INFINITY;
        double maxBX = Double.NEGATIVE_INFINITY, maxBY = Double.NEGATIVE_INFINITY, maxBZ = Double.NEGATIVE_INFINITY;
        double rMinBX = Double.POSITIVE_INFINITY, rMinBY = Double.POSITIVE_INFINITY, rMinBZ = Double.POSITIVE_INFINITY;
        double rMaxBX = Double.NEGATIVE_INFINITY, rMaxBY = Double.NEGATIVE_INFINITY, rMaxBZ = Double.NEGATIVE_INFINITY;

        float ptVolW0 = 0.0f, ptVolW1 = 0.0f, ptVolW2 = 0.0f, ptVolW3 = 0.0f;

        // 5. Pack Point Lights (Slots 2..97)
        for (int i = 0; i < pointCount; i++) {
            int src = scratch.ptOrder[i];
            int base = POINT_OFFSET + i * POINT_STRIDE;

            float relX = (float) (staging.ptX[src] - camX);
            float relY = (float) (staging.ptY[src] - camY);
            float relZ = (float) (staging.ptZ[src] - camZ);
            float maxR = clampFloat(sanitizeNonNeg(staging.ptRadius[src]), 0.1f, 512.0f);
            float reflR = maxR * REFL_POINT_MULT;

            scratch.packedPtRelX[i] = relX;
            scratch.packedPtRelY[i] = relY;
            scratch.packedPtRelZ[i] = relZ;
            scratch.packedPtMaxR[i] = maxR;

            minBX = Math.min(minBX, (double) relX - maxR);
            maxBX = Math.max(maxBX, (double) relX + maxR);
            minBY = Math.min(minBY, (double) relY - maxR);
            maxBY = Math.max(maxBY, (double) relY + maxR);
            minBZ = Math.min(minBZ, (double) relZ - maxR);
            maxBZ = Math.max(maxBZ, (double) relZ + maxR);

            rMinBX = Math.min(rMinBX, (double) relX - reflR);
            rMaxBX = Math.max(rMaxBX, (double) relX + reflR);
            rMinBY = Math.min(rMinBY, (double) relY - reflR);
            rMaxBY = Math.max(rMaxBY, (double) relY + reflR);
            rMinBZ = Math.min(rMinBZ, (double) relZ - reflR);
            rMaxBZ = Math.max(rMaxBZ, (double) relZ + reflR);

            float inten = clampFloat(sanitizeNonNeg(staging.ptIntensity[src]), 0.0f, 32.0f);
            float linR = scaleColorChannel(staging.ptR[src], inten);
            float linG = scaleColorChannel(staging.ptG[src], inten);
            float linB = scaleColorChannel(staging.ptB[src], inten);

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

        // 6. Pack Capsule Lights (Slots 98..193)
        for (int i = 0; i < capsuleCount; i++) {
            int src = scratch.capOrder[i];
            int base = CAPSULE_OFFSET + i * CAPSULE_STRIDE;

            float sX = (float) (staging.capSX[src] - camX);
            float sY = (float) (staging.capSY[src] - camY);
            float sZ = (float) (staging.capSZ[src] - camZ);
            float maxR = clampFloat(sanitizeNonNeg(staging.capRadius[src]), 0.1f, 512.0f);
            float reflR = maxR * REFL_CAPSULE_MULT;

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

            minBX = Math.min(minBX, Math.min((double) sX, (double) eX) - maxR);
            maxBX = Math.max(maxBX, Math.max((double) sX, (double) eX) + maxR);
            minBY = Math.min(minBY, Math.min((double) sY, (double) eY) - maxR);
            maxBY = Math.max(maxBY, Math.max((double) sY, (double) eY) + maxR);
            minBZ = Math.min(minBZ, Math.min((double) sZ, (double) eZ) - maxR);
            maxBZ = Math.max(maxBZ, Math.max((double) sZ, (double) eZ) + maxR);

            rMinBX = Math.min(rMinBX, Math.min((double) sX, (double) eX) - reflR);
            rMaxBX = Math.max(rMaxBX, Math.max((double) sX, (double) eX) + reflR);
            rMinBY = Math.min(rMinBY, Math.min((double) sY, (double) eY) - reflR);
            rMaxBY = Math.max(rMaxBY, Math.max((double) sY, (double) eY) + reflR);
            rMinBZ = Math.min(rMinBZ, Math.min((double) sZ, (double) eZ) - reflR);
            rMaxBZ = Math.max(rMaxBZ, Math.max((double) sZ, (double) eZ) + reflR);

            float coreR = clampFloat(sanitizeNonNeg(staging.capCoreRadius[src]), MIN_CORE_RADIUS, 32.0f);
            float signedCoreR = staging.capVoidDarkCore[src] ? -coreR : coreR;

            float inten = clampFloat(sanitizeNonNeg(staging.capIntensity[src]), 0.0f, 32.0f);
            float linR = scaleColorChannel(staging.capR[src], inten);
            float linG = scaleColorChannel(staging.capG[src], inten);
            float linB = scaleColorChannel(staging.capB[src], inten);

            float volW = scratch.capsuleVolGrant[i]
                    ? clampFloat(sanitizeNonNeg(staging.capVolWeight[src]), 0.0f, 8.0f)
                    : 0.0f;
            float signedVolAndShadow = encodeShadowAndVol(volW, scratch.capsuleShadowGrant[i], staging.capCastShadow[src]);

            writeVec4(out, base, sX, sY, sZ, maxR);
            writeVec4(out, base + 1, eX, eY, eZ, signedCoreR);
            writeVec4(out, base + 2, linR, linG, linB, signedVolAndShadow);
        }

        // 6b. Pack Spot Lights (ABI v2.0, Slots 256..319)
        for (int i = 0; i < spotCount; i++) {
            int src = scratch.spOrder[i];
            int base = SPOT_OFFSET + i * SPOT_STRIDE;

            float relX = (float) (staging.spX[src] - camX);
            float relY = (float) (staging.spY[src] - camY);
            float relZ = (float) (staging.spZ[src] - camZ);
            float maxR = clampFloat(sanitizeNonNeg(staging.spRadius[src]), 0.1f, 512.0f);

            float dirX = staging.spDirX[src];
            float dirY = staging.spDirY[src];
            float dirZ = staging.spDirZ[src];

            float outerDeg = clampFloat(staging.spOuterDeg[src], 1.0f, 89.5f);
            float innerDeg = clampFloat(staging.spInnerDeg[src], 0.0f, outerDeg);
            float outerRad = (float) Math.toRadians(outerDeg);
            float innerRad = (float) Math.toRadians(innerDeg);
            float cosOuter = Math.min((float) Math.cos(outerRad), 0.99985f);
            float sinOuter = (float) Math.sin(outerRad);
            float cosInner = Math.min(1.0f, Math.max((float) Math.cos(innerRad), cosOuter + 1.0e-4f));

            float softR = clampFloat(sanitizeNonNeg(staging.spSoftRadius[src]), MIN_SOFT_RADIUS, 32.0f);
            float penExp = clampFloat(sanitizeFinite(staging.spPenumbraExp[src], 1.0f), 0.25f, 8.0f);

            float inten = clampFloat(sanitizeNonNeg(staging.spIntensity[src]), 0.0f, 32.0f);
            float linR = scaleColorChannel(staging.spR[src], inten);
            float linG = scaleColorChannel(staging.spG[src], inten);
            float linB = scaleColorChannel(staging.spB[src], inten);

            float volW = scratch.spotVolGrant[i]
                    ? clampFloat(sanitizeNonNeg(staging.spVolWeight[src]), 0.0f, 8.0f)
                    : 0.0f;
            float signedVolAndShadow = encodeShadowAndVol(volW, scratch.spotShadowGrant[i], staging.spCastShadow[src]);

            writeVec4(out, base, relX, relY, relZ, maxR);
            writeVec4(out, base + 1, dirX, dirY, dirZ, cosOuter);
            writeVec4(out, base + 2, linR, linG, linB, signedVolAndShadow);
            writeVec4(out, base + 3, cosInner, softR, penExp, sinOuter);

            // Tight cone bounding sphere for direct lighting & screen tiles
            float coneOff = spotConeSphereOffset(maxR, cosOuter);
            float coneR = spotConeSphereRadius(maxR, cosOuter, sinOuter) + softR;
            float bsX = relX + dirX * coneOff;
            float bsY = relY + dirY * coneOff;
            float bsZ = relZ + dirZ * coneOff;
            scratch.packedSpBsX[i] = bsX;
            scratch.packedSpBsY[i] = bsY;
            scratch.packedSpBsZ[i] = bsZ;
            scratch.packedSpBsR[i] = coneR;

            minBX = Math.min(minBX, (double) bsX - coneR);
            maxBX = Math.max(maxBX, (double) bsX + coneR);
            minBY = Math.min(minBY, (double) bsY - coneR);
            maxBY = Math.max(maxBY, (double) bsY + coneR);
            minBZ = Math.min(minBZ, (double) bsZ - coneR);
            maxBZ = Math.max(maxBZ, (double) bsZ + coneR);

            // Expanded reflection cone sphere (2.2x reach)
            float rMax = maxR * REFL_SPOT_MULT;
            float rOff = spotConeSphereOffset(rMax, cosOuter);
            float rConeR = spotConeSphereRadius(rMax, cosOuter, sinOuter) + softR;
            double rbsXd = (double) relX + (double) dirX * rOff;
            double rbsYd = (double) relY + (double) dirY * rOff;
            double rbsZd = (double) relZ + (double) dirZ * rOff;
            float rbsX = clampDoubleToFiniteFloat(rbsXd);
            float rbsY = clampDoubleToFiniteFloat(rbsYd);
            float rbsZ = clampDoubleToFiniteFloat(rbsZd);
            scratch.packedSpReflX[i] = rbsX;
            scratch.packedSpReflY[i] = rbsY;
            scratch.packedSpReflZ[i] = rbsZ;
            scratch.packedSpReflR[i] = rConeR;

            rMinBX = Math.min(rMinBX, rbsXd - rConeR);
            rMaxBX = Math.max(rMaxBX, rbsXd + rConeR);
            rMinBY = Math.min(rMinBY, rbsYd - rConeR);
            rMaxBY = Math.max(rMaxBY, rbsYd + rConeR);
            rMinBZ = Math.min(rMinBZ, rbsZd - rConeR);
            rMaxBZ = Math.max(rMaxBZ, rbsZd + rConeR);
        }

        // 6c. Pack Unified Area / Ring / Disc / Rect Lights (ABI v2.0, Slots 320..383)
        for (int i = 0; i < areaCount; i++) {
            int src = scratch.arOrder[i];
            int base = AREA_OFFSET + i * AREA_STRIDE;

            float relX = (float) (staging.arX[src] - camX);
            float relY = (float) (staging.arY[src] - camY);
            float relZ = (float) (staging.arZ[src] - camZ);
            float maxR = clampFloat(sanitizeNonNeg(staging.arMaxRadius[src]), 0.1f, 512.0f);

            float outerOrHalfW = clampFloat(sanitizeNonNeg(staging.arOuterOrHalfW[src]), 0.05f, 32.0f);
            byte shape = staging.arShape[src];
            float shapeParam;
            float shapeExtentR;
            if (shape == LightStagingBuffer.SHAPE_RECT) {
                float halfH = clampFloat(sanitizeNonNeg(staging.arInnerOrHalfH[src]), 0.05f, 32.0f);
                shapeParam = -halfH; // < 0.0 -> Oriented Rect
                shapeExtentR = (float) Math.hypot(outerOrHalfW, halfH);
            } else if (shape == LightStagingBuffer.SHAPE_RING) {
                float innerR = clampFloat(sanitizeNonNeg(staging.arInnerOrHalfH[src]), 0.02f, outerOrHalfW);
                shapeParam = innerR; // > 0.0 -> Hollow Ring / Magic Circle
                shapeExtentR = outerOrHalfW;
            } else {
                shapeParam = 0.0f;   // == 0.0 -> Filled Disc
                shapeExtentR = outerOrHalfW;
            }

            // Sign of a1.w encodes sidedness: > 0 double-sided, < 0 single-sided (+normal hemisphere only)
            float signedOuterOrHalfW = staging.arDoubleSided[src] ? outerOrHalfW : -outerOrHalfW;

            float inten = clampFloat(sanitizeNonNeg(staging.arIntensity[src]), 0.0f, 32.0f);
            float linR = scaleColorChannel(staging.arR[src], inten);
            float linG = scaleColorChannel(staging.arG[src], inten);
            float linB = scaleColorChannel(staging.arB[src], inten);

            float volW = scratch.areaVolGrant[i]
                    ? clampFloat(sanitizeNonNeg(staging.arVolWeight[src]), 0.0f, 8.0f)
                    : 0.0f;
            float signedVolAndShadow = encodeShadowAndVol(volW, scratch.areaShadowGrant[i], staging.arCastShadow[src]);

            writeVec4(out, base, relX, relY, relZ, maxR);
            writeVec4(out, base + 1, staging.arNormX[src], staging.arNormY[src], staging.arNormZ[src], signedOuterOrHalfW);
            writeVec4(out, base + 2, linR, linG, linB, signedVolAndShadow);
            writeVec4(out, base + 3, staging.arTanX[src], staging.arTanY[src], staging.arTanZ[src], shapeParam);

            float directR = maxR + shapeExtentR;
            float reflR = maxR * REFL_AREA_MULT + shapeExtentR;
            scratch.packedArRelX[i] = relX;
            scratch.packedArRelY[i] = relY;
            scratch.packedArRelZ[i] = relZ;
            scratch.packedArDirectR[i] = directR;
            scratch.packedArReflR[i] = reflR;

            minBX = Math.min(minBX, (double) relX - directR);
            maxBX = Math.max(maxBX, (double) relX + directR);
            minBY = Math.min(minBY, (double) relY - directR);
            maxBY = Math.max(maxBY, (double) relY + directR);
            minBZ = Math.min(minBZ, (double) relZ - directR);
            maxBZ = Math.max(maxBZ, (double) relZ + directR);

            rMinBX = Math.min(rMinBX, (double) relX - reflR);
            rMaxBX = Math.max(rMaxBX, (double) relX + reflR);
            rMinBY = Math.min(rMinBY, (double) relY - reflR);
            rMaxBY = Math.max(rMaxBY, (double) relY + reflR);
            rMinBZ = Math.min(rMinBZ, (double) relZ - reflR);
            rMaxBZ = Math.max(rMaxBZ, (double) relZ + reflR);
        }

        // 7. Compute Global Active Bounding Sphere (Slot 244) across all 4 light types
        double bCxD = 0.5 * (minBX + maxBX);
        double bCyD = 0.5 * (minBY + maxBY);
        double bCzD = 0.5 * (minBZ + maxBZ);
        double maxBoundR = 0.0;
        for (int i = 0; i < pointCount; i++) {
            double r = dist3Double(scratch.packedPtRelX[i] - bCxD, scratch.packedPtRelY[i] - bCyD, scratch.packedPtRelZ[i] - bCzD)
                    + scratch.packedPtMaxR[i];
            if (r > maxBoundR) maxBoundR = r;
        }
        for (int i = 0; i < capsuleCount; i++) {
            double rs = dist3Double(scratch.packedCapSX[i] - bCxD, scratch.packedCapSY[i] - bCyD, scratch.packedCapSZ[i] - bCzD)
                    + scratch.packedCapMaxR[i];
            double re = dist3Double(scratch.packedCapEX[i] - bCxD, scratch.packedCapEY[i] - bCyD, scratch.packedCapEZ[i] - bCzD)
                    + scratch.packedCapMaxR[i];
            double r = Math.max(rs, re);
            if (r > maxBoundR) maxBoundR = r;
        }
        for (int i = 0; i < spotCount; i++) {
            double r = dist3Double(scratch.packedSpBsX[i] - bCxD, scratch.packedSpBsY[i] - bCyD, scratch.packedSpBsZ[i] - bCzD)
                    + scratch.packedSpBsR[i];
            if (r > maxBoundR) maxBoundR = r;
        }
        for (int i = 0; i < areaCount; i++) {
            double r = dist3Double(scratch.packedArRelX[i] - bCxD, scratch.packedArRelY[i] - bCyD, scratch.packedArRelZ[i] - bCzD)
                    + scratch.packedArDirectR[i];
            if (r > maxBoundR) maxBoundR = r;
        }
        maxBoundR += 0.25;
        float bRadSq = (float) Math.min(maxBoundR * maxBoundR, (double) Float.MAX_VALUE);
        writeVec4(out, GLOBAL_BOUNDS_OFFSET, clampDoubleToFiniteFloat(bCxD), clampDoubleToFiniteFloat(bCyD), clampDoubleToFiniteFloat(bCzD), bRadSq);

        // 7b. Compute Global Reflection Bounding Sphere (Slot 249, ABI v2.0)
        if (abiV20) {
            double rCxD = 0.5 * (rMinBX + rMaxBX);
            double rCyD = 0.5 * (rMinBY + rMaxBY);
            double rCzD = 0.5 * (rMinBZ + rMaxBZ);
            double maxReflBoundR = 0.0;
            for (int i = 0; i < pointCount; i++) {
                double r = dist3Double(scratch.packedPtRelX[i] - rCxD, scratch.packedPtRelY[i] - rCyD, scratch.packedPtRelZ[i] - rCzD)
                        + (double) scratch.packedPtMaxR[i] * REFL_POINT_MULT;
                if (r > maxReflBoundR) maxReflBoundR = r;
            }
            for (int i = 0; i < capsuleCount; i++) {
                double rr = (double) scratch.packedCapMaxR[i] * REFL_CAPSULE_MULT;
                double rs = dist3Double(scratch.packedCapSX[i] - rCxD, scratch.packedCapSY[i] - rCyD, scratch.packedCapSZ[i] - rCzD) + rr;
                double re = dist3Double(scratch.packedCapEX[i] - rCxD, scratch.packedCapEY[i] - rCyD, scratch.packedCapEZ[i] - rCzD) + rr;
                double r = Math.max(rs, re);
                if (r > maxReflBoundR) maxReflBoundR = r;
            }
            for (int i = 0; i < spotCount; i++) {
                double r = dist3Double(scratch.packedSpReflX[i] - rCxD, scratch.packedSpReflY[i] - rCyD, scratch.packedSpReflZ[i] - rCzD)
                        + scratch.packedSpReflR[i];
                if (r > maxReflBoundR) maxReflBoundR = r;
            }
            for (int i = 0; i < areaCount; i++) {
                double r = dist3Double(scratch.packedArRelX[i] - rCxD, scratch.packedArRelY[i] - rCyD, scratch.packedArRelZ[i] - rCzD)
                        + scratch.packedArReflR[i];
                if (r > maxReflBoundR) maxReflBoundR = r;
            }
            maxReflBoundR += 0.5;
            float rRadSq = (float) Math.min(maxReflBoundR * maxReflBoundR, (double) Float.MAX_VALUE);
            writeVec4(out, REFL_BOUNDS_OFFSET, clampDoubleToFiniteFloat(rCxD), clampDoubleToFiniteFloat(rCyD), clampDoubleToFiniteFloat(rCzD), rRadSq);
        }

        // 8. CPU 8x6 Screen-Space Tile Bitmask Binning (Slots 196..243 + Extended Slots 384..431)
        boolean extTilesWritten = false;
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
                        proj, SLOT_POINT, i, scratch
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

                float segDx = vex - vsx, segDy = vey - vsy, segDz = vez - vsz;
                float segLen = dist3(segDx, segDy, segDz);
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
                            proj, SLOT_CAPSULE, j, scratch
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

            if (abiV20 && (spotCount > 0 || areaCount > 0)) {
                Arrays.fill(scratch.tileSpot, 0);
                Arrays.fill(scratch.tileArea, 0);

                for (int k = 0; k < spotCount; k++) {
                    float rx = scratch.packedSpBsX[k];
                    float ry = scratch.packedSpBsY[k];
                    float rz = scratch.packedSpBsZ[k];
                    float r = scratch.packedSpBsR[k];
                    float vx = mv[0] * rx + mv[4] * ry + mv[8] * rz + mv[12];
                    float vy = mv[1] * rx + mv[5] * ry + mv[9] * rz + mv[13];
                    float vz = mv[2] * rx + mv[6] * ry + mv[10] * rz + mv[14];
                    binViewBoxIntoTiles(
                            vx - r, vx + r, vy - r, vy + r, vz - r, vz + r,
                            proj, SLOT_SPOT, k, scratch
                    );
                }

                for (int m = 0; m < areaCount; m++) {
                    float rx = scratch.packedArRelX[m];
                    float ry = scratch.packedArRelY[m];
                    float rz = scratch.packedArRelZ[m];
                    float r = scratch.packedArDirectR[m];
                    float vx = mv[0] * rx + mv[4] * ry + mv[8] * rz + mv[12];
                    float vy = mv[1] * rx + mv[5] * ry + mv[9] * rz + mv[13];
                    float vz = mv[2] * rx + mv[6] * ry + mv[10] * rz + mv[14];
                    binViewBoxIntoTiles(
                            vx - r, vx + r, vy - r, vy + r, vz - r, vz + r,
                            proj, SLOT_AREA, m, scratch
                    );
                }

                for (int t = 0; t < TILE_GRID_COUNT; t++) {
                    writeVec4(
                            out,
                            EXT_TILE_MASK_OFFSET + t,
                            (float) scratch.tileSpot[t],
                            (float) scratch.tileArea[t],
                            0.0f,
                            0.0f
                    );
                }
                extTilesWritten = true;
            }
        }

        // 8b. CPU 6x6 World-XZ Coarse Grid Binning for Water/Glass Reflections (ABI v2.0, Slots 432..503)
        if (doXzGrid) {
            double maxXzExtent = Math.max(
                    Math.max(Math.abs(rMinBX), Math.abs(rMaxBX)),
                    Math.max(Math.abs(rMinBZ), Math.abs(rMaxBZ))
            );
            float halfExtent = (float) Math.max(48.0, Math.min(192.0, Double.isFinite(maxXzExtent) ? (maxXzExtent + 2.0) : 192.0));
            float cellSize = halfExtent / (XZ_GRID_DIM * 0.5f); // halfExtent / 3.0f -> 16..64 blocks/cell
            float invCellSize = 1.0f / cellSize;
            float gridOriginRelX = -halfExtent;
            float gridOriginRelZ = -halfExtent;

            Arrays.fill(scratch.xzPtLo, 0);
            Arrays.fill(scratch.xzPtHi, 0);
            Arrays.fill(scratch.xzCapLo, 0);
            Arrays.fill(scratch.xzCapHi, 0);
            Arrays.fill(scratch.xzSpot, 0);
            Arrays.fill(scratch.xzArea, 0);

            for (int i = 0; i < pointCount; i++) {
                float rx = scratch.packedPtRelX[i];
                float rz = scratch.packedPtRelZ[i];
                float rr = scratch.packedPtMaxR[i] * REFL_POINT_MULT;
                binXzBoxIntoGrid(rx - rr, rx + rr, rz - rr, rz + rr, gridOriginRelX, gridOriginRelZ, invCellSize, SLOT_POINT, i, scratch);
            }
            for (int j = 0; j < capsuleCount; j++) {
                float sx = scratch.packedCapSX[j];
                float sz = scratch.packedCapSZ[j];
                float ex = scratch.packedCapEX[j];
                float ez = scratch.packedCapEZ[j];
                float rr = scratch.packedCapMaxR[j] * REFL_CAPSULE_MULT;
                float dx = ex - sx;
                float dz = ez - sz;
                float segXzLen = (float) Math.hypot(dx, dz);
                int subDivs = clampInt((int) Math.ceil(segXzLen / Math.max(cellSize, 1.0f)), 1, 8);
                for (int s = 0; s < subDivs; s++) {
                    float t0 = (float) s / (float) subDivs;
                    float t1 = (float) (s + 1) / (float) subDivs;
                    float ax = sx + dx * t0, az = sz + dz * t0;
                    float bx = sx + dx * t1, bz = sz + dz * t1;
                    binXzBoxIntoGrid(
                            Math.min(ax, bx) - rr, Math.max(ax, bx) + rr,
                            Math.min(az, bz) - rr, Math.max(az, bz) + rr,
                            gridOriginRelX, gridOriginRelZ, invCellSize, SLOT_CAPSULE, j, scratch
                    );
                }
            }
            for (int k = 0; k < spotCount; k++) {
                float rx = scratch.packedSpReflX[k];
                float rz = scratch.packedSpReflZ[k];
                float rr = scratch.packedSpReflR[k];
                binXzBoxIntoGrid(rx - rr, rx + rr, rz - rr, rz + rr, gridOriginRelX, gridOriginRelZ, invCellSize, SLOT_SPOT, k, scratch);
            }
            for (int m = 0; m < areaCount; m++) {
                float rx = scratch.packedArRelX[m];
                float rz = scratch.packedArRelZ[m];
                float rr = scratch.packedArReflR[m];
                binXzBoxIntoGrid(rx - rr, rx + rr, rz - rr, rz + rr, gridOriginRelX, gridOriginRelZ, invCellSize, SLOT_AREA, m, scratch);
            }

            writeVec4(out, XZ_GRID_META_OFFSET, gridOriginRelX, gridOriginRelZ, invCellSize, (float) XZ_GRID_DIM);
            for (int cell = 0; cell < XZ_GRID_CELL_COUNT; cell++) {
                int slotBase = XZ_GRID_OFFSET + cell * XZ_GRID_STRIDE;
                writeVec4(
                        out, slotBase,
                        (float) scratch.xzPtLo[cell],
                        (float) scratch.xzPtHi[cell],
                        (float) scratch.xzCapLo[cell],
                        (float) scratch.xzCapHi[cell]
                );
                writeVec4(
                        out, slotBase + 1,
                        (float) scratch.xzSpot[cell],
                        (float) scratch.xzArea[cell],
                        0.0f,
                        0.0f
                );
            }
        }

        // 9. Write Metadata Slots 195, 245, 246, and ABI v2.0 Header 2 (Slot 247)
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
        if (abiV20 && (spotCount > 0 || areaCount > 0)) {
            featureFlags |= FEATURE_SPOT_AREA_LIGHTS;
        }
        if (doXzGrid) {
            featureFlags |= FEATURE_XZ_COARSE_GRID;
        }
        if (extTilesWritten) {
            featureFlags |= FEATURE_EXTENDED_TILE_MASKS;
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

        if (abiV20) {
            writeVec4(out, HEADER2_OFFSET, ABI_V20_MARKER, (float) spotCount, (float) areaCount, 0.0f);
        }

        return new PackResult(pointCount, capsuleCount, shadowUsed, volUsed, spotCount, areaCount);
    }

    private static float encodeShadowAndVol(float volW, boolean shadowGranted, boolean wantsShadow) {
        float encodedVol = volW + SIGN_EPSILON;
        if (shadowGranted) {
            return encodedVol;
        }
        if (wantsShadow) {
            return -encodedVol;
        }
        return -(encodedVol + NO_SHADOW_ENCODING_OFFSET);
    }

    private static float spotConeSphereOffset(float maxR, float cosOuter) {
        if (cosOuter >= COS_45) {
            return maxR / (2.0f * cosOuter);
        }
        if (cosOuter > 0.0f) {
            return maxR * cosOuter;
        }
        return 0.0f;
    }

    private static float spotConeSphereRadius(float maxR, float cosOuter, float sinOuter) {
        if (cosOuter >= COS_45) {
            return maxR / (2.0f * cosOuter);
        }
        if (cosOuter > 0.0f) {
            return maxR * sinOuter;
        }
        return maxR;
    }

    private static float computeAreaShapeRadius(byte shape, float outerOrHalfW, float innerOrHalfH) {
        float w = clampFloat(sanitizeNonNeg(outerOrHalfW), 0.05f, 32.0f);
        if (shape == LightStagingBuffer.SHAPE_RECT) {
            float h = clampFloat(sanitizeNonNeg(innerOrHalfH), 0.05f, 32.0f);
            return (float) Math.hypot(w, h);
        }
        return w;
    }

    private static void binXzBoxIntoGrid(
            float minX, float maxX, float minZ, float maxZ,
            float originX, float originZ, float invCellSize,
            byte slotType, int lightIdx, PackScratch scratch
    ) {
        float fx0 = (minX - originX) * invCellSize;
        float fx1 = (maxX - originX) * invCellSize;
        float fz0 = (minZ - originZ) * invCellSize;
        float fz1 = (maxZ - originZ) * invCellSize;
        if (!Float.isFinite(fx0) || !Float.isFinite(fx1) || !Float.isFinite(fz0) || !Float.isFinite(fz1)
                || fx1 < 0.0f || fx0 >= XZ_GRID_DIM || fz1 < 0.0f || fz0 >= XZ_GRID_DIM) {
            return;
        }
        int gx0 = clampInt((int) Math.floor(fx0), 0, XZ_GRID_DIM - 1);
        int gx1 = clampInt((int) Math.floor(fx1), 0, XZ_GRID_DIM - 1);
        int gz0 = clampInt((int) Math.floor(fz0), 0, XZ_GRID_DIM - 1);
        int gz1 = clampInt((int) Math.floor(fz1), 0, XZ_GRID_DIM - 1);

        if (slotType == SLOT_POINT) {
            if (lightIdx < 24) {
                int bit = 1 << lightIdx;
                for (int gz = gz0; gz <= gz1; gz++) {
                    int row = gz * XZ_GRID_DIM;
                    for (int gx = gx0; gx <= gx1; gx++) scratch.xzPtLo[row + gx] |= bit;
                }
            } else {
                int bit = 1 << (lightIdx - 24);
                for (int gz = gz0; gz <= gz1; gz++) {
                    int row = gz * XZ_GRID_DIM;
                    for (int gx = gx0; gx <= gx1; gx++) scratch.xzPtHi[row + gx] |= bit;
                }
            }
        } else if (slotType == SLOT_CAPSULE) {
            if (lightIdx < 16) {
                int bit = 1 << lightIdx;
                for (int gz = gz0; gz <= gz1; gz++) {
                    int row = gz * XZ_GRID_DIM;
                    for (int gx = gx0; gx <= gx1; gx++) scratch.xzCapLo[row + gx] |= bit;
                }
            } else {
                int bit = 1 << (lightIdx - 16);
                for (int gz = gz0; gz <= gz1; gz++) {
                    int row = gz * XZ_GRID_DIM;
                    for (int gx = gx0; gx <= gx1; gx++) scratch.xzCapHi[row + gx] |= bit;
                }
            }
        } else if (slotType == SLOT_SPOT) {
            int bit = 1 << lightIdx;
            for (int gz = gz0; gz <= gz1; gz++) {
                int row = gz * XZ_GRID_DIM;
                for (int gx = gx0; gx <= gx1; gx++) scratch.xzSpot[row + gx] |= bit;
            }
        } else {
            int bit = 1 << lightIdx;
            for (int gz = gz0; gz <= gz1; gz++) {
                int row = gz * XZ_GRID_DIM;
                for (int gx = gx0; gx <= gx1; gx++) scratch.xzArea[row + gx] |= bit;
            }
        }
    }

    /**
     * Conservatively projects a view-space AABB (clamped to {@code z <= NEAR_CLIP_Z}) onto the
     * canonical {@code 8 x 6} bottom-up UV tile grid and ORs the light's bit into all covered tiles.
     */
    private static void binViewBoxIntoTiles(
            float minX, float maxX, float minY, float maxY, float minZ, float maxZ,
            float[] proj, byte slotType, int lightIdx, PackScratch scratch
    ) {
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
            if (!Float.isFinite(uvX) || !Float.isFinite(uvY)) {
                coverAll = true;
                break;
            }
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

        if (slotType == SLOT_POINT) {
            if (lightIdx < 24) {
                int bit = 1 << lightIdx;
                for (int ty = ty0; ty <= ty1; ty++) {
                    int rowBase = ty * TILE_GRID_COLS;
                    for (int tx = tx0; tx <= tx1; tx++) scratch.tilePtLo[rowBase + tx] |= bit;
                }
            } else {
                int bit = 1 << (lightIdx - 24);
                for (int ty = ty0; ty <= ty1; ty++) {
                    int rowBase = ty * TILE_GRID_COLS;
                    for (int tx = tx0; tx <= tx1; tx++) scratch.tilePtHi[rowBase + tx] |= bit;
                }
            }
        } else if (slotType == SLOT_CAPSULE) {
            if (lightIdx < 16) {
                int bit = 1 << lightIdx;
                for (int ty = ty0; ty <= ty1; ty++) {
                    int rowBase = ty * TILE_GRID_COLS;
                    for (int tx = tx0; tx <= tx1; tx++) scratch.tileCapLo[rowBase + tx] |= bit;
                }
            } else {
                int bit = 1 << (lightIdx - 16);
                for (int ty = ty0; ty <= ty1; ty++) {
                    int rowBase = ty * TILE_GRID_COLS;
                    for (int tx = tx0; tx <= tx1; tx++) scratch.tileCapHi[rowBase + tx] |= bit;
                }
            }
        } else if (slotType == SLOT_SPOT) {
            int bit = 1 << lightIdx;
            for (int ty = ty0; ty <= ty1; ty++) {
                int rowBase = ty * TILE_GRID_COLS;
                for (int tx = tx0; tx <= tx1; tx++) scratch.tileSpot[rowBase + tx] |= bit;
            }
        } else {
            int bit = 1 << lightIdx;
            for (int ty = ty0; ty <= ty1; ty++) {
                int rowBase = ty * TILE_GRID_COLS;
                for (int tx = tx0; tx <= tx1; tx++) scratch.tileArea[rowBase + tx] |= bit;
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

    /**
     * Computes a fair, distance-weighted effective priority score preventing cross-mod
     * "priority score wars" while keeping strict monotonic ordering at equal distance.
     *
     * <p>Scores up to {@link LightPriority#MAX_PUBLIC_PRIORITY} ({@code 1000.0}) scale linearly;
     * runaway values above {@code 1000.0} (e.g. {@code 500_000} or {@code Double.MAX_VALUE}) are
     * smoothly compressed into a strictly monotonic bounded asymptote ({@code <= 1500.0}).
     * Lights within {@code max(reachRadius, LightPriority.DEFAULT_FAIR_RANGE)} keep full weight
     * (with gentle proximity tie-breaking), while distant lights far beyond their reach decay
     * steeply so nearby lights from other mods are never starved.
     */
    public static double computeFairPriority(double rawPriority, float distToCam, float reachRadius) {
        double p = sanitizeScore(rawPriority);
        if (p <= 0.0 || !Float.isFinite(distToCam)) {
            return 0.0;
        }
        double normP;
        if (p <= LightPriority.MAX_PUBLIC_PRIORITY) {
            normP = p;
        } else {
            double ex = p - LightPriority.MAX_PUBLIC_PRIORITY;
            double denom = ex + 1000.0;
            double frac = Double.isFinite(denom) ? (ex / denom) : 1.0;
            normP = LightPriority.MAX_PUBLIC_PRIORITY + 500.0 * frac;
        }

        double fairRange = Math.max(sanitizeNonNeg(reachRadius), LightPriority.DEFAULT_FAIR_RANGE);
        double d = Math.max(0.0, (double) distToCam);
        double distWeight;
        if (d <= fairRange) {
            double u = d / fairRange;
            distWeight = 1.0 / (1.0 + 0.18 * u * u);
        } else {
            double excess = (d - fairRange) / fairRange;
            distWeight = 1.0 / (1.18 + 6.0 * excess * excess + 2.0 * excess * excess * excess);
        }
        double result = normP * distWeight;
        return (Double.isFinite(result) && result > 0.0) ? result : 0.0;
    }

    private static float originToSegmentDist(float sx, float sy, float sz, float ex, float ey, float ez) {
        double dx = (double) ex - sx;
        double dy = (double) ey - sy;
        double dz = (double) ez - sz;
        double lenSq = dx * dx + dy * dy + dz * dz;
        if (!Double.isFinite(lenSq) || lenSq <= 1.0e-6) {
            return dist3(sx, sy, sz);
        }
        double t = -((double) sx * dx + (double) sy * dy + (double) sz * dz) / lenSq;
        if (!Double.isFinite(t) || t < 0.0) {
            t = 0.0;
        } else if (t > 1.0) {
            t = 1.0;
        }
        double cx = sx + dx * t;
        double cy = sy + dy * t;
        double cz = sz + dz * t;
        return (float) Math.sqrt(cx * cx + cy * cy + cz * cz);
    }

    private static float dist3(float dx, float dy, float dz) {
        double x = dx;
        double y = dy;
        double z = dz;
        return (float) Math.sqrt(x * x + y * y + z * z);
    }

    private static double dist3Double(double dx, double dy, double dz) {
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static float scaleColorChannel(float channel, float inten) {
        double scaled = (double) sanitizeNonNeg(channel) * (double) inten;
        if (!Double.isFinite(scaled) || scaled <= 0.0) {
            return 0.0f;
        }
        return (float) Math.min(scaled, 64.0);
    }

    private static float clampDoubleToFiniteFloat(double v) {
        if (Double.isNaN(v)) {
            return 0.0f;
        }
        if (v >= Float.MAX_VALUE) {
            return Float.MAX_VALUE;
        }
        if (v <= -Float.MAX_VALUE) {
            return -Float.MAX_VALUE;
        }
        return (float) v;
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
        if (!Float.isFinite(v)) {
            return lo;
        }
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static int clampInt(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
