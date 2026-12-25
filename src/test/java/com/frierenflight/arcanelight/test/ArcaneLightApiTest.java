// Copyright (c) 2026 Aling7788565. All Rights Reserved.
package com.frierenflight.arcanelight.test;

import com.frierenflight.arcanelight.api.ArcaneLightApi;
import com.frierenflight.arcanelight.api.CapsuleLightDesc;
import com.frierenflight.arcanelight.api.LightBufferLayout;
import com.frierenflight.arcanelight.api.LightCollectorSink;
import com.frierenflight.arcanelight.api.LightProvider;
import com.frierenflight.arcanelight.api.LightStagingBuffer;
import com.frierenflight.arcanelight.api.PointLightDesc;
import com.frierenflight.arcanelight.client.VoxelOcclusionScanner;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;

import static com.frierenflight.arcanelight.test.Assertions.*;

public final class ArcaneLightApiTest {

    @UnitTest
    public void testReusableDirectBufferDimensionsAndEmptyHeader() {
        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        assertTrue(buf.isDirect(), "Reusable buffer must be direct native-order");
        assertEquals(4096, buf.capacity(), "ALB ABI v1.0 must be 4,096 bytes");

        LightBufferLayout.PackResult res = LightBufferLayout.pack(
                buf, List.of(), List.of(), 10.0, 64.0, -20.0, 130, LightBufferLayout.PackConfig.DEFAULT
        );
        assertEquals(0, res.packedPointCount(), "Empty point count");
        assertEquals(0, res.packedCapsuleCount(), "Empty capsule count");

        FloatBuffer fb = buf.asFloatBuffer();
        assertEquals(1001.0, fb.get(0), 1e-4, "Magic version must be 1001.0");
        assertEquals(0.0, fb.get(1), 1e-4, "Point count float");
        assertEquals(0.0, fb.get(2), 1e-4, "Capsule count float");
        assertEquals(0.0, fb.get(3), 1e-4, "Global strength zero when empty");
        assertEquals(10.0, fb.get(4), 1e-4, "Default shadow steps");
        assertEquals(2.0, fb.get(7), 1e-4, "frameMod64 = 130 & 63 = 2");
    }

    @UnitTest
    public void testFarWorldCameraRelativePrecision() {
        double camX = 29_000_000.25;
        double camY = 128.5;
        double camZ = -29_000_000.75;

        PointLightDesc pt = new PointLightDesc(
                camX + 4.125, camY - 2.5, camZ + 7.75,
                18.0f, 0.25f, 0.78f, 1.0f, 2.0f,
                0.35f, true, 0.5f, 100.0
        );
        CapsuleLightDesc cap = new CapsuleLightDesc(
                camX + 1.0, camY + 0.5, camZ - 3.0,
                camX + 1.0, camY + 0.5, camZ - 23.0,
                24.0f, 0.4f, 0.8f, 0.2f, 1.0f, 3.0f,
                false, true, 1.2f, 200.0
        );

        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        LightBufferLayout.PackResult res = LightBufferLayout.pack(
                buf, List.of(pt), List.of(cap), camX, camY, camZ, 5, LightBufferLayout.PackConfig.DEFAULT, true
        );
        assertEquals(1, res.packedPointCount(), "1 point packed");
        assertEquals(1, res.packedCapsuleCount(), "1 capsule packed");

        FloatBuffer fb = buf.asFloatBuffer();
        int vMeta = LightBufferLayout.VOXEL_META_OFFSET * 4;
        assertEquals(0.25, fb.get(vMeta), 1e-4, "Far-world voxel camFracX exact");
        assertEquals(0.50, fb.get(vMeta + 1), 1e-4, "Far-world voxel camFracY exact");
        assertEquals(0.25, fb.get(vMeta + 2), 1e-4, "Far-world voxel camFracZ exact (-29000000.75 - (-29000001) = 0.25)");
        assertEquals(1.0, fb.get(vMeta + 3), 1e-4, "Voxel grid active flag set");
        int ptBase = LightBufferLayout.POINT_OFFSET * 4;
        assertEquals(4.125, fb.get(ptBase), 1e-3, "Far-world point relX exact");
        assertEquals(-2.5, fb.get(ptBase + 1), 1e-3, "Far-world point relY exact");
        assertEquals(7.75, fb.get(ptBase + 2), 1e-3, "Far-world point relZ exact");

        int capBase = LightBufferLayout.CAPSULE_OFFSET * 4;
        assertEquals(1.0, fb.get(capBase), 1e-3, "Far-world capsule start relX");
        assertEquals(-3.0, fb.get(capBase + 2), 1e-3, "Far-world capsule start relZ");
        assertEquals(-23.0, fb.get(capBase + 6), 1e-3, "Far-world capsule end relZ");
    }

    @UnitTest
    public void testPrioritySortingAndRuntimeCaps() {
        List<PointLightDesc> pts = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            pts.add(new PointLightDesc(i, 0, 0, 12.0f, 1, 1, 1, 1.0f, 0.3f, false, 0.0f, i * 10.0));
        }
        List<CapsuleLightDesc> caps = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            caps.add(new CapsuleLightDesc(i, 0, 0, i, 5, 0, 16.0f, 0.3f, 1, 0.5f, 0.2f, 1.0f, false, false, 0.0f, i * 15.0));
        }

        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        LightBufferLayout.PackResult defRes = LightBufferLayout.pack(
                buf, pts, caps, 0, 0, 0, 1, LightBufferLayout.PackConfig.DEFAULT
        );
        assertEquals(16, defRes.packedPointCount(), "Default point cap 16");
        assertEquals(8, defRes.packedCapsuleCount(), "Default capsule cap 8");
        FloatBuffer fb = buf.asFloatBuffer();
        assertEquals(59.0, fb.get(LightBufferLayout.POINT_OFFSET * 4), 1e-3, "Highest-priority point sorted first");
        assertEquals(39.0, fb.get(LightBufferLayout.CAPSULE_OFFSET * 4), 1e-3, "Highest-priority capsule sorted first");

        LightBufferLayout.PackConfig maxCfg = new LightBufferLayout.PackConfig(48, 32, 8, 16, 10, 1.0f, 1.0f, 1.0f);
        LightBufferLayout.PackResult abiRes = LightBufferLayout.pack(buf, pts, caps, 0, 0, 0, 2, maxCfg);
        assertEquals(48, abiRes.packedPointCount(), "ABI max 48 points");
        assertEquals(32, abiRes.packedCapsuleCount(), "ABI max 32 capsules");
    }

    @UnitTest
    public void testMixedPointCapsuleShadowAndVolumetricBudgets() {
        List<PointLightDesc> pts = List.of(
                new PointLightDesc(1, 0, 0, 12, 1, 1, 1, 1, 0.5f, true, 0.8f, 90.0),   // rank 2 -> shadow + vol
                new PointLightDesc(2, 0, 0, 12, 1, 1, 1, 1, 0.5f, true, 0.8f, 50.0),   // rank 5 -> neither
                new PointLightDesc(3, 0, 0, 12, 1, 1, 1, 1, 0.5f, true, 0.8f, 10.0)    // rank 6 -> neither
        );
        List<CapsuleLightDesc> caps = List.of(
                new CapsuleLightDesc(0, 0, 0, 0, 10, 0, 20, 0.4f, 1, 1, 1, 1, false, true, 1.0f, 100.0), // rank 1 -> shadow + vol
                new CapsuleLightDesc(1, 0, 0, 1, 10, 0, 20, 0.4f, 1, 1, 1, 1, false, true, 1.0f, 80.0),  // rank 3 -> shadow + vol
                new CapsuleLightDesc(2, 0, 0, 2, 10, 0, 20, 0.4f, 1, 1, 1, 1, false, true, 1.0f, 60.0)   // rank 4 -> NO shadow, YES vol
        );

        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        LightBufferLayout.PackConfig cfg = new LightBufferLayout.PackConfig(16, 8, 3, 4, 8, 1.0f, 1.0f, 1.0f);
        LightBufferLayout.PackResult res = LightBufferLayout.pack(buf, pts, caps, 0, 0, 0, 1, cfg);
        assertEquals(3, res.shadowCasterCount(), "Shadow budget strictly capped at 3");
        assertEquals(4, res.volumetricLightCount(), "Volumetric budget strictly capped at 4");

        FloatBuffer fb = buf.asFloatBuffer();
        // Point 0 (rank 2): positive softRadius (shadow ON); Point 1 (rank 5): negative softRadius (shadow OFF)
        assertTrue(fb.get((LightBufferLayout.POINT_OFFSET + 1) * 4 + 3) > 0.0f, "Top point granted shadow");
        assertTrue(fb.get((LightBufferLayout.POINT_OFFSET + 3) * 4 + 3) < 0.0f, "Lower point denied shadow");

        // Capsule 0 & 1 (ranks 1, 3): positive vol+shadow; Capsule 2 (rank 4): negative vol+shadow (shadow OFF, vol ON -> ~ -1.001)
        float c0w = fb.get((LightBufferLayout.CAPSULE_OFFSET + 2) * 4 + 3);
        float c1w = fb.get((LightBufferLayout.CAPSULE_OFFSET + 5) * 4 + 3);
        float c2w = fb.get((LightBufferLayout.CAPSULE_OFFSET + 8) * 4 + 3);
        assertTrue(c0w > 1.0f, "Capsule 0 shadow ON + volumetric ON");
        assertTrue(c1w > 1.0f, "Capsule 1 shadow ON + volumetric ON");
        assertTrue(c2w < -0.9f, "Capsule 2 shadow OFF (negative) but volumetric preserved (|w| ~ 1.001)");
    }

    @UnitTest
    public void testVoidBlackNegativeCoreRadiusAndZeroSignDisambiguation() {
        CapsuleLightDesc voidBeam = new CapsuleLightDesc(
                0, 0, 0, 0, 0, 15, 22.0f, 0.65f, 0.5f, 0.1f, 0.9f, 2.0f,
                true, true, 0.0f, 500.0
        );
        CapsuleLightDesc nonShadowZeroVol = new CapsuleLightDesc(
                0, 2, 0, 0, 2, 15, 16.0f, 0.45f, 0.2f, 0.8f, 1.0f, 1.5f,
                false, false, 0.0f, 100.0
        );

        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        LightBufferLayout.pack(buf, List.of(), List.of(voidBeam, nonShadowZeroVol), 0, 0, 0, 1, LightBufferLayout.PackConfig.DEFAULT);
        FloatBuffer fb = buf.asFloatBuffer();

        float voidCore = fb.get((LightBufferLayout.CAPSULE_OFFSET + 1) * 4 + 3);
        float voidVolShadow = fb.get((LightBufferLayout.CAPSULE_OFFSET + 2) * 4 + 3);
        assertEquals(-0.65, voidCore, 1e-4, "Void Black capsule must encode negative coreRadius");
        assertTrue(voidVolShadow > 0.0f && voidVolShadow < 0.01f, "Zero-vol shadow caster must encode +SIGN_EPSILON");

        float normCore = fb.get((LightBufferLayout.CAPSULE_OFFSET + 4) * 4 + 3);
        float normVolShadow = fb.get((LightBufferLayout.CAPSULE_OFFSET + 5) * 4 + 3);
        assertEquals(0.45, normCore, 1e-4, "Standard capsule must encode positive coreRadius");
        assertTrue(normVolShadow < -64.0f && normVolShadow > -64.01f,
                "Zero-vol castShadow=false must encode -(SIGN_EPSILON + 64.0), got " + normVolShadow);
    }

    @UnitTest
    public void testNaNAndInfinitySanitization() {
        PointLightDesc badPt = new PointLightDesc(Double.NaN, 0, 0, 10, 1, 1, 1, 1, 0.2f, false, 0, 10);
        PointLightDesc infRad = new PointLightDesc(0, 0, 0, Float.POSITIVE_INFINITY, 1, 1, 1, 1, 0.2f, false, 0, 10);
        assertFalse(badPt.isActive(), "NaN coord point inactive");
        assertFalse(infRad.isActive(), "Infinite radius point inactive");

        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        LightBufferLayout.PackResult resBadCam = LightBufferLayout.pack(
                buf, List.of(new PointLightDesc(0, 0, 0, 10, 1, 1, 1, 1, 0.2f, false, 0, 10)),
                List.of(), Double.NaN, 0, 0, 1, LightBufferLayout.PackConfig.DEFAULT
        );
        assertEquals(0, resBadCam.packedPointCount(), "Non-finite camera safely packs empty");
    }

    @UnitTest
    public void testProviderRegistryAndFaultIsolation() {
        ArcaneLightApi.clearProviders();
        try {
            LightProvider crashing = (cx, cy, cz, pt, sink) -> {
                throw new RuntimeException("simulated third-party provider fault");
            };
            LightProvider healthy = (cx, cy, cz, pt, sink) ->
                    sink.addPoint(new PointLightDesc(1, 2, 3, 10, 0.2f, 0.8f, 1.0f, 2.0f, 0.3f, false, 0, 50));

            ArcaneLightApi.registerProvider(crashing);
            ArcaneLightApi.registerProvider(healthy);
            assertEquals(2, ArcaneLightApi.providerCount(), "2 providers registered");

            List<PointLightDesc> collected = new ArrayList<>();
            ArcaneLightApi.collectAll(0, 0, 0, 0.5f, new LightCollectorSink() {
                @Override public void addPoint(PointLightDesc light) { collected.add(light); }
                @Override public void addCapsule(CapsuleLightDesc light) {}
            });
            assertEquals(1, collected.size(), "Healthy provider collected despite sibling exception");

            ArcaneLightApi.unregisterProvider(crashing);
            assertEquals(1, ArcaneLightApi.providerCount(), "Unregister removes single provider");
        } finally {
            ArcaneLightApi.clearProviders();
        }
    }

    @UnitTest
    public void testStatusSourceAndUploadStage() {
        ArcaneLightApi.bindStatusSource(new ArcaneLightApi.StatusSource() {
            @Override public boolean isTerrainLightingActive() { return true; }
            @Override public boolean isVolumetricScatterActive() { return false; }
            @Override public LightBufferLayout.UploadStage getActiveUploadStage() {
                return LightBufferLayout.UploadStage.AFTER_SKY;
            }
        });
        try {
            assertTrue(ArcaneLightApi.isTerrainLightingActive(), "Terrain active true");
            assertFalse(ArcaneLightApi.isVolumetricScatterActive(), "Volumetric active false");
            assertEquals(LightBufferLayout.UploadStage.AFTER_SKY, ArcaneLightApi.getActiveUploadStage(), "Stage AFTER_SKY");
        } finally {
            ArcaneLightApi.bindStatusSource(null);
        }
    }

    @UnitTest
    public void testReusableScratchHygieneAndNanPrioritySafety() {
        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        List<PointLightDesc> frame1 = List.of(
                new PointLightDesc(1, 0, 0, 14f, 1f, 1f, 1f, 1f, 0.5f, true, 0.9f, Double.NaN),
                new PointLightDesc(2, 0, 0, 14f, 1f, 1f, 1f, 1f, 0.5f, true, 0.9f, 75.0)
        );
        LightBufferLayout.PackResult r1 = LightBufferLayout.pack(
                buf, frame1, List.of(), 0, 0, 0, 1, LightBufferLayout.PackConfig.DEFAULT, true);
        assertEquals(2, r1.packedPointCount(), "Frame 1 packs 2 points with NaN priority safely");

        List<PointLightDesc> frame2 = List.of(
                new PointLightDesc(8, 0, 0, 12f, 0.3f, 0.7f, 1.0f, 1.5f, 0.4f, false, 0.0f, 12.0)
        );
        LightBufferLayout.PackResult r2 = LightBufferLayout.pack(
                buf, frame2, List.of(), 0, 0, 0, 2, LightBufferLayout.PackConfig.DEFAULT, false);
        assertEquals(1, r2.packedPointCount(), "Frame 2 packs 1 point cleanly");
        assertEquals(0, r2.shadowCasterCount(), "No stale shadow grants leaked from frame 1");
        FloatBuffer fb = buf.asFloatBuffer();
        assertEquals(8.0, fb.get(LightBufferLayout.POINT_OFFSET * 4), 1e-4, "Frame 2 point 0 relX");
        assertTrue(fb.get((LightBufferLayout.POINT_OFFSET + 1) * 4 + 3) < 0.0f, "Frame 2 point 0 shadow denied");
        assertEquals(0.0, fb.get(LightBufferLayout.VOXEL_META_OFFSET * 4 + 3), 1e-5, "Voxel flag reset to 0");
    }

    @UnitTest
    public void testZeroGcLightStagingBufferPrimitiveGrowthAndFiltering() {
        LightStagingBuffer staging = new LightStagingBuffer(16, 8);
        // Push 160 valid primitive lights + invalid NaN/zero lights to force growth & inline validation
        for (int i = 0; i < 160; i++) {
            staging.addPoint(i, 1.0, -5.0, 12.0f, 1.0f, 0.5f, 0.2f, 2.0f, 0.3f, i < 4, 0.5f, i);
        }
        staging.addPoint(Double.NaN, 0, 0, 10, 1, 1, 1, 1, 0.2f, false, 0, 999);
        staging.addPoint(0, 0, 0, 0.01f, 1, 1, 1, 1, 0.2f, false, 0, 999);
        staging.addCapsule(0, 0, 0, 0, 10, 0, 18.0f, 0.5f, 0.2f, 0.8f, 1.0f, 3.0f, true, true, 1.0f, 500.0);
        staging.addCapsule(new CapsuleLightDesc(1, 0, 0, 1, 8, 0, 14.0f, 0.4f, 1, 1, 1, 1.5f, false, false, 0.5f, 100.0));

        assertEquals(160, staging.pointCount(), "Staging accepted 160 valid primitive points and rejected invalid ones");
        assertEquals(2, staging.capsuleCount(), "Staging accepted both primitive and legacy record capsules");

        staging.clear();
        assertTrue(staging.isEmpty(), "Staging resets cleanly without reallocating");
        assertEquals(0, staging.pointCount(), "Cleared point count");
        assertEquals(0, staging.capsuleCount(), "Cleared capsule count");
    }

    @UnitTest
    public void testAbiV12ScreenTileCullingGlobalBoundsAndPointVolWeights() {
        // Standard OpenGL 90-degree vertical FOV, 16:9 aspect perspective matrix (column-major)
        float aspect = 16.0f / 9.0f;
        float near = 0.05f;
        float far = 256.0f;
        float f = 1.0f; // 1 / tan(45 deg)
        float[] proj = new float[16];
        proj[0] = f / aspect;
        proj[5] = f;
        proj[10] = (far + near) / (near - far);
        proj[11] = -1.0f;
        proj[14] = (2.0f * far * near) / (near - far);

        // Identity modelView (camera at origin looking down -Z)
        float[] mv = new float[16];
        mv[0] = 1.0f; mv[5] = 1.0f; mv[10] = 1.0f; mv[15] = 1.0f;

        LightStagingBuffer st = new LightStagingBuffer();
        // Pt 0 (highest priority): small light directly centered in front at z = -15, r = 2
        st.addPoint(0.0, 0.0, -15.0, 2.0f, 1.0f, 0.9f, 0.8f, 2.0f, 0.3f, true, 0.9f, 500.0);
        // Pt 1: small light in far upper-right corner at (+22, +12, -15), r = 1.5 -> ndc (+0.825, +0.80) -> uv (0.91, 0.90) -> tile (7, 5)
        st.addPoint(22.0, 12.0, -15.0, 1.5f, 0.2f, 0.8f, 1.0f, 2.0f, 0.3f, false, 0.6f, 400.0);
        // Pt 2: strictly behind camera but within water reflection range (z = +4, r = 3 -> 4 <= 7.2)
        st.addPoint(0.0, 0.0, 4.0, 3.0f, 1.0f, 0.2f, 0.2f, 2.0f, 0.3f, false, 0.0f, 300.0);
        // Pt 3: far behind camera (z = +20, r = 3 -> 20 > 7.2) -> culled completely on CPU!
        st.addPoint(0.0, 0.0, 20.0, 3.0f, 1.0f, 1.0f, 1.0f, 2.0f, 0.3f, false, 0.0f, 250.0);
        // Cap 0: beam along bottom-left to center
        st.addCapsule(-12.0, -7.0, -15.0, -2.0, -2.0, -15.0, 2.0f, 0.4f, 0.3f, 0.7f, 1.0f, 3.0f, false, true, 1.1f, 450.0);

        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        FloatBuffer fb = buf.asFloatBuffer();
        LightBufferLayout.FramePackContext ctx = new LightBufferLayout.FramePackContext();
        ctx.resetForFrame(
                0.0, 0.0, 0.0, 12,
                LightBufferLayout.VOXEL_MODE_TOROIDAL_Y8_64, 17, 29, 53,
                true, 1.0f / 1920.0f, 1.0f / 1080.0f, mv, proj
        );
        LightBufferLayout.PackResult res = LightBufferLayout.packSoA(fb, st, LightBufferLayout.PackConfig.DEFAULT, ctx);

        assertEquals(3, res.packedPointCount(), "Far behind-camera point culled on CPU; 3 points remain");
        assertEquals(1, res.packedCapsuleCount(), "1 capsule packed");

        // Verify Slot 194 & 195 ABI v1.2 metadata
        int m0 = LightBufferLayout.VOXEL_META_OFFSET * 4;
        assertEquals(2.0, fb.get(m0 + 3), 1e-4, "Voxel mode == 2.0 (Toroidal 8-Y-bit-packed)");
        int m1 = LightBufferLayout.VOXEL_META1_OFFSET * 4;
        assertEquals(17.0, fb.get(m1), 1e-4, "Toroidal originModX");
        assertEquals(29.0, fb.get(m1 + 1), 1e-4, "Toroidal originModY");
        assertEquals(53.0, fb.get(m1 + 2), 1e-4, "Toroidal originModZ");
        int flags = (int) (fb.get(m1 + 3) + 0.5f);
        assertEquals(7, flags, "Feature flags = TILE_CULLING | SECONDARY_VOXEL_TIER | GLOBAL_BOUNDS");

        // Center tile (tx=4, ty=3): must contain Pt 0 (bit 0), NOT Pt 1 (bit 1), NOT behind-camera Pt 2 (bit 2)
        int centerTile = (LightBufferLayout.TILE_MASK_OFFSET + 3 * 8 + 4) * 4;
        int centerPtMask = (int) fb.get(centerTile);
        assertTrue((centerPtMask & 1) != 0, "Center tile includes centered Point 0");
        assertTrue((centerPtMask & 2) == 0, "Center tile excludes far upper-right Point 1");
        assertTrue((centerPtMask & 4) == 0, "Center tile excludes behind-camera Point 2");

        // Top-left corner tile (tx=0, ty=5): should have 0 lights!
        int topLeftTile = (LightBufferLayout.TILE_MASK_OFFSET + 5 * 8 + 0) * 4;
        assertEquals(0.0, fb.get(topLeftTile), 1e-5, "Empty top-left corner has 0 point mask");
        assertEquals(0.0, fb.get(topLeftTile + 2), 1e-5, "Empty top-left corner has 0 capsule mask");

        // Top-right tile (tx=7, ty=5): should include Pt 1 (bit 1)
        int topRightTile = (LightBufferLayout.TILE_MASK_OFFSET + 5 * 8 + 7) * 4;
        assertTrue((((int) fb.get(topRightTile)) & 2) != 0, "Top-right tile includes upper-right Point 1");

        // Bottom-left tile (tx=1, ty=1): should include Capsule 0 (bit 0)
        int botLeftTile = (LightBufferLayout.TILE_MASK_OFFSET + 1 * 8 + 1) * 4;
        assertTrue((((int) fb.get(botLeftTile + 2)) & 1) != 0, "Bottom-left tile includes Capsule 0");

        // Global bounds (Slot 244) must enclose Pt 0 at (0, 0, -15) + radius 2
        int gb = LightBufferLayout.GLOBAL_BOUNDS_OFFSET * 4;
        float bx = fb.get(gb), by = fb.get(gb + 1), bz = fb.get(gb + 2), brSq = fb.get(gb + 3);
        float dx = 0.0f - bx, dy = 0.0f - by, dz = -15.0f - bz;
        assertTrue(dx * dx + dy * dy + dz * dz < brSq, "Global bounding sphere encloses Point 0");

        // Top-4 Point Volumetric Weights (Slot 246)
        int pv = LightBufferLayout.POINT_VOL_WEIGHTS_OFFSET * 4;
        assertEquals(0.9, fb.get(pv), 1e-4, "Point 0 volumetric weight stored in Slot 246.x");
        assertEquals(0.6, fb.get(pv + 1), 1e-4, "Point 1 volumetric weight stored in Slot 246.y");

        // Near-plane camera-enclosing light must conservatively cover ALL 48 tiles
        st.clear();
        st.addPoint(0.0, 0.0, -0.5, 6.0f, 1.0f, 1.0f, 1.0f, 2.0f, 0.5f, false, 0.0f, 100.0);
        LightBufferLayout.packSoA(fb, st, LightBufferLayout.PackConfig.DEFAULT, ctx);
        for (int t = 0; t < LightBufferLayout.TILE_GRID_COUNT; t++) {
            int mask = (int) fb.get((LightBufferLayout.TILE_MASK_OFFSET + t) * 4);
            assertTrue((mask & 1) != 0, "Near-plane enclosing light must cover tile " + t);
        }

        // Half-float fallback simulation: allowTileCulling=false must clear bit 0 in featureFlags
        ctx.allowTileCulling = false;
        LightBufferLayout.packSoA(fb, st, LightBufferLayout.PackConfig.DEFAULT, ctx);
        int fallbackFlags = (int) (fb.get(LightBufferLayout.VOXEL_META1_OFFSET * 4 + 3) + 0.5f);
        assertEquals(0, fallbackFlags & LightBufferLayout.FEATURE_TILE_CULLING, "Tile culling disabled on half-float fallback");
    }

    @UnitTest
    public void testExact24BitFloatMaskGlsl120And130Parity() {
        int[] testMasks = {
                0, 1, 2, 0x555555, 0xAAAAAA, 0x7FFFFF, 0x800000, 0xFFFFFE, 0xFFFFFF
        };
        for (int mask : testMasks) {
            float fMask = (float) mask; // Exact IEEE-754 float32 for all 0..(2^24 - 1)
            assertEquals(mask, (int) fMask, "GLSL 130+ int(maskVal) exact without +0.5 rounding hazard");
            for (int bit = 0; bit < 24; bit++) {
                boolean expected = (mask & (1 << bit)) != 0;
                // Simulate GLSL 120 exact float path: shifted = floor(maskVal / exp2(bit)); (shifted - 2*floor(shifted*0.5)) > 0.5
                float p = (float) (1 << bit);
                float shifted = (float) Math.floor(fMask / p);
                boolean glsl120 = (shifted - 2.0f * (float) Math.floor(shifted * 0.5f)) > 0.5f;
                assertEquals(expected, glsl120, "GLSL 120 24-bit decode mismatch for mask=0x"
                        + Integer.toHexString(mask) + " bit=" + bit);
            }
        }
    }

    @UnitTest
    public void testToroidal8YBitPackedVoxelMathAndGlsl120Parity() {
        // 1. Verify all 256 x 8 byte-bit combinations match GLSL 120 normalized GL_R8 float math
        for (int b = 0; b < 256; b++) {
            float normR8 = b / 255.0f;
            float decodedByte = (float) Math.floor(normR8 * 255.0f + 0.5f);
            assertEquals((double) b, decodedByte, 1e-5, "GL_R8 byte roundtrip");
            for (int bit = 0; bit < 8; bit++) {
                boolean expected = (b & (1 << bit)) != 0;
                float shifted = (float) Math.floor(decodedByte / (float) (1 << bit));
                boolean glsl120 = (shifted - 2.0f * (float) Math.floor(shifted * 0.5f)) > 0.5f;
                assertEquals(expected, glsl120, "GLSL 120 Y-bit decode mismatch for byte=" + b + " bit=" + bit);
            }
        }

        // 2. Verify positive & negative world coordinates (including deep caves y = -64 and far-world +/-29M)
        byte[] packed = new byte[VoxelOcclusionScanner.TOTAL_BYTES];
        int originX = -29_000_043;
        int originY = -64;
        int originZ = 29_000_019;

        int[][] solids = {
                {0, 0, 0},
                {32, 32, 32},
                {63, 63, 63},
                {7, 15, 23},
                {7, 16, 23},
                {7, 63, 23}
        };
        for (int[] s : solids) {
            int wx = originX + s[0];
            int wy = originY + s[1];
            int wz = originZ + s[2];
            int idx = VoxelOcclusionScanner.toroidalByteIndex(wx, wy, wz);
            int mask = VoxelOcclusionScanner.toroidalBitMask(wy);
            packed[idx] = (byte) ((packed[idx] & 0xFF) | mask);
        }

        for (int[] s : solids) {
            assertTrue(
                    VoxelOcclusionScanner.samplePackedBit(packed, originX, originY, originZ, s[0], s[1], s[2]),
                    "Solid voxel must read true at (" + s[0] + "," + s[1] + "," + s[2] + ")"
            );
        }
        assertFalse(VoxelOcclusionScanner.samplePackedBit(packed, originX, originY, originZ, 7, 14, 23), "Adjacent Y-1 air");
        assertFalse(VoxelOcclusionScanner.samplePackedBit(packed, originX, originY, originZ, 7, 17, 23), "Adjacent Y+1 air");
        assertFalse(VoxelOcclusionScanner.samplePackedBit(packed, originX, originY, originZ, -1, 0, 0), "Out-of-bounds X<0");
        assertFalse(VoxelOcclusionScanner.samplePackedBit(packed, originX, originY, originZ, 0, 64, 0), "Out-of-bounds Y>=64");

        // 3. Verify toroidal shift: moving originY by +1 keeps (32, 32, 32) at new local (32, 31, 32) with ZERO data move!
        assertTrue(
                VoxelOcclusionScanner.samplePackedBit(packed, originX, originY + 1, originZ, 32, 31, 32),
                "Toroidal Y+1 shift preserves existing solid blocks in-place"
        );
    }

    @UnitTest
    public void testAbiV13FeatureFlagsAndMacroAtlas4x4x4Packing() {
        assertEquals("1.3", LightBufferLayout.ABI_VERSION, "ABI version updated to 1.3");

        // 1. Verify Slot 195.w bit 3 (MACRO_SKIP) & bit 4 (SOFT_VOXEL) pack only when v1.2+ voxel grid is active
        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        FloatBuffer fb = buf.asFloatBuffer();
        LightStagingBuffer st = new LightStagingBuffer();
        st.addPoint(0.0, 2.0, -6.0, 16.0f, 0.3f, 0.7f, 1.0f, 2.0f, 0.6f, true, 0.5f, 100.0);

        LightBufferLayout.FramePackContext ctx = new LightBufferLayout.FramePackContext();
        ctx.resetForFrame(0.0, 0.0, 0.0, 1, LightBufferLayout.VOXEL_MODE_TOROIDAL_Y8_64, 5, 11, 29, false, 0f, 0f, null, null);
        ctx.enableMacroVoxelSkip = true;
        ctx.enableSoftVoxelShadows = true;
        LightBufferLayout.packSoA(fb, st, LightBufferLayout.PackConfig.DEFAULT, ctx);

        float flagsFloat = fb.get(LightBufferLayout.VOXEL_META1_OFFSET * 4 + 3);
        int flags = (int) (flagsFloat + 0.5f);
        assertTrue((flags & LightBufferLayout.FEATURE_MACRO_VOXEL_SKIP) != 0, "Bit 3 (macro skip) set");
        assertTrue((flags & LightBufferLayout.FEATURE_SOFT_VOXEL_SHADOWS) != 0, "Bit 4 (soft voxel) set");
        // Verify GLSL 120 exact bit decoding for bits 3 and 4
        for (int bit : new int[]{3, 4}) {
            float shifted = (float) Math.floor(Math.floor(flagsFloat + 0.5f) / (float) (1 << bit));
            boolean decoded120 = (shifted - 2.0f * (float) Math.floor(shifted * 0.5f)) > 0.5f;
            assertTrue(decoded120, "GLSL 120 albHasFeatureFlag decoded bit " + bit);
        }

        // When voxelMode is OFF, v1.3 voxel feature bits must NOT be advertised
        ctx.resetForFrame(0.0, 0.0, 0.0, 2, LightBufferLayout.VOXEL_MODE_OFF, 0, 0, 0, false, 0f, 0f, null, null);
        ctx.enableMacroVoxelSkip = true;
        ctx.enableSoftVoxelShadows = true;
        LightBufferLayout.packSoA(fb, st, LightBufferLayout.PackConfig.DEFAULT, ctx);
        int offFlags = (int) (fb.get(LightBufferLayout.VOXEL_META1_OFFSET * 4 + 3) + 0.5f);
        assertEquals(0, offFlags & (LightBufferLayout.FEATURE_MACRO_VOXEL_SKIP | LightBufferLayout.FEATURE_SOFT_VOXEL_SHADOWS),
                "Macro/Soft flags cleared when voxelMode is OFF");

        // 2. Exhaustively verify 4x4x4 macro packing across all 64x64x64 voxels with negative toroidal origin
        byte[] atlas = new byte[VoxelOcclusionScanner.TOTAL_BYTES];
        int originX = -29_000_043;
        int originY = -64;
        int originZ = 29_000_019;
        int[][] solids = {
                {0, 0, 0}, {3, 3, 3}, {4, 4, 4}, {31, 31, 31}, {32, 32, 32},
                {63, 63, 63}, {17, 5, 42}, {58, 60, 11}, {12, 39, 55}
        };
        for (int[] s : solids) {
            int wx = originX + s[0], wy = originY + s[1], wz = originZ + s[2];
            int idx = VoxelOcclusionScanner.toroidalByteIndex(wx, wy, wz);
            atlas[idx] = (byte) ((atlas[idx] & 0xFF) | VoxelOcclusionScanner.toroidalBitMask(wy));
        }
        VoxelOcclusionScanner.buildMacroOccupancy4x4x4(atlas);

        for (int vx = 0; vx < 64; vx++) {
            for (int vy = 0; vy < 64; vy++) {
                for (int vz = 0; vz < 64; vz++) {
                    int tx = ((originX & 63) + vx) & 63;
                    int ty = ((originY & 63) + vy) & 63;
                    int tz = ((originZ & 63) + vz) & 63;
                    int baseTx = tx & ~3, baseTy = ty & ~3, baseTz = tz & ~3;
                    boolean anySolidInMacro = false;
                    outer:
                    for (int dx = 0; dx < 4; dx++) {
                        for (int dy = 0; dy < 4; dy++) {
                            for (int dz = 0; dz < 4; dz++) {
                                int slab = (baseTy + dy) >> 3;
                                int bit = (baseTy + dy) & 7;
                                int tileX = slab & 3;
                                int tileY = slab >> 2;
                                int px = (tileX << 6) + (baseTx + dx);
                                int py = (tileY << 6) + (baseTz + dz);
                                if (((atlas[(py << 8) + px] & 0xFF) & (1 << bit)) != 0) {
                                    anySolidInMacro = true;
                                    break outer;
                                }
                            }
                        }
                    }
                    boolean macroBit = VoxelOcclusionScanner.sampleMacroBit(atlas, originX, originY, originZ, vx, vy, vz);
                    assertEquals(anySolidInMacro, macroBit,
                            "4x4x4 macro bit mismatch at local (" + vx + "," + vy + "," + vz + ")");
                }
            }
        }
    }

    @UnitTest
    public void testMacroEmptySkipDdaMatchesFineDdaAcrossTenThousandRays() {
        // Build a mixed Minecraft-like scene: solid floor y=10, thin 1-block wall x=36, 1x1 pillar (22,*,28),
        // floating island, and wide open sky y=24..60, with negative toroidal origin forcing 63->0 wrap in all 3 axes.
        byte[] atlas = new byte[VoxelOcclusionScanner.TOTAL_BYTES];
        int originX = -17;
        int originY = -29;
        int originZ = 41;
        int origModX = originX & 63;
        int origModY = originY & 63;
        int origModZ = originZ & 63;

        // Solid floor y = 10
        for (int vx = 0; vx < 64; vx++) {
            for (int vz = 0; vz < 64; vz++) {
                setTestVoxel(atlas, originX, originY, originZ, vx, 10, vz);
            }
        }
        // Thin 1-block wall at vx = 36, vy = 11..24, vz = 16..48
        for (int vy = 11; vy <= 24; vy++) {
            for (int vz = 16; vz <= 48; vz++) {
                setTestVoxel(atlas, originX, originY, originZ, 36, vy, vz);
            }
        }
        // 1x1 pillar at (22, 11..30, 28) + floating 2x2 block at (44..45, 40..41, 20..21)
        for (int vy = 11; vy <= 30; vy++) {
            setTestVoxel(atlas, originX, originY, originZ, 22, vy, 28);
        }
        for (int dx = 0; dx < 2; dx++) {
            for (int dy = 0; dy < 2; dy++) {
                for (int dz = 0; dz < 2; dz++) {
                    setTestVoxel(atlas, originX, originY, originZ, 44 + dx, 40 + dy, 20 + dz);
                }
            }
        }
        VoxelOcclusionScanner.buildMacroOccupancy4x4x4(atlas);

        java.util.Random rng = new java.util.Random(0xA1B13_2026L);
        int mismatches = 0;
        long totalFineStepsOpen = 0;
        long totalMacroStepsOpen = 0;
        int openRayCount = 0;

        for (int r = 0; r < 10_000; r++) {
            float sx, sy, sz, lx, ly, lz;
            boolean openSky = (r < 3_000);
            if (openSky) {
                sx = 8.0f + rng.nextFloat() * 48.0f;
                sy = 26.0f + rng.nextFloat() * 30.0f;
                sz = 8.0f + rng.nextFloat() * 48.0f;
                lx = 8.0f + rng.nextFloat() * 48.0f;
                ly = 26.0f + rng.nextFloat() * 30.0f;
                lz = 8.0f + rng.nextFloat() * 48.0f;
            } else if (r < 3_200) {
                // Stress exact integer starts & axis-aligned / diagonal corner rays
                sx = 12 + rng.nextInt(40);
                sy = 12 + rng.nextInt(20);
                sz = 12 + rng.nextInt(40);
                int axis = r % 4;
                lx = axis == 0 ? sx + 18.0f : (axis == 3 ? sx + 16.0f : sx);
                ly = axis == 1 ? sy + 18.0f : (axis == 3 ? sy + 16.0f : sy);
                lz = axis == 2 ? sz + 18.0f : (axis == 3 ? sz + 16.0f : sz);
            } else {
                sx = 6.0f + rng.nextFloat() * 52.0f;
                sy = 11.2f + rng.nextFloat() * 34.0f;
                sz = 6.0f + rng.nextFloat() * 52.0f;
                lx = 6.0f + rng.nextFloat() * 52.0f;
                ly = 11.2f + rng.nextFloat() * 34.0f;
                lz = 6.0f + rng.nextFloat() * 52.0f;
            }

            float dx = lx - sx, dy = ly - sy, dz = lz - sz;
            float dist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (dist < 5.5f || dist > 30.0f) continue;

            float[] fineRes = traceReferenceDda(atlas, origModX, origModY, origModZ, sx, sy, sz, dx / dist, dy / dist, dz / dist, 0.25f, dist - 0.30f, 128, false);
            float[] macroRes = traceReferenceDda(atlas, origModX, origModY, origModZ, sx, sy, sz, dx / dist, dy / dist, dz / dist, 0.25f, dist - 0.30f, 128, true);

            if (Math.abs(fineRes[0] - macroRes[0]) > 0.01f) {
                mismatches++;
            }
            if (openSky && fineRes[0] > 0.5f && dist >= 16.0f) {
                totalFineStepsOpen += (long) fineRes[1];
                totalMacroStepsOpen += (long) macroRes[1];
                openRayCount++;
            }
        }

        assertEquals(0, mismatches, "4x4x4 Macro-Skip DDA must match 1x1x1 Fine DDA with 0 mismatches across 10,000 rays");
        assertTrue(openRayCount > 500, "Collected sufficient open-sky rays for speedup measurement");
        double avgFine = (double) totalFineStepsOpen / openRayCount;
        double avgMacro = (double) totalMacroStepsOpen / openRayCount;
        double speedup = avgFine / Math.max(avgMacro, 1.0);
        assertTrue(speedup >= 2.2, "4x4x4 Macro-Skip must cut open-air DDA steps by >= 2.2x (got avgFine="
                + String.format("%.2f", avgFine) + ", avgMacro=" + String.format("%.2f", avgMacro)
                + ", speedup=" + String.format("%.2fx", speedup) + ")");
    }

    private static void setTestVoxel(byte[] atlas, int originX, int originY, int originZ, int vx, int vy, int vz) {
        int wx = originX + vx, wy = originY + vy, wz = originZ + vz;
        int idx = VoxelOcclusionScanner.toroidalByteIndex(wx, wy, wz);
        atlas[idx] = (byte) ((atlas[idx] & 0xFF) | VoxelOcclusionScanner.toroidalBitMask(wy));
    }

    /** Exact float32 Java mirror of GLSL albVoxelShadowV13 Check-Before-Advance 2-Level DDA. Returns {vis, steps}. */
    private static float[] traceReferenceDda(
            byte[] atlas, int origModX, int origModY, int origModZ,
            float sx, float sy, float sz, float dx, float dy, float dz,
            float minHitT, float maxT, int maxSteps, boolean macroSkipOn
    ) {
        int vx = (int) Math.floor(sx);
        int vy = (int) Math.floor(sy);
        int vz = (int) Math.floor(sz);

        int stepX = dx >= 0.0f ? 1 : -1;
        int stepY = dy >= 0.0f ? 1 : -1;
        int stepZ = dz >= 0.0f ? 1 : -1;

        float invX = Math.abs(dx) > 1.0e-5f ? (1.0f / Math.abs(dx)) : 1.0e6f;
        float invY = Math.abs(dy) > 1.0e-5f ? (1.0f / Math.abs(dy)) : 1.0e6f;
        float invZ = Math.abs(dz) > 1.0e-5f ? (1.0f / Math.abs(dz)) : 1.0e6f;

        float nextX = dx >= 0.0f ? ((float) Math.floor(sx) + 1.0f - sx) : (sx - (float) Math.floor(sx));
        float nextY = dy >= 0.0f ? ((float) Math.floor(sy) + 1.0f - sy) : (sy - (float) Math.floor(sy));
        float nextZ = dz >= 0.0f ? ((float) Math.floor(sz) + 1.0f - sz) : (sz - (float) Math.floor(sz));

        float tMaxX = nextX * invX;
        float tMaxY = nextY * invY;
        float tMaxZ = nextZ * invZ;
        float tCur = 0.0f;

        boolean useMacro = macroSkipOn && (maxT > 5.0f);
        int steps = 0;
        for (int s = 0; s <= maxSteps; s++) {
            steps = s + 1;
            if (tCur >= maxT) return new float[]{1.0f, steps};
            if (vx < 0 || vx >= 64 || vy < 0 || vy >= 64 || vz < 0 || vz >= 64) return new float[]{1.0f, steps};

            boolean jumpedMacro = false;
            if (tCur > minHitT) {
                int tx = origModX + vx; if (tx >= 64) tx -= 64;
                int ty = origModY + vy; if (ty >= 64) ty -= 64;
                int tz = origModZ + vz; if (tz >= 64) tz -= 64;

                if (useMacro) {
                    int mx = tx / 4, my = ty / 4, mz = tz / 4;
                    int mSlabY = my / 8, mBitY = my - mSlabY * 8;
                    int mByte = atlas[VoxelOcclusionScanner.FINE_BYTES + (mSlabY << 8) + (mz << 4) + mx] & 0xFF;
                    if ((mByte & (1 << mBitY)) == 0) {
                        int lx = tx - mx * 4, ly = ty - my * 4, lz = tz - mz * 4;
                        int remX = stepX > 0 ? (3 - lx) : lx;
                        int remY = stepY > 0 ? (3 - ly) : ly;
                        int remZ = stepZ > 0 ? (3 - lz) : lz;

                        float exitTX = tMaxX + remX * invX;
                        float exitTY = tMaxY + remY * invY;
                        float exitTZ = tMaxZ + remZ * invZ;

                        float tExit = exitTZ;
                        int winAxis = 2;
                        if (exitTX < exitTY) {
                            if (exitTX < exitTZ) { tExit = exitTX; winAxis = 0; }
                        } else {
                            if (exitTY < exitTZ) { tExit = exitTY; winAxis = 1; }
                        }
                        if (tExit >= maxT) return new float[]{1.0f, steps};

                        float tLim = tExit - 1.0e-5f;
                        if (winAxis == 0) {
                            int nX = remX + 1; vx += stepX * nX; tMaxX += nX * invX;
                        } else if (tMaxX < tLim) {
                            int nX = (int) Math.floor((tLim - tMaxX) / invX) + 1;
                            if (nX > remX) nX = remX;
                            vx += stepX * nX; tMaxX += nX * invX;
                        }
                        if (winAxis == 1) {
                            int nY = remY + 1; vy += stepY * nY; tMaxY += nY * invY;
                        } else if (tMaxY < tLim) {
                            int nY = (int) Math.floor((tLim - tMaxY) / invY) + 1;
                            if (nY > remY) nY = remY;
                            vy += stepY * nY; tMaxY += nY * invY;
                        }
                        if (winAxis == 2) {
                            int nZ = remZ + 1; vz += stepZ * nZ; tMaxZ += nZ * invZ;
                        } else if (tMaxZ < tLim) {
                            int nZ = (int) Math.floor((tLim - tMaxZ) / invZ) + 1;
                            if (nZ > remZ) nZ = remZ;
                            vz += stepZ * nZ; tMaxZ += nZ * invZ;
                        }
                        tCur = tExit;
                        jumpedMacro = true;
                    }
                }

                if (!jumpedMacro) {
                    int slabY = ty / 8, bitY = ty - slabY * 8;
                    int tileX = slabY & 3, tileY = slabY >> 2;
                    int px = (tileX << 6) + tx, py = (tileY << 6) + tz;
                    if (((atlas[(py << 8) + px] & 0xFF) & (1 << bitY)) != 0) {
                        return new float[]{0.0f, steps};
                    }
                }
            }

            if (!jumpedMacro) {
                if (tMaxX < tMaxY) {
                    if (tMaxX < tMaxZ) { tCur = tMaxX; tMaxX += invX; vx += stepX; }
                    else { tCur = tMaxZ; tMaxZ += invZ; vz += stepZ; }
                } else {
                    if (tMaxY < tMaxZ) { tCur = tMaxY; tMaxY += invY; vy += stepY; }
                    else { tCur = tMaxZ; tMaxZ += invZ; vz += stepZ; }
                }
            }
        }
        return new float[]{1.0f, steps};
    }

    @UnitTest
    public void testPointIndex4PlusNeverStealsVolumetricBudgetFromCapsules() {
        // Audit C-4: Points 0..3 have volWeight == 0, Points 4..6 have volWeight > 0 with higher priority than Capsules.
        // Slot 246 only stores Point 0..3 vol weights, so Points 4..6 must NOT burn maxVolumetricLights quota!
        LightStagingBuffer st = new LightStagingBuffer();
        for (int i = 0; i < 4; i++) {
            st.addPoint(i * 2.0, 1.0, -8.0, 12.0f, 1.0f, 1.0f, 1.0f, 1.5f, 0.3f, false, 0.0f, 1000.0 - i);
        }
        for (int i = 4; i < 7; i++) {
            st.addPoint(i * 2.0, 1.0, -8.0, 12.0f, 1.0f, 0.8f, 0.4f, 1.5f, 0.3f, false, 1.2f, 800.0 - i);
        }
        for (int c = 0; c < 3; c++) {
            st.addCapsule(c * 3.0, 0.0, -10.0, c * 3.0, 8.0, -10.0,
                    16.0f, 0.35f, 0.4f, 0.7f, 1.0f, 2.0f, false, true, 1.1f, 500.0 - c);
        }

        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        FloatBuffer fb = buf.asFloatBuffer();
        LightBufferLayout.PackConfig cfg = new LightBufferLayout.PackConfig(16, 8, 6, 3, 10, 1.0f, 1.0f, 1.0f);
        LightBufferLayout.PackResult res = LightBufferLayout.packSoA(fb, st, cfg, null);

        assertEquals(7, res.packedPointCount(), "All 7 points packed");
        assertEquals(3, res.packedCapsuleCount(), "All 3 capsules packed");
        assertEquals(3, res.volumetricLightCount(), "Exact rendered volumetric count == 3 capsules (none burned on points 4..6)");

        // Slot 246 (top-4 point vol weights) must all be 0.0
        int pv = LightBufferLayout.POINT_VOL_WEIGHTS_OFFSET * 4;
        for (int i = 0; i < 4; i++) {
            assertEquals(0.0, fb.get(pv + i), 1e-5, "Point " + i + " volumetric weight is 0");
        }
        // All 3 capsules must have their volumetric weight preserved (|c2.w| ~ 1.101)
        for (int c = 0; c < 3; c++) {
            float c2w = fb.get((LightBufferLayout.CAPSULE_OFFSET + c * 3 + 2) * 4 + 3);
            assertTrue(c2w > 1.05f, "Capsule " + c + " received full volumetric grant, got " + c2w);
        }
    }

    @UnitTest
    public void testZeroMaxShadowLightsAndCastShadowFalseEncoding() {
        // Audit H-5 Part A: maxShadowLights == 0 clears FEATURE_SECONDARY_VOXEL_TIER and sets secVoxelCap == 0
        LightStagingBuffer st = new LightStagingBuffer();
        st.addPoint(0, 1, -6, 14.0f, 1, 1, 1, 2.0f, 0.5f, true, 0.5f, 100.0);
        st.addCapsule(1, 0, -8, 1, 6, -8, 16.0f, 0.3f, 0.5f, 0.8f, 1.0f, 2.0f, false, true, 0.8f, 90.0);

        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        FloatBuffer fb = buf.asFloatBuffer();
        LightBufferLayout.FramePackContext ctx = new LightBufferLayout.FramePackContext();
        ctx.resetForFrame(0, 0, 0, 1, LightBufferLayout.VOXEL_MODE_TOROIDAL_Y8_64, 0, 0, 0, false, 0f, 0f, null, null);
        ctx.enableSecondaryVoxelTier = true;
        ctx.secondaryVoxelCap = 12;

        LightBufferLayout.PackConfig zeroShadowCfg = new LightBufferLayout.PackConfig(16, 8, 0, 4, 10, 1.0f, 1.0f, 1.0f);
        LightBufferLayout.PackResult resZero = LightBufferLayout.packSoA(fb, st, zeroShadowCfg, ctx);
        assertEquals(0, resZero.shadowCasterCount(), "Zero shadow casters when maxShadowLights == 0");

        int flagsZero = (int) (fb.get(LightBufferLayout.VOXEL_META1_OFFSET * 4 + 3) + 0.5f);
        assertEquals(0, flagsZero & LightBufferLayout.FEATURE_SECONDARY_VOXEL_TIER,
                "FEATURE_SECONDARY_VOXEL_TIER must be cleared when maxShadowLights == 0");
        float secCapZero = fb.get(LightBufferLayout.VIEWPORT_META_OFFSET * 4 + 3);
        assertEquals(0.0, secCapZero, 1e-5, "Slot 245.w secVoxelCap must be 0 when maxShadowLights == 0");

        // Audit H-5 Part B: castShadow == false encodes with -64.0f offset distinctly from over-budget Tier-2 lights
        st.clear();
        st.addPoint(0, 1, -5, 12.0f, 1, 1, 1, 1.5f, 0.6f, true, 0.0f, 300.0);  // Tier-1 granted -> +0.6
        st.addPoint(2, 1, -5, 12.0f, 1, 1, 1, 1.5f, 0.6f, true, 0.0f, 200.0);  // Over-budget Tier-2 eligible -> -0.6
        st.addPoint(4, 1, -5, 12.0f, 1, 1, 1, 1.5f, 0.6f, false, 0.0f, 100.0); // castShadow=false -> -(0.6 + 64.0) = -64.6
        st.addCapsule(0, 0, -8, 0, 5, -8, 14.0f, 0.3f, 1, 1, 1, 1.5f, false, true, 1.0f, 150.0);  // Over-budget Tier-2 -> -1.001
        st.addCapsule(3, 0, -8, 3, 5, -8, 14.0f, 0.3f, 1, 1, 1, 1.5f, false, false, 1.0f, 120.0); // castShadow=false -> -65.001

        LightBufferLayout.PackConfig oneShadowCfg = new LightBufferLayout.PackConfig(16, 8, 1, 4, 10, 1.0f, 1.0f, 1.0f);
        LightBufferLayout.PackResult resOne = LightBufferLayout.packSoA(fb, st, oneShadowCfg, ctx);
        assertEquals(1, resOne.shadowCasterCount(), "Exactly 1 Tier-1 shadow caster");

        float pt0W = fb.get((LightBufferLayout.POINT_OFFSET + 1) * 4 + 3);
        float pt1W = fb.get((LightBufferLayout.POINT_OFFSET + 3) * 4 + 3);
        float pt2W = fb.get((LightBufferLayout.POINT_OFFSET + 5) * 4 + 3);
        assertEquals(0.6, pt0W, 1e-3, "Point 0 Tier-1 shadow encodes +softR");
        assertEquals(-0.6, pt1W, 1e-3, "Point 1 over-budget Tier-2 shadow encodes -softR (> -48)");
        assertEquals(-64.6, pt2W, 1e-3, "Point 2 castShadow=false encodes -(softR + 64.0) (< -48)");

        float cap0W = fb.get((LightBufferLayout.CAPSULE_OFFSET + 2) * 4 + 3);
        float cap1W = fb.get((LightBufferLayout.CAPSULE_OFFSET + 5) * 4 + 3);
        assertTrue(cap0W < -1.0f && cap0W > -2.0f, "Capsule 0 over-budget Tier-2 encodes -(volW + eps), got " + cap0W);
        assertTrue(cap1W < -65.0f && cap1W > -65.01f, "Capsule 1 castShadow=false encodes -(volW + eps + 64.0), got " + cap1W);
    }

    @UnitTest
    public void testBehindCameraSideOffsetLightKeptForForwardWaterReflection() {
        // Audit M-15: Behind-camera light offset laterally (vx=30, vz=+11, maxR=10 -> distFromCam=31.95 > 24,
        // but view-space depth behind camera is vz - maxR = 1.0 <= 2.2 * 10) must NOT be culled!
        float aspect = 16.0f / 9.0f;
        float near = 0.05f, far = 256.0f, f = 1.0f;
        float[] proj = new float[16];
        proj[0] = f / aspect;
        proj[5] = f;
        proj[10] = (far + near) / (near - far);
        proj[11] = -1.0f;
        proj[14] = (2.0f * far * near) / (near - far);

        float[] mv = new float[16];
        mv[0] = 1.0f; mv[5] = 1.0f; mv[10] = 1.0f; mv[15] = 1.0f;

        LightStagingBuffer st = new LightStagingBuffer();
        // Kept: side-offset behind camera within forward water reflection reach
        st.addPoint(30.0, 0.0, 11.0, 10.0f, 0.3f, 0.8f, 1.0f, 2.0f, 0.4f, false, 0.0f, 200.0);
        // Culled: strictly far behind camera plane (vz - maxR = 35 - 10 = 25 > 22)
        st.addPoint(0.0, 0.0, 35.0, 10.0f, 1.0f, 1.0f, 1.0f, 2.0f, 0.4f, false, 0.0f, 150.0);
        // Kept: side-offset behind-camera capsule beam within reflection reach
        st.addCapsule(28.0, 2.0, 12.0, 32.0, 2.0, 14.0, 10.0f, 0.3f, 0.5f, 0.4f, 1.0f, 2.0f, false, false, 0.0f, 180.0);

        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        FloatBuffer fb = buf.asFloatBuffer();
        LightBufferLayout.FramePackContext ctx = new LightBufferLayout.FramePackContext();
        ctx.resetForFrame(0, 0, 0, 1, LightBufferLayout.VOXEL_MODE_OFF, 0, 0, 0, true, 1f / 1920f, 1f / 1080f, mv, proj);
        LightBufferLayout.PackResult res = LightBufferLayout.packSoA(fb, st, LightBufferLayout.PackConfig.DEFAULT, ctx);

        assertEquals(1, res.packedPointCount(), "Side-offset behind-camera point kept for water reflection, far behind culled");
        assertEquals(30.0, fb.get(LightBufferLayout.POINT_OFFSET * 4), 1e-3, "Kept point is the x=30 reflection light");
        assertEquals(1, res.packedCapsuleCount(), "Side-offset behind-camera capsule kept for water reflection");
    }

    @UnitTest
    public void testRegisterProviderDeduplicatesCleanly() {
        // Audit L-6: Registering the same LightProvider twice must not duplicate callbacks
        ArcaneLightApi.clearProviders();
        try {
            final int[] calls = {0};
            LightProvider provider = (cx, cy, cz, pt, sink) -> calls[0]++;
            ArcaneLightApi.registerProvider(provider);
            ArcaneLightApi.registerProvider(provider);
            ArcaneLightApi.registerProvider(provider);
            assertEquals(1, ArcaneLightApi.providerCount(), "Duplicate provider registrations deduplicated");

            ArcaneLightApi.collectAll(0, 0, 0, 0.5f, new LightCollectorSink() {
                @Override public void addPoint(PointLightDesc light) {}
                @Override public void addCapsule(CapsuleLightDesc light) {}
            });
            assertEquals(1, calls[0], "Deduplicated provider invoked strictly once");
        } finally {
            ArcaneLightApi.clearProviders();
        }
    }
}
