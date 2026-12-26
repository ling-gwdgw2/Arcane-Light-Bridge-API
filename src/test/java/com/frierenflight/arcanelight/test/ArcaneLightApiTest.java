// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.test;

import com.frierenflight.arcanelight.api.ArcaneLightApi;
import com.frierenflight.arcanelight.api.AreaLightDesc;
import com.frierenflight.arcanelight.api.CapsuleLightDesc;
import com.frierenflight.arcanelight.api.LightBuilders;
import com.frierenflight.arcanelight.api.LightBufferLayout;
import com.frierenflight.arcanelight.api.LightCollectorSink;
import com.frierenflight.arcanelight.api.LightColor;
import com.frierenflight.arcanelight.api.LightPriority;
import com.frierenflight.arcanelight.api.LightProvider;
import com.frierenflight.arcanelight.api.LightStagingBuffer;
import com.frierenflight.arcanelight.api.PointLightDesc;
import com.frierenflight.arcanelight.api.SpotLightDesc;
import com.frierenflight.arcanelight.client.LiveSceneTestProbe;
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
        assertEquals(8192, buf.capacity(), "ALB ABI v2.0 reusable buffer must be 8,192 bytes (64x8)");

        LightBufferLayout.PackResult res = LightBufferLayout.pack(
                buf, List.of(), List.of(), 10.0, 64.0, -20.0, 130, LightBufferLayout.PackConfig.DEFAULT
        );
        assertEquals(0, res.packedPointCount(), "Empty point count");
        assertEquals(0, res.packedCapsuleCount(), "Empty capsule count");
        assertEquals(0, res.packedSpotCount(), "Empty spot count");
        assertEquals(0, res.packedAreaCount(), "Empty area count");

        FloatBuffer fb = buf.asFloatBuffer();
        assertEquals(1001.0, fb.get(0), 1e-4, "Magic version must be 1001.0");
        assertEquals(0.0, fb.get(1), 1e-4, "Point count float");
        assertEquals(0.0, fb.get(2), 1e-4, "Capsule count float");
        assertEquals(0.0, fb.get(3), 1e-4, "Global strength zero when empty");
        assertEquals(10.0, fb.get(4), 1e-4, "Default shadow steps");
        assertEquals(2.0, fb.get(7), 1e-4, "frameMod64 = 130 & 63 = 2");
        assertEquals(2.0, fb.get(LightBufferLayout.HEADER2_OFFSET * 4), 1e-4, "ABI v2.0 Header 2 marker == 2.0");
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
            pts.add(new PointLightDesc(i * 0.25, 0, 0, 12.0f, 1, 1, 1, 1.0f, 0.3f, false, 0.0f, i * 10.0));
        }
        List<CapsuleLightDesc> caps = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            caps.add(new CapsuleLightDesc(i * 0.25, 0, 0, i * 0.25, 5, 0, 16.0f, 0.3f, 1, 0.5f, 0.2f, 1.0f, false, false, 0.0f, i * 15.0));
        }

        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        LightBufferLayout.PackResult defRes = LightBufferLayout.pack(
                buf, pts, caps, 0, 0, 0, 1, LightBufferLayout.PackConfig.DEFAULT
        );
        assertEquals(16, defRes.packedPointCount(), "Default point cap 16");
        assertEquals(8, defRes.packedCapsuleCount(), "Default capsule cap 8");
        FloatBuffer fb = buf.asFloatBuffer();
        assertEquals(59.0 * 0.25, fb.get(LightBufferLayout.POINT_OFFSET * 4), 1e-3, "Highest-priority point sorted first");
        assertEquals(39.0 * 0.25, fb.get(LightBufferLayout.CAPSULE_OFFSET * 4), 1e-3, "Highest-priority capsule sorted first");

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
        assertEquals(7, flags & 7, "Base feature flags = TILE_CULLING | SECONDARY_VOXEL_TIER | GLOBAL_BOUNDS");
        assertTrue((flags & LightBufferLayout.FEATURE_XZ_COARSE_GRID) != 0, "ABI v2.0 also enables 6x6 XZ Coarse Grid");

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
        assertEquals("2.0", LightBufferLayout.ABI_VERSION, "ABI version updated to 2.0");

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

    @UnitTest
    public void testAbiV20SpotAndAreaRingDiscRectPacking() {
        LightStagingBuffer st = new LightStagingBuffer();
        // Spot 0 (tier-1 shadow + vol)
        st.addSpot(2.0, 5.0, -6.0, 0.0f, -2.0f, 0.0f, 24.0f, 15.0f, 35.0f,
                1.0f, 0.8f, 0.4f, 3.0f, 0.45f, 1.5f, true, 1.2f, 500.0);
        // Spot 1 (castShadow=false -> -64 offset)
        st.addSpot(-3.0, 4.0, -8.0, 1.0f, -1.0f, 0.0f, 18.0f, 10.0f, 25.0f,
                0.4f, 0.7f, 1.0f, 2.0f, 0.30f, 1.0f, false, 0.5f, 100.0);
        // Area 0: Double-sided Ring (magic circle)
        st.addRing(0.0, 0.5, -5.0, 0.0f, 1.0f, 0.0f, 2.0f, 1.4f, true, 16.0f,
                0.2f, 0.75f, 1.0f, 2.5f, true, 0.8f, 450.0);
        // Area 1: Single-sided Disc
        st.addDisc(4.0, 3.0, -5.0, 0.0f, -1.0f, 0.0f, 1.2f, false, 12.0f,
                1.0f, 0.9f, 0.7f, 1.8f, false, 0.0f, 200.0);
        // Area 2: Double-sided Oriented Rect with collinear tangent (must auto-orthogonalize!)
        st.addRect(-4.0, 2.0, -6.0, 0.0f, 0.0f, 1.0f, 0.0f, 0.0f, 5.0f, 1.5f, 2.5f, true, 14.0f,
                0.8f, 0.2f, 1.0f, 2.2f, true, 0.6f, 300.0);

        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        FloatBuffer fb = buf.asFloatBuffer();
        LightBufferLayout.FramePackContext ctx = new LightBufferLayout.FramePackContext();
        ctx.resetForFrame(0, 0, 0, 7, LightBufferLayout.VOXEL_MODE_TOROIDAL_Y8_64, 0, 0, 0, false, 0f, 0f, null, null);
        ctx.abiV20Enabled = true;
        ctx.allowXzGridCulling = true;

        LightBufferLayout.PackConfig cfg = new LightBufferLayout.PackConfig(16, 8, 2, 3, 10, 1.0f, 1.0f, 1.0f, 8, 8);
        LightBufferLayout.PackResult res = LightBufferLayout.packSoA(fb, st, cfg, ctx);

        assertEquals(2, res.packedSpotCount(), "Both spot lights packed");
        assertEquals(3, res.packedAreaCount(), "All 3 area lights packed");
        assertEquals(2, res.shadowCasterCount(), "Top-2 priority lights (Spot 0 + Ring 0) granted Tier-1 shadow");
        assertEquals(3, res.volumetricLightCount(), "Top-3 priority volumetric lights granted");

        // Header 2 (Slot 247)
        int h2 = LightBufferLayout.HEADER2_OFFSET * 4;
        assertEquals(2.0, fb.get(h2), 1e-4, "Slot 247.x == 2.0");
        assertEquals(2.0, fb.get(h2 + 1), 1e-4, "Slot 247.y == spotCount (2)");
        assertEquals(3.0, fb.get(h2 + 2), 1e-4, "Slot 247.z == areaCount (3)");

        // Feature flags bit 5 (SPOT_AREA) & bit 6 (XZ_GRID) set
        int flags = (int) (fb.get(LightBufferLayout.VOXEL_META1_OFFSET * 4 + 3) + 0.5f);
        assertTrue((flags & LightBufferLayout.FEATURE_SPOT_AREA_LIGHTS) != 0, "Bit 5 FEATURE_SPOT_AREA_LIGHTS set");
        assertTrue((flags & LightBufferLayout.FEATURE_XZ_COARSE_GRID) != 0, "Bit 6 FEATURE_XZ_COARSE_GRID set");

        // Spot 0 layout at Slot 256..259
        int sp0 = LightBufferLayout.SPOT_OFFSET * 4;
        assertEquals(2.0, fb.get(sp0), 1e-4, "Spot 0 relX");
        assertEquals(24.0, fb.get(sp0 + 3), 1e-4, "Spot 0 maxRadius");
        assertEquals(-1.0, fb.get(sp0 + 5), 1e-4, "Spot 0 normalized dirY == -1.0");
        assertEquals(Math.cos(Math.toRadians(35.0)), fb.get(sp0 + 7), 1e-3, "Spot 0 cosOuter");
        assertTrue(fb.get(sp0 + 11) > 1.2f, "Spot 0 Tier-1 shadow + volWeight positive (> 1.2)");
        assertEquals(Math.cos(Math.toRadians(15.0)), fb.get(sp0 + 12), 1e-3, "Spot 0 cosInner");
        assertEquals(1.5, fb.get(sp0 + 14), 1e-4, "Spot 0 penumbraExponent");
        assertEquals(Math.sin(Math.toRadians(35.0)), fb.get(sp0 + 15), 1e-3, "Spot 0 sinOuter");

        // Spot 1 (castShadow=false) encodes < -48 in s2.w
        int sp1 = (LightBufferLayout.SPOT_OFFSET + 4) * 4;
        assertTrue(fb.get(sp1 + 11) < -64.0f, "Spot 1 castShadow=false uses -64 offset");

        // Area 0 (Ring, double-sided, priority 450 -> index 0)
        int ar0 = LightBufferLayout.AREA_OFFSET * 4;
        assertEquals(2.0, fb.get(ar0 + 7), 1e-4, "Ring double-sided outerR > 0 (+2.0)");
        assertEquals(1.4, fb.get(ar0 + 15), 1e-4, "Ring shapeParam == +innerR (1.4)");
        assertTrue(fb.get(ar0 + 11) > 0.8f, "Ring Tier-1 shadow + volWeight positive");

        // Area 1 (Rect, priority 300 -> index 1): tangent must be unit-length and orthogonal to normal (0,0,1)
        int ar1 = (LightBufferLayout.AREA_OFFSET + 4) * 4;
        float nx = fb.get(ar1 + 4), ny = fb.get(ar1 + 5), nz = fb.get(ar1 + 6);
        float tx = fb.get(ar1 + 12), ty = fb.get(ar1 + 13), tz = fb.get(ar1 + 14);
        assertEquals(1.0, Math.sqrt(tx * tx + ty * ty + tz * tz), 1e-4, "Rect auto-orthogonalized tangent is unit length");
        assertEquals(0.0, nx * tx + ny * ty + nz * tz, 1e-4, "Rect tangent strictly orthogonal to normal");
        assertEquals(-2.5, fb.get(ar1 + 15), 1e-4, "Rect shapeParam == -halfHeight (-2.5)");

        // Area 2 (Disc, single-sided, priority 200 -> index 2)
        int ar2 = (LightBufferLayout.AREA_OFFSET + 8) * 4;
        assertEquals(-1.2, fb.get(ar2 + 7), 1e-4, "Single-sided Disc encodes negative outerR (-1.2)");
        assertEquals(0.0, fb.get(ar2 + 15), 1e-4, "Disc shapeParam == 0.0");
        assertTrue(fb.get(ar2 + 11) < -64.0f, "Disc castShadow=false encodes < -64");
    }

    @UnitTest
    public void testAbiV20Legacy4KbCompatibilityMode() {
        ByteBuffer legacy4Kb = LightBufferLayout.allocateLegacy4KbDirectBuffer();
        assertEquals(4096, legacy4Kb.capacity(), "Legacy 4 KB buffer capacity == 4096");
        FloatBuffer fb = legacy4Kb.asFloatBuffer();

        LightStagingBuffer st = new LightStagingBuffer();
        st.addPoint(1.0, 2.0, -5.0, 14.0f, 0.3f, 0.7f, 1.0f, 2.0f, 0.5f, true, 0.4f, 200.0);
        st.addSpot(0.0, 4.0, -5.0, 0.0f, -1.0f, 0.0f, 20.0f, 15.0f, 30.0f, 1, 1, 1, 2.0f, 0.4f, 1.0f, true, 0.5f, 300.0);
        st.addRing(0.0, 0.0, -5.0, 0, 1, 0, 1.5f, 1.0f, true, 12.0f, 0.5f, 0.5f, 1.0f, 2.0f, true, 0.5f, 250.0);

        LightBufferLayout.FramePackContext ctx = new LightBufferLayout.FramePackContext();
        ctx.resetForFrame(0, 0, 0, 3, LightBufferLayout.VOXEL_MODE_TOROIDAL_Y8_64, 0, 0, 0, false, 0f, 0f, null, null);
        ctx.abiV20Enabled = false;

        LightBufferLayout.PackResult res = LightBufferLayout.packSoA(fb, st, LightBufferLayout.PackConfig.DEFAULT, ctx);
        assertEquals(1, res.packedPointCount(), "Point light packed in legacy 4 KB mode");
        assertEquals(0, res.packedSpotCount(), "Spot lights omitted cleanly in legacy 4 KB mode");
        assertEquals(0, res.packedAreaCount(), "Area lights omitted cleanly in legacy 4 KB mode");
        assertEquals(1001.0, fb.get(0), 1e-4, "Legacy magic header valid");
        int flags = (int) (fb.get(LightBufferLayout.VOXEL_META1_OFFSET * 4 + 3) + 0.5f);
        assertEquals(0, flags & LightBufferLayout.FEATURE_SPOT_AREA_LIGHTS, "No v2.0 Spot/Area bit in legacy mode");
        assertEquals(0, flags & LightBufferLayout.FEATURE_XZ_COARSE_GRID, "No v2.0 XZ Grid bit in legacy mode");
    }

    @UnitTest
    public void testAbiV20ExtendedScreenTileAndXzCoarseGridOffscreenReflection() {
        // Camera at origin looking down -Z (standard identity MV + 90 deg perspective)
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
        // Point 0: High in sky directly above water (x=0, y=+45, z=-10, r=10) -> strictly above screen frustum!
        st.addPoint(0.0, 45.0, -10.0, 10.0f, 0.2f, 0.8f, 1.0f, 2.0f, 0.5f, false, 0.0f, 500.0);
        // Point 1: Far to the right (x=+120, y=2, z=-10, r=8) -> outside local water cell at (0, -10)
        st.addPoint(120.0, 2.0, -10.0, 8.0f, 1.0f, 0.5f, 0.2f, 2.0f, 0.5f, false, 0.0f, 400.0);
        // Spot 0: Center-screen spotlight shining down on (0, 0, -10)
        st.addSpot(0.0, 5.0, -10.0, 0.0f, -1.0f, 0.0f, 16.0f, 15.0f, 30.0f, 1.0f, 0.9f, 0.5f, 2.5f, 0.4f, 1.0f, true, 0.8f, 450.0);
        // Ring 0: Ground magic circle centered at (0, 0, -10)
        st.addRing(0.0, 0.0, -10.0, 0, 1, 0, 1.8f, 1.2f, true, 14.0f, 0.3f, 0.6f, 1.0f, 2.2f, true, 0.6f, 430.0);

        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        FloatBuffer fb = buf.asFloatBuffer();
        LightBufferLayout.FramePackContext ctx = new LightBufferLayout.FramePackContext();
        ctx.resetForFrame(0, 0, 0, 1, LightBufferLayout.VOXEL_MODE_OFF, 0, 0, 0, true, 1f / 1920f, 1f / 1080f, mv, proj);
        ctx.abiV20Enabled = true;
        ctx.allowXzGridCulling = true;

        LightBufferLayout.PackResult res = LightBufferLayout.packSoA(fb, st, LightBufferLayout.PackConfig.DEFAULT, ctx);
        assertEquals(2, res.packedPointCount(), "Both points packed");
        assertEquals(1, res.packedSpotCount(), "Spot 0 packed");
        assertEquals(1, res.packedAreaCount(), "Ring 0 packed");

        int flags = (int) (fb.get(LightBufferLayout.VOXEL_META1_OFFSET * 4 + 3) + 0.5f);
        assertTrue((flags & LightBufferLayout.FEATURE_EXTENDED_TILE_MASKS) != 0, "Extended tile masks flag set");
        assertTrue((flags & LightBufferLayout.FEATURE_XZ_COARSE_GRID) != 0, "XZ Coarse Grid flag set");

        // High-sky Point 0 (y=+45, r=10 at z=-10 -> minY=35 > frustum top 10) must NOT appear in any screen tile
        int pt0TileHits = 0;
        for (int t = 0; t < LightBufferLayout.TILE_GRID_COUNT; t++) {
            int maskLo = (int) fb.get((LightBufferLayout.TILE_MASK_OFFSET + t) * 4);
            if ((maskLo & 1) != 0) pt0TileHits++;
        }
        assertEquals(0, pt0TileHits, "Off-screen high-sky Point 0 has 0 screen-tile hits");

        // Spot 0 & Ring 0 MUST appear in center screen tile (tx=4, ty=3)
        int centerExtSlot = (LightBufferLayout.EXT_TILE_MASK_OFFSET + 3 * 8 + 4) * 4;
        assertTrue((((int) fb.get(centerExtSlot)) & 1) != 0, "Spot 0 present in center extended tile");
        assertTrue((((int) fb.get(centerExtSlot + 1)) & 1) != 0, "Ring 0 present in center extended tile");

        // Query 6x6 World-XZ Coarse Grid at water surface directly below camera-forward (x=0, z=-10)
        int metaOff = LightBufferLayout.XZ_GRID_META_OFFSET * 4;
        float origX = fb.get(metaOff);
        float origZ = fb.get(metaOff + 1);
        float invCell = fb.get(metaOff + 2);
        assertEquals(6.0, fb.get(metaOff + 3), 1e-4, "XZ Grid dim == 6.0");

        int gx = (int) Math.floor((0.0f - origX) * invCell);
        int gz = (int) Math.floor((-10.0f - origZ) * invCell);
        assertTrue(gx >= 0 && gx < 6 && gz >= 0 && gz < 6, "Water position (0, -10) inside 6x6 XZ grid");
        int cellSlot = (LightBufferLayout.XZ_GRID_OFFSET + (gz * 6 + gx) * 2) * 4;
        int xzPtLo = (int) fb.get(cellSlot);
        int xzSpot = (int) fb.get(cellSlot + 4);
        int xzArea = (int) fb.get(cellSlot + 5);

        assertTrue((xzPtLo & 1) != 0, "Off-screen high-sky Point 0 IS binned into XZ water cell beneath it!");
        assertEquals(0, xzPtLo & 2, "Far-away Point 1 (x=+120) is CULLED from water cell at (0, -10)!");
        assertTrue((xzSpot & 1) != 0, "Spot 0 binned into XZ water cell");
        assertTrue((xzArea & 1) != 0, "Ring 0 binned into XZ water cell");

        // Verify Slot 249 Global Reflection Bounding Sphere tightly encloses all packed lights' reflection spheres
        int rBoundsOff = LightBufferLayout.REFL_BOUNDS_OFFSET * 4;
        float rCx = fb.get(rBoundsOff);
        float rCy = fb.get(rBoundsOff + 1);
        float rCz = fb.get(rBoundsOff + 2);
        float rRadSq = fb.get(rBoundsOff + 3);
        assertTrue(rRadSq > 0.0f, "Global Reflection Bounding Sphere radiusSq populated cleanly");
        float rRad = (float) Math.sqrt(rRadSq);
        float distPt0 = (float) Math.sqrt((0 - rCx) * (0 - rCx) + (45 - rCy) * (45 - rCy) + (-10 - rCz) * (-10 - rCz)) + 22.0f;
        float distPt1 = (float) Math.sqrt((120 - rCx) * (120 - rCx) + (2 - rCy) * (2 - rCy) + (-10 - rCz) * (-10 - rCz)) + 17.6f;
        assertTrue(distPt0 <= rRad + 1e-2f, "Reflection sphere encloses high-sky Point 0 (2.2x reach)");
        assertTrue(distPt1 <= rRad + 1e-2f, "Reflection sphere encloses distant Point 1 (2.2x reach)");
    }

    @UnitTest
    public void testAbiV20HalfFloatFallbackDisablesTilesAndXzGridButKeepsGlobalBounds() {
        float[] id = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
        LightStagingBuffer st = new LightStagingBuffer();
        st.addPoint(0, 2, -6, 12.0f, 1, 1, 1, 2.0f, 0.5f, false, 0.0f, 100.0);
        st.addRing(0, 0, -6, 0, 1, 0, 1.5f, 1.0f, true, 12.0f, 0.3f, 0.7f, 1.0f, 2.0f, false, 0.0f, 90.0);

        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        FloatBuffer fb = buf.asFloatBuffer();
        LightBufferLayout.FramePackContext ctx = new LightBufferLayout.FramePackContext();
        // allowTileCulling=false (RGBA16F fallback) automatically sets allowXzGridCulling=false too
        ctx.resetForFrame(0, 0, 0, 1, LightBufferLayout.VOXEL_MODE_OFF, 0, 0, 0, false, 1f / 1920f, 1f / 1080f, id, id);
        ctx.abiV20Enabled = true;

        LightBufferLayout.packSoA(fb, st, LightBufferLayout.PackConfig.DEFAULT, ctx);
        int flags = (int) (fb.get(LightBufferLayout.VOXEL_META1_OFFSET * 4 + 3) + 0.5f);
        assertEquals(0, flags & LightBufferLayout.FEATURE_TILE_CULLING, "Tile culling off on RGBA16F fallback");
        assertEquals(0, flags & LightBufferLayout.FEATURE_XZ_COARSE_GRID, "XZ grid off on RGBA16F fallback");
        assertEquals(0, flags & LightBufferLayout.FEATURE_EXTENDED_TILE_MASKS, "Extended tiles off on RGBA16F fallback");
        assertTrue((flags & LightBufferLayout.FEATURE_GLOBAL_BOUNDS) != 0, "Global Bounds remains active on RGBA16F");
        assertTrue(fb.get(LightBufferLayout.GLOBAL_BOUNDS_OFFSET * 4 + 3) > 100.0f, "Slot 244 active on RGBA16F");
        assertTrue(fb.get(LightBufferLayout.REFL_BOUNDS_OFFSET * 4 + 3) > 400.0f, "Slot 249 reflection bounds active on RGBA16F");
    }

    @UnitTest
    public void testLiveSceneTestProbeEmitsAllFourAbiV20LightTypes() {
        LiveSceneTestProbe probe = new LiveSceneTestProbe();
        probe.start(0.0, 64.0, 0.0, 0.0, 0.0, -1.0, 40);

        LightStagingBuffer st = new LightStagingBuffer();
        probe.collectLights(0.0, 64.0, 0.0, 0.5f, st);
        assertEquals(1, st.pointCount(), "Probe emits 1 Point Orb");
        assertEquals(1, st.capsuleCount(), "Probe emits 1 Capsule Beam");
        assertEquals(1, st.spotCount(), "Probe emits 1 Sweeping Spot Cone");
        assertEquals(1, st.areaCount(), "Probe emits 1 Ground Magic Circle Ring");

        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        FloatBuffer fb = buf.asFloatBuffer();
        LightBufferLayout.FramePackContext ctx = new LightBufferLayout.FramePackContext();
        ctx.resetForFrame(0.0, 64.0, 0.0, 1, LightBufferLayout.VOXEL_MODE_TOROIDAL_Y8_64, 0, 0, 0, false, 0f, 0f, null, null);
        ctx.abiV20Enabled = true;

        LightBufferLayout.PackResult packed = LightBufferLayout.packSoA(fb, st, LightBufferLayout.PackConfig.DEFAULT, ctx);
        LiveSceneTestProbe.ProbeSummary summary = null;
        for (int t = 0; t < 40; t++) {
            summary = probe.tickAndObserve(packed, true);
        }
        assertNotNull(summary, "Probe completed on final tick");
        assertTrue(summary.passed(), "Probe passed");
        assertTrue(summary.allFourTypesPacked(), "Probe confirmed all 4 ABI v2.0 light types packed");
    }

    @UnitTest
    public void testAbiV20AuditFixesNarrowSpotRectValidationBehindSpotCullingAndProbePartialBudget() {
        // M-1: Ultra-narrow 0.5-deg spotlight must clamp cleanly so cosInner <= 1.0 and dead-center hits 100% intensity
        LightStagingBuffer st = new LightStagingBuffer();
        st.addSpot(0.0, 2.0, -5.0, 0.0f, -1.0f, 0.0f, 20.0f, 0.0f, 0.5f,
                1.0f, 1.0f, 1.0f, 2.0f, 0.2f, 1.0f, true, 0.5f, 500.0);
        // M-4: Shape.RECT with invalid halfHeight (0, <=0.02, NaN) must be rejected by both AreaLightDesc and LightStagingBuffer
        AreaLightDesc badRectZero = AreaLightDesc.rect(0, 1, -5, 0, 1, 0, 1, 0, 0, 1.0f, 0.0f, true, 12.0f, 1, 1, 1, 2.0f, false, 0.0f, 100.0);
        AreaLightDesc badRectNan = AreaLightDesc.rect(0, 1, -5, 0, 1, 0, 1, 0, 0, 1.0f, Float.NaN, true, 12.0f, 1, 1, 1, 2.0f, false, 0.0f, 100.0);
        AreaLightDesc goodRect = AreaLightDesc.rect(0, 1, -5, 0, 1, 0, 1, 0, 0, 1.0f, 0.5f, true, 12.0f, 1, 1, 1, 2.0f, false, 0.0f, 100.0);
        assertFalse(badRectZero.isActive(), "RECT with halfHeight=0 must be inactive");
        assertFalse(badRectNan.isActive(), "RECT with halfHeight=NaN must be inactive");
        assertTrue(goodRect.isActive(), "Valid RECT must be active");

        st.addRect(0, 1, -5, 0, 1, 0, 1, 0, 0, 1.0f, 0.0f, true, 12.0f, 1, 1, 1, 2.0f, false, 0.0f, 100.0);
        st.addRect(0, 1, -5, 0, 1, 0, 1, 0, 0, 1.0f, Float.NaN, true, 12.0f, 1, 1, 1, 2.0f, false, 0.0f, 100.0);
        st.addArea(goodRect);
        assertEquals(1, st.areaCount(), "Only valid RECT accepted into LightStagingBuffer");

        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        FloatBuffer fb = buf.asFloatBuffer();
        LightBufferLayout.FramePackContext ctx = new LightBufferLayout.FramePackContext();
        ctx.resetForFrame(0, 0, 0, 1, LightBufferLayout.VOXEL_MODE_OFF, 0, 0, 0, false, 0f, 0f, null, null);
        ctx.abiV20Enabled = true;

        LightBufferLayout.PackResult res = LightBufferLayout.packSoA(fb, st, LightBufferLayout.PackConfig.DEFAULT, ctx);
        assertEquals(1, res.packedSpotCount(), "Narrow spot packed");
        int sp0 = LightBufferLayout.SPOT_OFFSET * 4;
        float cosOuter = fb.get(sp0 + 7);
        float cosInner = fb.get(sp0 + 12);
        assertTrue(cosOuter <= 0.99986f, "Narrow spot cosOuter leaves headroom below 1.0, got " + cosOuter);
        assertTrue(cosInner <= 1.0f && cosInner > cosOuter, "cosInner <= 1.0 and > cosOuter, got " + cosInner);
        float deadCenterRaw = Math.min(1.0f, Math.max(0.0f, (1.0f - cosOuter) / Math.max(cosInner - cosOuter, 1.0e-4f)));
        assertEquals(1.0, deadCenterRaw, 1e-4, "Dead-center ray reaches 100% cone intensity");

        // M-3: Behind-camera spotlight pointing AWAY (+Z) must be culled; behind-camera spotlight pointing FORWARD (-Z) into water must be kept
        float aspect = 16.0f / 9.0f, near = 0.05f, far = 256.0f, f = 1.0f;
        float[] proj = new float[16];
        proj[0] = f / aspect; proj[5] = f;
        proj[10] = (far + near) / (near - far); proj[11] = -1.0f;
        proj[14] = (2.0f * far * near) / (near - far);
        float[] mv = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};

        st.clear();
        // Behind camera at z=+10 pointing AWAY (+Z): reflection cone entirely behind camera [10..32] -> MUST be culled!
        st.addSpot(0.0, 2.0, 10.0, 0.0f, 0.0f, 1.0f, 10.0f, 15.0f, 30.0f, 1, 0.5f, 0.2f, 2.0f, 0.2f, 1.0f, false, 0.0f, 500.0);
        // Behind camera at z=+18 pointing FORWARD (-Z): reflection reaches z=18-22=-4 in front of camera -> MUST be kept!
        st.addSpot(0.0, 4.0, 18.0, 0.0f, 0.0f, -1.0f, 10.0f, 15.0f, 30.0f, 0.2f, 0.8f, 1.0f, 2.0f, 0.2f, 1.0f, false, 0.0f, 400.0);
        // L-1 / Low #8: Behind-camera reflection cull aligned with exact GLSL cutoffs (zero dead band):
        // Capsule maxR=10 -> cutoff = 2.4 * 10 = 24.0: z=+23.5 kept, z=+25.0 culled!
        st.addCapsule(0.0, 2.0, 23.5, 0.0, 6.0, 24.0, 10.0f, 0.3f, 0.5f, 0.8f, 1.0f, 2.0f, false, false, 0.0f, 300.0);
        st.addCapsule(0.0, 2.0, 25.0, 0.0, 6.0, 26.0, 10.0f, 0.3f, 0.5f, 0.8f, 1.0f, 2.0f, false, false, 0.0f, 290.0);
        // Point maxR=10 -> cutoff = 2.2 * 10 = 22.0: z=+21.5 kept, z=+22.5 culled!
        st.addPoint(0.0, 2.0, 21.5, 10.0f, 0.4f, 0.8f, 1.0f, 2.0f, 0.3f, false, 0.0f, 280.0);
        st.addPoint(0.0, 2.0, 22.5, 10.0f, 0.4f, 0.8f, 1.0f, 2.0f, 0.3f, false, 0.0f, 270.0);
        // Area maxR=10, shapeR=2.0 -> cutoff = 2.2 * 10 + 2.0 = 24.0: z=+23.5 kept, z=+24.5 culled!
        st.addRing(0.0, 1.0, 23.5, 0, 1, 0, 2.0f, 1.2f, true, 10.0f, 0.3f, 0.7f, 1.0f, 2.0f, false, 0.0f, 260.0);
        st.addRing(0.0, 1.0, 24.5, 0, 1, 0, 2.0f, 1.2f, true, 10.0f, 0.3f, 0.7f, 1.0f, 2.0f, false, 0.0f, 250.0);

        ctx.resetForFrame(0, 0, 0, 2, LightBufferLayout.VOXEL_MODE_OFF, 0, 0, 0, true, 1f / 1920f, 1f / 1080f, mv, proj);
        ctx.abiV20Enabled = true;
        LightBufferLayout.PackResult cullRes = LightBufferLayout.packSoA(fb, st, LightBufferLayout.PackConfig.DEFAULT, ctx);
        assertEquals(1, cullRes.packedSpotCount(), "Away-facing behind-camera spot culled; forward-reflecting spot kept");
        assertEquals(18.0, fb.get(LightBufferLayout.SPOT_OFFSET * 4 + 2), 1e-3, "Kept spot is the forward-reflecting z=+18 spotlight");
        assertEquals(1, cullRes.packedCapsuleCount(), "Behind-camera capsule aligned with GLSL 2.4x cutoff (23.5 kept, 25.0 culled)");
        assertEquals(23.5, fb.get(LightBufferLayout.CAPSULE_OFFSET * 4 + 2), 1e-3, "Kept capsule is z=+23.5");
        assertEquals(1, cullRes.packedPointCount(), "Behind-camera point aligned with GLSL 2.2x cutoff (21.5 kept, 22.5 culled)");
        assertEquals(21.5, fb.get(LightBufferLayout.POINT_OFFSET * 4 + 2), 1e-3, "Kept point is z=+21.5");
        assertEquals(1, cullRes.packedAreaCount(), "Behind-camera area aligned with GLSL 2.2x+shapeR cutoff (23.5 kept, 24.5 culled)");
        assertEquals(23.5, fb.get(LightBufferLayout.AREA_OFFSET * 4 + 2), 1e-3, "Kept area is z=+23.5");

        // L-2: ProbeSummary.passed() succeeds when Point/Capsule budgets are 0 but Spot/Area are active
        LiveSceneTestProbe.ProbeSummary spotAreaOnly = new LiveSceneTestProbe.ProbeSummary(20, false, false, true, true, true);
        assertTrue(spotAreaOnly.passed(), "Probe passed when Spot+Area are active even if Point/Capsule budgets are 0");
        assertFalse(spotAreaOnly.allFourTypesPacked(), "allFourTypesPacked still strictly requires all 4 light types");
    }

    @UnitTest
    public void testLightColorSrgbToLinearAndRoundTrip() {
        assertEquals(0.0, LightColor.srgbByteToLinear(0), 1e-6, "Black linear == 0");
        assertEquals(1.0, LightColor.srgbByteToLinear(255), 1e-6, "White linear == 1");
        assertEquals(0.0, LightColor.srgbByteToLinear(-10), 1e-6, "Negative clamped to 0");
        assertEquals(1.0, LightColor.srgbByteToLinear(999), 1e-6, "Over-255 clamped to 1");
        assertEquals(0.0, LightColor.srgbChannelToLinear(Float.NaN), 1e-6, "NaN sanitized to 0");

        // Mid-gray 0x80 (~0.502 sRGB) must linearize to ~0.21586 (exact IEC 61966-2-1, NOT raw 0.50)
        assertEquals(0.21586, LightColor.redFromSrgb(0x800000), 1e-4, "sRGB 0x80 -> ~0.21586 linear");
        // Alpha byte in 0xAARRGGBB must be ignored cleanly
        assertEquals(LightColor.redFromSrgb(0x38D4FF), LightColor.redFromSrgb(0xAA38D4FF), 1e-6, "Alpha byte ignored");
        assertEquals(LightColor.greenFromSrgb(0x38D4FF), LightColor.srgbByteToLinear(0xD4), 1e-6, "Green channel LUT match");
        assertEquals(LightColor.blueFromSrgb(0x38D4FF), LightColor.srgbByteToLinear(0xFF), 1e-6, "Blue channel LUT match");

        // Exact round-trip across all 256 byte values
        for (int v = 0; v < 256; v++) {
            float lin = LightColor.srgbByteToLinear(v);
            int hex = LightColor.linearToSrgbHex(lin, lin, lin);
            assertEquals(v, (hex >>> 16) & 0xFF, "Round-trip sRGB byte " + v);
        }
    }

    @UnitTest
    public void testZeroGcFluentBuildersAndSimpleOverloads() {
        LightStagingBuffer st = new LightStagingBuffer();

        // Verify pooled Zero-GC builder reuse (same object identity on consecutive calls)
        LightBuilders.PointBuilder pb1 = st.point();
        pb1.pos(1.0, 2.0, -5.0).radius(18.0f).colorSrgb(0x38D4FF).intensity(2.2f)
                .softRadius(0.5f).shadow(true).volumetric(0.8f).priority(LightPriority.SPELL).emit();
        pb1.emit(); // Second emit on already-emitted builder must be a safe no-op!
        LightBuilders.PointBuilder pb2 = st.point();
        assertTrue(pb1 == pb2, "LightStagingBuffer reuses exact same PointBuilder instance (0 GC)");
        pb2.pos(3.0, 2.0, -5.0).colorRgb(255, 128, 0).emit();

        st.capsule().from(0, 0, -6).to(0, 5, -6).radius(16.0f).colorSrgb(0x9944FF).intensity(2.5f).shadow(true).emit();
        st.spot().pos(-2, 4, -5).dir(0, -1, 0).cone(12f, 28f).colorSrgb(0xFFC857).intensity(3.0f).penumbra(1.4f).emit();
        st.ring().pos(0, 0.2, -5).ring(1.8f, 1.2f).radius(14.0f).colorSrgb(0x40B8FF).intensity(2.0f).emit();
        st.disc().pos(2, 0.2, -5).disc(1.0f).singleSided().colorLinear(0.8f, 0.9f, 1.0f).emit();
        st.rect().pos(-2, 2, -6).normal(0, 0, 1).tangent(1, 0, 0).rect(1.5f, 2.0f).colorSrgb(0xFF55AA).emit();

        assertEquals(2, st.pointCount(), "2 fluent points emitted (double-emit ignored)");
        assertEquals(1, st.capsuleCount(), "1 fluent capsule emitted");
        assertEquals(1, st.spotCount(), "1 fluent spot emitted");
        assertEquals(3, st.areaCount(), "3 fluent areas (ring+disc+rect) emitted");

        // Verify simple sRGB overloads on LightCollectorSink
        st.clear();
        st.addPoint(1, 2, -4, 12.0f, 0xFF8800, 1.8f);
        st.addPoint(2, 2, -4, 14.0f, 0x00CCFF, 2.0f, true);
        st.addCapsule(0, 0, -6, 0, 4, -6, 16.0f, 0xAA44FF, 2.2f);
        st.addSpot(0, 4, -5, 0, -1, 0, 20.0f, 30.0f, 0xFFEE88, 2.6f);
        st.addRing(0, 0.1, -5, 1.6f, 1.1f, 14.0f, 0x33AAFF, 2.0f);
        st.addDisc(1, 0.1, -5, 1.0f, 12.0f, 0xFFFFFF, 1.5f);
        st.addRect(0, 2, -6, 0, 0, 1, 1.2f, 1.8f, 14.0f, 0xFF66CC, 2.0f);

        assertEquals(2, st.pointCount(), "Simple addPoint overloads accepted");
        assertEquals(1, st.capsuleCount(), "Simple addCapsule overload accepted");
        assertEquals(1, st.spotCount(), "Simple addSpot overload accepted");
        assertEquals(3, st.areaCount(), "Simple addRing/addDisc/addRect overloads accepted");

        // Custom LightCollectorSink (non-LightStagingBuffer) also supports Fluent Builders via ThreadLocal pool
        List<PointLightDesc> customPts = new ArrayList<>();
        LightCollectorSink customSink = new LightCollectorSink() {
            @Override public void addPoint(PointLightDesc light) { customPts.add(light); }
            @Override public void addCapsule(CapsuleLightDesc light) {}
        };
        customSink.point().pos(4, 5, -6).radius(15.0f).colorSrgb(0x808080).intensity(1.5f).emit();
        assertEquals(1, customPts.size(), "Custom sink received fluent PointLightDesc");
        assertEquals(LightColor.srgbByteToLinear(0x80), customPts.get(0).r(), 1e-5, "sRGB converted to linear in fluent builder");
    }

    @UnitTest
    public void testFairPriorityPreventsDistantPriorityScoreWar() {
        // Greedy Mod A tries to cheat with priority=500,000 from 80 blocks away;
        // Polite Mod B shines a modest priority=50 flashlight 3 blocks in front of the camera.
        double greedyFar = LightBufferLayout.computeFairPriority(500_000.0, 80.0f, 16.0f);
        double politeClose = LightBufferLayout.computeFairPriority(50.0, 3.0f, 16.0f);
        assertTrue(politeClose > greedyFar,
                "Nearby polite light (" + politeClose + ") must defeat faraway greedy 500k light (" + greedyFar + ")");

        // At equal distance, strict monotonic priority ordering is preserved (even above MAX_PUBLIC_PRIORITY)
        double p1 = LightBufferLayout.computeFairPriority(LightPriority.AMBIENT, 8.0f, 16.0f);
        double p2 = LightBufferLayout.computeFairPriority(LightPriority.SPELL, 8.0f, 16.0f);
        double p3 = LightBufferLayout.computeFairPriority(LightPriority.HERO, 8.0f, 16.0f);
        double p4 = LightBufferLayout.computeFairPriority(5000.0, 8.0f, 16.0f);
        double p5 = LightBufferLayout.computeFairPriority(500_000.0, 8.0f, 16.0f);
        assertTrue(p1 < p2 && p2 < p3 && p3 < p4 && p4 < p5, "Strict monotonic ordering at equal distance");

        // End-to-end pack check: budget maxActivePoints=1 & maxShadowLights=1 -> Mod B wins over Greedy Mod A!
        LightStagingBuffer st = new LightStagingBuffer();
        st.addPoint(0.0, 2.0, -80.0, 16.0f, 1, 0, 0, 2.0f, 0.4f, true, 1.0f, 500_000.0); // Greedy far Mod A
        st.addPoint(0.0, 1.0, -3.0, 16.0f, 0, 1, 1, 2.0f, 0.4f, true, 1.0f, 50.0);       // Polite close Mod B

        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        FloatBuffer fb = buf.asFloatBuffer();
        LightBufferLayout.PackConfig tightCfg = new LightBufferLayout.PackConfig(1, 0, 1, 1, 10, 1.0f, 1.0f, 1.0f, 0, 0);
        LightBufferLayout.PackResult res = LightBufferLayout.packSoA(fb, st, tightCfg, null);
        assertEquals(1, res.packedPointCount(), "Single point slot packed");
        assertEquals(-3.0, fb.get(LightBufferLayout.POINT_OFFSET * 4 + 2), 1e-3,
                "Polite nearby Mod B (z=-3) won the slot over greedy 80-block-away Mod A!");
    }

    @UnitTest
    public void testApiIntrospectionAndOncePerProviderFaultDiagnostics() {
        assertEquals("1.1.0", ArcaneLightApi.getApiVersion(), "API version == 1.1.0");
        assertEquals("2.0", ArcaneLightApi.getAbiVersion(), "ABI version == 2.0");
        assertTrue(ArcaneLightApi.isAbiV20Supported(), "ABI v2.0 supported");
        assertTrue(ArcaneLightApi.supportsSpotAndAreaLights(), "Spot & Area lights supported");

        ArcaneLightApi.clearProviders();
        final int[] errorCallbacks = {0};
        final int[] healthyCalls = {0};
        try {
            ArcaneLightApi.setErrorHandler((prov, err) -> errorCallbacks[0]++);
            LightProvider buggy = (cx, cy, cz, pt, sink) -> {
                throw new NullPointerException("simulated mod bug");
            };
            LightProvider healthy = (cx, cy, cz, pt, sink) -> healthyCalls[0]++;
            ArcaneLightApi.registerProvider(buggy);
            ArcaneLightApi.registerProvider(healthy);

            LightStagingBuffer st = new LightStagingBuffer();
            for (int f = 0; f < 5; f++) {
                ArcaneLightApi.collectAll(0, 0, 0, 0.5f, st);
            }
            assertEquals(1, errorCallbacks[0], "Identical provider fault reported strictly ONCE (zero per-frame log spam)");
            assertEquals(5, healthyCalls[0], "Healthy sibling provider still invoked on all 5 frames");

            ArcaneLightApi.clearReportedProviderErrors();
            ArcaneLightApi.collectAll(0, 0, 0, 0.5f, st);
            assertEquals(2, errorCallbacks[0], "After clearReportedProviderErrors(), fault is reported once again");
        } finally {
            ArcaneLightApi.setErrorHandler(null);
            ArcaneLightApi.clearProviders();
        }
    }

    @UnitTest
    public void testH3NanInfAndHugeCoordSanitizationInFairPriorityAndPackSoA() {
        // 1. computeFairPriority handles NaN / +/-Inf / negative distToCam & reachRadius -> finite >= 0
        double[] edgeScores = {
                LightBufferLayout.computeFairPriority(100.0, Float.NaN, 16.0f),
                LightBufferLayout.computeFairPriority(100.0, Float.POSITIVE_INFINITY, 16.0f),
                LightBufferLayout.computeFairPriority(100.0, Float.NEGATIVE_INFINITY, 16.0f),
                LightBufferLayout.computeFairPriority(100.0, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY),
                LightBufferLayout.computeFairPriority(100.0, 10.0f, Float.NaN),
                LightBufferLayout.computeFairPriority(100.0, 10.0f, Float.POSITIVE_INFINITY),
                LightBufferLayout.computeFairPriority(100.0, 10.0f, Float.NEGATIVE_INFINITY),
                LightBufferLayout.computeFairPriority(100.0, -5.0f, -10.0f),
                LightBufferLayout.computeFairPriority(Double.NaN, Float.NaN, Float.NaN),
                LightBufferLayout.computeFairPriority(Double.POSITIVE_INFINITY, 5.0f, 16.0f)
        };
        for (int i = 0; i < edgeScores.length; i++) {
            assertTrue(Double.isFinite(edgeScores[i]) && edgeScores[i] >= 0.0,
                    "computeFairPriority edge case #" + i + " must be finite >= 0, got " + edgeScores[i]);
        }
        assertEquals(0.0, edgeScores[0], 1e-9, "NaN distToCam -> 0");
        assertEquals(0.0, edgeScores[1], 1e-9, "+Inf distToCam -> 0");
        assertEquals(0.0, edgeScores[3], 1e-9, "(+Inf, +Inf) -> 0 (never NaN)");
        assertEquals(100.0, edgeScores[7], 1e-6, "Negative dist clamped to 0, negative reach clamped to DEFAULT_FAIR_RANGE");

        // 2. Staged lights with |coord - cam| > Float.MAX_VALUE (cast to +/-Inf) are skipped cleanly
        //    and capsules with huge finite coords (>= 1e19) compute originToSegmentDist in double without NaN.
        float aspect = 16.0f / 9.0f, near = 0.05f, far = 256.0f, f = 1.0f;
        float[] proj = new float[16];
        proj[0] = f / aspect; proj[5] = f;
        proj[10] = (far + near) / (near - far); proj[11] = -1.0f;
        proj[14] = (2.0f * far * near) / (near - far);
        float[] mv = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};

        LightStagingBuffer st = new LightStagingBuffer();
        st.addPoint(1.0e300, 0.0, -10.0, 12.0f, 1, 1, 1, 2.0f, 0.3f, true, 0.5f, 900.0);  // overflows float relX -> skipped
        st.addPoint(0.0, 1.0, -8.0, 12.0f, 0.3f, 0.8f, 1.0f, 2.0f, 0.3f, true, 0.5f, 100.0);
        st.addCapsule(1.0e300, 0.0, -10.0, 0.0, 0.0, -10.0, 14.0f, 0.3f, 1, 1, 1, 2.0f, false, true, 0.8f, 900.0); // skipped
        st.addCapsule(1.0e19, 0.0, -10.0, -1.0e19, 0.0, -10.0, 14.0f, 0.3f, 0.5f, 0.8f, 1.0f, 2.0f, false, true, 0.8f, 200.0); // double lenSq safe!
        st.addSpot(1.0e300, 2.0, -5.0, 0, -1, 0, 20.0f, 15.0f, 30.0f, 1, 1, 1, 2.0f, 0.3f, 1.0f, true, 0.5f, 900.0); // skipped
        st.addSpot(0.0, 3.0, -6.0, 0, -1, 0, 16.0f, 15.0f, 30.0f, 1, 0.9f, 0.5f, 2.0f, 0.3f, 1.0f, true, 0.5f, 120.0);
        st.addRing(1.0e300, 0.0, -5.0, 0, 1, 0, 2.0f, 1.2f, true, 14.0f, 1, 1, 1, 2.0f, true, 0.5f, 900.0); // skipped
        st.addRing(0.0, 0.5, -5.0, 0, 1, 0, 1.5f, 1.0f, true, 12.0f, 0.4f, 0.7f, 1.0f, 2.0f, true, 0.5f, 110.0);

        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        FloatBuffer fb = buf.asFloatBuffer();
        LightBufferLayout.FramePackContext ctx = new LightBufferLayout.FramePackContext();
        ctx.resetForFrame(0, 0, 0, 1, LightBufferLayout.VOXEL_MODE_OFF, 0, 0, 0, true, 1f / 1920f, 1f / 1080f, mv, proj);

        LightBufferLayout.PackResult res = LightBufferLayout.packSoA(fb, st, LightBufferLayout.PackConfig.DEFAULT, ctx);
        assertEquals(1, res.packedPointCount(), "Inf relX point skipped; 1 valid point packed");
        assertEquals(1, res.packedCapsuleCount(), "Inf relX capsule skipped; 1e19 double-safe capsule packed");
        assertEquals(1, res.packedSpotCount(), "Inf relX spot skipped; 1 valid spot packed");
        assertEquals(1, res.packedAreaCount(), "Inf relX area skipped; 1 valid area packed");

        // Entire 2048-float GPU buffer (including Slot 244, Slot 249, Tiles, XZ Grid) must contain ZERO NaN/Inf!
        for (int i = 0; i < LightBufferLayout.TOTAL_FLOAT_COUNT; i++) {
            float v = fb.get(i);
            assertTrue(Float.isFinite(v), "Packed GPU buffer float[" + i + "] must be finite, got " + v);
        }
    }

    @UnitTest
    public void testM1SpotAndAreaFairPriorityNoDoubleCredit() {
        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        FloatBuffer fb = buf.asFloatBuffer();
        LightBufferLayout.PackConfig oneShadowCfg = new LightBufferLayout.PackConfig(16, 8, 1, 1, 10, 1.0f, 1.0f, 1.0f, 8, 8);

        // 1. Sideways 45-deg Spot at (0,0,-45) maxR=30 vs Point at (0,0,-45) maxR=30, equal priority=120:
        //    Point MUST win (previously Spot double-credited maxR and scored 2.53x higher!).
        LightStagingBuffer st = new LightStagingBuffer();
        st.addPoint(0.0, 0.0, -45.0, 30.0f, 1, 1, 1, 2.0f, 0.4f, true, 0.8f, 120.0);
        st.addSpot(0.0, 0.0, -45.0, 1.0f, 0.0f, 0.0f, 30.0f, 20.0f, 45.0f, 1, 1, 1, 2.0f, 0.35f, 1.0f, true, 0.8f, 120.0);
        LightBufferLayout.packSoA(fb, st, oneShadowCfg, null);
        assertTrue(fb.get((LightBufferLayout.POINT_OFFSET + 1) * 4 + 3) > 0.0f,
                "Point at same distance beats sideways Spot for shadow slot (no coneR double-credit)");
        assertTrue(fb.get((LightBufferLayout.SPOT_OFFSET + 2) * 4 + 3) < 0.0f,
                "Sideways Spot does not steal shadow slot from equal-distance Point");

        // 2. Distant 60-deg Spot at (0,0,-70) maxR=40 pointing +Z (priority 120) vs nearby Point at (0,0,-25) maxR=16 (priority 80):
        //    Nearby Point MUST win (previously Spot scored 117 vs Point 73!).
        st.clear();
        st.addPoint(0.0, 0.0, -25.0, 16.0f, 1, 1, 1, 2.0f, 0.4f, true, 0.8f, 80.0);
        st.addSpot(0.0, 0.0, -70.0, 0.0f, 0.0f, 1.0f, 40.0f, 30.0f, 60.0f, 1, 1, 1, 2.0f, 0.35f, 1.0f, true, 0.8f, 120.0);
        LightBufferLayout.packSoA(fb, st, oneShadowCfg, null);
        assertTrue(fb.get((LightBufferLayout.POINT_OFFSET + 1) * 4 + 3) > 0.0f,
                "Nearby Point (z=-25, p=80) beats distant forward Spot (z=-70, p=120)");

        // 3. Area light at (0,0,-60) outerR=10, maxR=20 (effR=30) vs slightly closer Point at (0,0,-59) maxR=30:
        //    Point MUST win (no double subtraction of shapeR from Area distToCam!).
        st.clear();
        st.addPoint(0.0, 0.0, -59.0, 30.0f, 1, 1, 1, 2.0f, 0.4f, true, 0.8f, 120.0);
        st.addDisc(0.0, 0.0, -60.0, 0, 1, 0, 10.0f, true, 20.0f, 1, 1, 1, 2.0f, true, 0.8f, 120.0);
        LightBufferLayout.packSoA(fb, st, oneShadowCfg, null);
        assertTrue(fb.get((LightBufferLayout.POINT_OFFSET + 1) * 4 + 3) > 0.0f,
                "Closer Point (z=-59, maxR=30) beats farther Area (z=-60, effR=30) without shapeR double-credit");
    }

    @UnitTest
    public void testM2BoundedAsymptoticPriorityCapDefeatsDoubleMaxValue() {
        double s1000 = LightBufferLayout.computeFairPriority(1000.0, 0.0f, 16.0f);
        double s5000 = LightBufferLayout.computeFairPriority(5000.0, 0.0f, 16.0f);
        double s500k = LightBufferLayout.computeFairPriority(500_000.0, 0.0f, 16.0f);
        double s1e9 = LightBufferLayout.computeFairPriority(1.0e9, 0.0f, 16.0f);
        double sMax = LightBufferLayout.computeFairPriority(Double.MAX_VALUE, 0.0f, 16.0f);

        assertTrue(s1000 < s5000 && s5000 < s500k && s500k < s1e9 && s1e9 < sMax,
                "Strictly monotonic bounded cap across 1000 < 5000 < 500k < 1e9 < Double.MAX_VALUE");
        assertTrue(sMax <= 1500.0 + 1.0e-6, "Asymptote bounded <= 1500.0 even at Double.MAX_VALUE, got " + sMax);

        double maxAt80m = LightBufferLayout.computeFairPriority(Double.MAX_VALUE, 80.0f, 16.0f);
        double modestAt3m = LightBufferLayout.computeFairPriority(50.0, 3.0f, 16.0f);
        assertTrue(modestAt3m > maxAt80m,
                "priority=50 at 3m (" + modestAt3m + ") must defeat Double.MAX_VALUE at 80m (" + maxAt80m + ")");

        // End-to-end pack check: Double.MAX_VALUE at z=-80 loses single point slot to priority=50 at z=-3
        LightStagingBuffer st = new LightStagingBuffer();
        st.addPoint(0.0, 0.0, -80.0, 16.0f, 1, 0, 0, 2.0f, 0.4f, true, 1.0f, Double.MAX_VALUE);
        st.addPoint(0.0, 0.0, -3.0, 16.0f, 0, 1, 1, 2.0f, 0.4f, true, 1.0f, 50.0);
        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        FloatBuffer fb = buf.asFloatBuffer();
        LightBufferLayout.PackConfig tightCfg = new LightBufferLayout.PackConfig(1, 0, 1, 1, 10, 1.0f, 1.0f, 1.0f, 0, 0);
        LightBufferLayout.packSoA(fb, st, tightCfg, null);
        assertEquals(-3.0, fb.get(LightBufferLayout.POINT_OFFSET * 4 + 2), 1e-3,
                "Modest nearby light wins slot over Double.MAX_VALUE at 80m");
    }

    @UnitTest
    public void testM3BehindCameraLightsNeverStealVolumetricBudgetOrSlot246() {
        float aspect = 16.0f / 9.0f, near = 0.05f, far = 256.0f, f = 1.0f;
        float[] proj = new float[16];
        proj[0] = f / aspect; proj[5] = f;
        proj[10] = (far + near) / (near - far); proj[11] = -1.0f;
        proj[14] = (2.0f * far * near) / (near - far);
        float[] mv = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};

        LightStagingBuffer st = new LightStagingBuffer();
        // 4 behind-camera reflection-only HERO lights (400 * 0.25 = 100 > forward EFFECT 60!)
        st.addPoint(0.0, 0.0, 15.0, 10.0f, 1, 0.2f, 0.2f, 2.0f, 0.3f, false, 1.5f, LightPriority.HERO);
        st.addCapsule(0.0, 0.0, 15.0, 0.0, 4.0, 15.0, 10.0f, 0.3f, 1, 0.2f, 0.2f, 2.0f, false, false, 1.5f, LightPriority.HERO);
        st.addSpot(0.0, 2.0, 18.0, 0.0f, 0.0f, -1.0f, 10.0f, 15.0f, 30.0f, 1, 0.2f, 0.2f, 2.0f, 0.2f, 1.0f, false, 1.5f, LightPriority.HERO);
        st.addRing(0.0, 0.0, 16.0, 0, 1, 0, 2.0f, 1.2f, true, 10.0f, 1, 0.2f, 0.2f, 2.0f, false, 1.5f, LightPriority.HERO);

        // 4 forward visible EFFECT lights (priority 60)
        st.addPoint(0.0, 0.0, -10.0, 10.0f, 0.2f, 0.8f, 1.0f, 2.0f, 0.3f, false, 0.7f, LightPriority.EFFECT);
        st.addCapsule(2.0, 0.0, -10.0, 2.0, 4.0, -10.0, 10.0f, 0.3f, 0.2f, 0.8f, 1.0f, 2.0f, false, false, 0.8f, LightPriority.EFFECT);
        st.addSpot(-2.0, 4.0, -10.0, 0.0f, -1.0f, 0.0f, 12.0f, 15.0f, 30.0f, 0.2f, 0.8f, 1.0f, 2.0f, 0.2f, 1.0f, false, 0.9f, LightPriority.EFFECT);
        st.addRing(0.0, 0.0, -10.0, 0, 1, 0, 1.5f, 1.0f, true, 10.0f, 0.2f, 0.8f, 1.0f, 2.0f, false, 0.6f, LightPriority.EFFECT);

        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        FloatBuffer fb = buf.asFloatBuffer();
        LightBufferLayout.FramePackContext ctx = new LightBufferLayout.FramePackContext();
        ctx.resetForFrame(0, 0, 0, 1, LightBufferLayout.VOXEL_MODE_OFF, 0, 0, 0, true, 1f / 1920f, 1f / 1080f, mv, proj);

        LightBufferLayout.PackConfig cfg = new LightBufferLayout.PackConfig(16, 8, 6, 4, 10, 1.0f, 1.0f, 1.0f, 8, 8);
        LightBufferLayout.PackResult res = LightBufferLayout.packSoA(fb, st, cfg, ctx);

        assertEquals(2, res.packedPointCount(), "Both reflection behind-cam and forward points packed");
        assertEquals(2, res.packedCapsuleCount(), "Both behind-cam and forward capsules packed");
        assertEquals(2, res.packedSpotCount(), "Both behind-cam and forward spots packed");
        assertEquals(2, res.packedAreaCount(), "Both behind-cam and forward areas packed");
        assertEquals(4, res.volumetricLightCount(), "All 4 volumetric grants go exclusively to forward visible lights");

        // Slot 246: behind-camera HERO point (packed first because 400*0.25 > 60) gets 0.0; forward point gets 0.7
        int pv = LightBufferLayout.POINT_VOL_WEIGHTS_OFFSET * 4;
        assertEquals(15.0, fb.get(LightBufferLayout.POINT_OFFSET * 4 + 2), 1e-3, "Behind-cam HERO point sorted at index 0");
        assertEquals(0.0, fb.get(pv), 1e-5, "Behind-camera point gets 0 volumetric weight in Slot 246.x");
        assertEquals(0.7, fb.get(pv + 1), 1e-4, "Forward visible point preserves 0.7 volumetric weight in Slot 246.y");

        // Capsule, Spot, Area: behind-camera ones have zero encoded volumetric weight (-(0 + eps + 64) == -64.001)
        for (int c = 0; c < 2; c++) {
            float cz = fb.get((LightBufferLayout.CAPSULE_OFFSET + c * 3) * 4 + 2);
            float cw = fb.get((LightBufferLayout.CAPSULE_OFFSET + c * 3 + 2) * 4 + 3);
            if (cz > 0.0f) {
                assertEquals(-64.001, cw, 1e-3, "Behind-cam capsule denied volumetric grant");
            } else {
                assertEquals(-64.801, cw, 1e-3, "Forward capsule received 0.8 volumetric grant");
            }
        }
        for (int s = 0; s < 2; s++) {
            float sz = fb.get((LightBufferLayout.SPOT_OFFSET + s * 4) * 4 + 2);
            float sw = fb.get((LightBufferLayout.SPOT_OFFSET + s * 4 + 2) * 4 + 3);
            if (sz > 0.0f) {
                assertEquals(-64.001, sw, 1e-3, "Behind-cam spot denied volumetric grant");
            } else {
                assertEquals(-64.901, sw, 1e-3, "Forward spot received 0.9 volumetric grant");
            }
        }
        for (int a = 0; a < 2; a++) {
            float az = fb.get((LightBufferLayout.AREA_OFFSET + a * 4) * 4 + 2);
            float aw = fb.get((LightBufferLayout.AREA_OFFSET + a * 4 + 2) * 4 + 3);
            if (az > 0.0f) {
                assertEquals(-64.001, aw, 1e-3, "Behind-cam area denied volumetric grant");
            } else {
                assertEquals(-64.601, aw, 1e-3, "Forward area received 0.6 volumetric grant");
            }
        }
    }

    @UnitTest
    public void testM4DoubleNormGramSchmidtZeroRgbFilterAndColorInfinity() {
        // 1. Huge Spot dir & Area normal/tangent overflow protection (no NaN, unit length, orthogonal)
        LightStagingBuffer st = new LightStagingBuffer();
        st.addSpot(0, 2, -5, 3.0e38f, -3.0e38f, 0.0f, 18.0f, 10.0f, 30.0f,
                1.0f, 0.9f, 0.8f, 2.0f, 0.3f, 1.0f, false, 0.0f, 200.0);
        // Huge collinear tangent (3e38, 3e38, 0) against (0.7071, 0.7071, 0) — previously produced NaN!
        st.addRect(0, 2, -6, 0.70710678f, 0.70710678f, 0.0f, 3.0e38f, 3.0e38f, 0.0f,
                1.5f, 1.0f, true, 12.0f, 0.5f, 0.8f, 1.0f, 2.0f, false, 0.0f, 300.0);
        // Huge normal (3e38, 3e38, 0) with large nearly-collinear tangent (1e10, 1e10, 0)
        st.addRect(2, 2, -6, 3.0e38f, 3.0e38f, 0.0f, 1.0e10f, 1.0e10f, 0.0f,
                1.5f, 1.0f, true, 12.0f, 0.5f, 0.8f, 1.0f, 2.0f, false, 0.0f, 250.0);

        assertEquals(1, st.spotCount(), "Huge-dir spot accepted cleanly");
        assertEquals(2, st.areaCount(), "Huge-tangent and huge-normal rects accepted cleanly");

        ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
        FloatBuffer fb = buf.asFloatBuffer();
        LightBufferLayout.packSoA(fb, st, LightBufferLayout.PackConfig.DEFAULT, null);

        int sp0 = LightBufferLayout.SPOT_OFFSET * 4;
        float sdx = fb.get(sp0 + 4), sdy = fb.get(sp0 + 5), sdz = fb.get(sp0 + 6);
        assertEquals(1.0, Math.sqrt(sdx * sdx + sdy * sdy + sdz * sdz), 1e-4, "Huge-dir spot normalized to unit length");
        assertEquals(0.70710678, sdx, 1e-4, "Spot dirX exact");
        assertEquals(-0.70710678, sdy, 1e-4, "Spot dirY exact");

        for (int a = 0; a < 2; a++) {
            int base = (LightBufferLayout.AREA_OFFSET + a * 4) * 4;
            float nx = fb.get(base + 4), ny = fb.get(base + 5), nz = fb.get(base + 6);
            float tx = fb.get(base + 12), ty = fb.get(base + 13), tz = fb.get(base + 14);
            assertTrue(Float.isFinite(nx) && Float.isFinite(ny) && Float.isFinite(nz), "Area " + a + " normal finite");
            assertTrue(Float.isFinite(tx) && Float.isFinite(ty) && Float.isFinite(tz), "Area " + a + " tangent finite");
            assertEquals(1.0, Math.sqrt(nx * nx + ny * ny + nz * nz), 1e-4, "Area " + a + " normal unit length");
            assertEquals(1.0, Math.sqrt(tx * tx + ty * ty + tz * tz), 1e-4, "Area " + a + " tangent unit length");
            assertEquals(0.0, nx * tx + ny * ty + nz * tz, 1e-4, "Area " + a + " tangent orthogonal to normal");
        }

        // 2. Zero / negative / NaN / +Inf RGB filtering in *LightDesc.isActive() and LightStagingBuffer.add*
        assertFalse(new PointLightDesc(0, 0, -5, 10, 0, 0, 0, 2, 0.3f, false, 0, 100).isActive(), "Zero RGB point inactive");
        assertFalse(new PointLightDesc(0, 0, -5, 10, Float.NaN, -1, Float.POSITIVE_INFINITY, 2, 0.3f, false, 0, 100).isActive(), "Non-finite/neg RGB point inactive");
        assertFalse(new CapsuleLightDesc(0, 0, -5, 0, 4, -5, 10, 0.3f, 0, 0, 0, 2, false, false, 0, 100).isActive(), "Zero RGB capsule inactive");
        assertFalse(new SpotLightDesc(0, 0, -5, 0, -1, 0, 10, 10, 30, 1e-5f, 0, 0, 2, 0.3f, 1, false, 0, 100).isActive(), "Sub-threshold RGB spot inactive");
        assertFalse(AreaLightDesc.disc(0, 0, -5, 0, 1, 0, 1, true, 10, 0, Float.NaN, 0, 2, false, 0, 100).isActive(), "Zero/NaN RGB area inactive");
        assertTrue(new PointLightDesc(0, 0, -5, 10, Float.NaN, 0.01f, 0, 2, 0.3f, false, 0, 100).isActive(), "At least one valid positive RGB channel is active");

        st.clear();
        st.addPoint(0, 0, -5, 10, 0, 0, 0, 2, 0.3f, true, 0.5f, 100);
        st.addPoint(0, 0, -5, 10, Float.NaN, Float.POSITIVE_INFINITY, -2, 2, 0.3f, true, 0.5f, 100);
        st.addCapsule(0, 0, -5, 0, 4, -5, 10, 0.3f, 0, 0, 0, 2, false, true, 0.5f, 100);
        st.addSpot(0, 0, -5, 0, -1, 0, 10, 10, 30, 0, 0, 0, 2, 0.3f, 1, true, 0.5f, 100);
        st.addRing(0, 0, -5, 0, 1, 0, 1.5f, 1.0f, true, 10, 0, 0, 0, 2, true, 0.5f, 100);
        assertTrue(st.isEmpty(), "All zero/non-finite RGB lights rejected by LightStagingBuffer");

        // 2b. Huge finite HDR color * intensity clamps to 64.0f (never overflows to +Inf -> 0.0f)
        st.clear();
        st.addPoint(0, 0, -5, 10.0f, 1.0e38f, 0.5f, 0.0f, 32.0f, 0.3f, false, 0.0f, 100.0);
        LightBufferLayout.packSoA(fb, st, LightBufferLayout.PackConfig.DEFAULT, null);
        assertEquals(64.0, fb.get((LightBufferLayout.POINT_OFFSET + 1) * 4), 1e-4, "Huge finite HDR red clamps to 64.0");
        assertEquals(16.0, fb.get((LightBufferLayout.POINT_OFFSET + 1) * 4 + 1), 1e-4, "Normal green channel unaffected");

        // 3. LightColor +Inf -> 1.0f while NaN / -Inf / <=0 -> 0.0f
        assertEquals(1.0, LightColor.srgbChannelToLinear(Float.POSITIVE_INFINITY), 1e-6, "srgbChannelToLinear(+Inf) == 1.0");
        assertEquals(1.0, LightColor.linearChannelToSrgb(Float.POSITIVE_INFINITY), 1e-6, "linearChannelToSrgb(+Inf) == 1.0");
        assertEquals(0.0, LightColor.srgbChannelToLinear(Float.NEGATIVE_INFINITY), 1e-6, "srgbChannelToLinear(-Inf) == 0.0");
        assertEquals(0.0, LightColor.linearChannelToSrgb(Float.NEGATIVE_INFINITY), 1e-6, "linearChannelToSrgb(-Inf) == 0.0");
        assertEquals(0.0, LightColor.srgbChannelToLinear(Float.NaN), 1e-6, "srgbChannelToLinear(NaN) == 0.0");
        assertEquals(0.0, LightColor.linearChannelToSrgb(Float.NaN), 1e-6, "linearChannelToSrgb(NaN) == 0.0");
        assertEquals(0xFF0000, LightColor.linearToSrgbHex(Float.POSITIVE_INFINITY, Float.NaN, Float.NEGATIVE_INFINITY),
                "linearToSrgbHex(+Inf, NaN, -Inf) == 0xFF0000");
    }

    @UnitTest
    public void testLowFixesBuildersPoolDefaultsContextResetBufferLimitActivePackAbiAndFaultCap() {
        // 1. LightBuilders.clearThreadLocalPool() clears abandoned custom-sink refs & harmonized defaults
        List<PointLightDesc> pts = new ArrayList<>();
        List<CapsuleLightDesc> caps = new ArrayList<>();
        List<AreaLightDesc> areas = new ArrayList<>();
        LightCollectorSink captureSink = new LightCollectorSink() {
            @Override public void addPoint(PointLightDesc light) { pts.add(light); }
            @Override public void addCapsule(CapsuleLightDesc light) { caps.add(light); }
            @Override public void addArea(AreaLightDesc light) { areas.add(light); }
        };

        LightBuilders.PointBuilder abandoned = captureSink.point().pos(1, 2, -5).radius(12.0f).intensity(2.0f);
        LightBuilders.clearThreadLocalPool();
        abandoned.emit(); // Must be a no-op because sink reference was cleared!
        assertEquals(0, pts.size(), "clearThreadLocalPool() cleared retained sink reference on abandoned builder");

        captureSink.capsule().from(0, 0, -5).to(0, 4, -5).emit();
        captureSink.ring().pos(0, 0, -5).emit();
        captureSink.disc().pos(1, 0, -5).emit();
        captureSink.rect().pos(2, 0, -5).emit();
        captureSink.disc().pos(3, 0, -5).ring(2.0f, 1.0f).emit();
        captureSink.ring().pos(4, 0, -5).volumetric(0.95f).ring(2.0f, 1.0f).emit();
        LightBuilders.clearThreadLocalPool();

        assertEquals(1, caps.size(), "Capsule emitted via builder");
        assertTrue(caps.get(0).castShadow(), "CapsuleBuilder default castShadow harmonized to true");
        assertEquals(0.75, caps.get(0).volumetricWeight(), 1e-5, "CapsuleBuilder default vol harmonized to 0.75");
        assertEquals(5, areas.size(), "All 5 area builder variations emitted");
        assertEquals(0.45, areas.get(0).volumetricWeight(), 1e-5, "AreaBuilder RING default vol == 0.45");
        assertEquals(0.35, areas.get(1).volumetricWeight(), 1e-5, "AreaBuilder DISC default vol == 0.35");
        assertEquals(0.40, areas.get(2).volumetricWeight(), 1e-5, "AreaBuilder RECT default vol == 0.40");
        assertEquals(0.45, areas.get(3).volumetricWeight(), 1e-5, "AreaBuilder shape switch updates non-overridden default vol");
        assertEquals(0.95, areas.get(4).volumetricWeight(), 1e-5, "AreaBuilder explicit volumetric override preserved across shape call");

        // 2. FramePackContext.resetForFrame resets enableSecondaryVoxelTier, secondaryVoxelMaxDist, secondaryVoxelCap
        LightBufferLayout.FramePackContext ctx = new LightBufferLayout.FramePackContext();
        ctx.enableSecondaryVoxelTier = false;
        ctx.secondaryVoxelMaxDist = 5.0f;
        ctx.secondaryVoxelCap = 1;
        ctx.resetForFrame(0, 0, 0, 1, LightBufferLayout.VOXEL_MODE_OFF, 0, 0, 0, false, 0f, 0f, null, null);
        assertTrue(ctx.enableSecondaryVoxelTier, "resetForFrame restores enableSecondaryVoxelTier = true");
        assertEquals(LightBufferLayout.DEFAULT_SECONDARY_VOXEL_MAX_DIST, ctx.secondaryVoxelMaxDist, 1e-5,
                "resetForFrame restores DEFAULT_SECONDARY_VOXEL_MAX_DIST");
        assertEquals(LightBufferLayout.DEFAULT_SECONDARY_VOXEL_CAP, ctx.secondaryVoxelCap,
                "resetForFrame restores DEFAULT_SECONDARY_VOXEL_CAP");

        // 3. packSoA checks out.limit() instead of out.capacity()
        ByteBuffer fullBuf = LightBufferLayout.allocateReusableDirectBuffer();
        FloatBuffer limitedTooSmall = fullBuf.asFloatBuffer();
        limitedTooSmall.limit(512);
        boolean threwIae = false;
        try {
            LightBufferLayout.packSoA(limitedTooSmall, new LightStagingBuffer(), LightBufferLayout.PackConfig.DEFAULT, ctx);
        } catch (IllegalArgumentException expected) {
            threwIae = true;
        }
        assertTrue(threwIae, "packSoA throws IllegalArgumentException when out.limit() < 1024 (even if capacity == 2048)");

        FloatBuffer limitedV1 = fullBuf.asFloatBuffer();
        limitedV1.limit(LightBufferLayout.TOTAL_FLOAT_COUNT_V1);
        LightStagingBuffer st = new LightStagingBuffer();
        st.addPoint(0, 1, -5, 12.0f, 1, 1, 1, 2.0f, 0.3f, false, 0.0f, 100.0);
        st.addSpot(0, 3, -5, 0, -1, 0, 16.0f, 15.0f, 30.0f, 1, 1, 1, 2.0f, 0.3f, 1.0f, false, 0.0f, 200.0);
        LightBufferLayout.PackResult limRes = LightBufferLayout.packSoA(limitedV1, st, LightBufferLayout.PackConfig.DEFAULT, ctx);
        assertEquals(1, limRes.packedPointCount(), "Limited 1024-float buffer packs point in legacy v1.x mode cleanly");
        assertEquals(0, limRes.packedSpotCount(), "Limited 1024-float buffer omits v2.0 spots without IOOBE");

        // 4. ArcaneLightApi.isActivePackAbiV20() & StatusSource.isAbiV20Active() default
        ArcaneLightApi.bindStatusSource(null);
        assertFalse(ArcaneLightApi.isActivePackAbiV20(), "Unbound StatusSource -> isActivePackAbiV20() == false");
        ArcaneLightApi.bindStatusSource(new ArcaneLightApi.StatusSource() {
            @Override public boolean isTerrainLightingActive() { return true; }
            @Override public boolean isVolumetricScatterActive() { return true; }
            @Override public LightBufferLayout.UploadStage getActiveUploadStage() {
                return LightBufferLayout.UploadStage.AFTER_SKY;
            }
        });
        try {
            assertTrue(ArcaneLightApi.isActivePackAbiV20(), "Default StatusSource.isAbiV20Active() returns true");
            ArcaneLightApi.bindStatusSource(new ArcaneLightApi.StatusSource() {
                @Override public boolean isTerrainLightingActive() { return true; }
                @Override public boolean isVolumetricScatterActive() { return false; }
                @Override public LightBufferLayout.UploadStage getActiveUploadStage() {
                    return LightBufferLayout.UploadStage.AFTER_BLOCK_ENTITIES;
                }
                @Override public boolean isAbiV20Active() { return false; }
            });
            assertFalse(ArcaneLightApi.isActivePackAbiV20(), "Legacy v1.3 StatusSource reports isActivePackAbiV20() == false");
            assertTrue(ArcaneLightApi.isAbiV20Supported(), "Static API capability isAbiV20Supported() remains true");
        } finally {
            ArcaneLightApi.bindStatusSource(null);
        }

        // 5. Thread-safe 64-key fault-cache cap with strictly one-time cap-reached notice
        ArcaneLightApi.clearProviders();
        final int[] handled = {0};
        final int[] throwChoice = {0};
        java.io.PrintStream origErr = System.err;
        java.io.ByteArrayOutputStream errBytes = new java.io.ByteArrayOutputStream();
        try {
            System.setErr(new java.io.PrintStream(errBytes));
            ArcaneLightApi.setErrorHandler((prov, err) -> handled[0]++);
            // 10 distinct anonymous LightProvider classes x 7 distinct exception types = 70 distinct fault keys
            for (int p = 0; p < 10; p++) {
                LightProvider prov;
                switch (p) {
                    case 0 -> prov = (cx, cy, cz, pt, s) -> throwDistinct(throwChoice[0]);
                    case 1 -> prov = (cx, cy, cz, pt, s) -> throwDistinct(throwChoice[0]);
                    case 2 -> prov = (cx, cy, cz, pt, s) -> throwDistinct(throwChoice[0]);
                    case 3 -> prov = (cx, cy, cz, pt, s) -> throwDistinct(throwChoice[0]);
                    case 4 -> prov = (cx, cy, cz, pt, s) -> throwDistinct(throwChoice[0]);
                    case 5 -> prov = (cx, cy, cz, pt, s) -> throwDistinct(throwChoice[0]);
                    case 6 -> prov = (cx, cy, cz, pt, s) -> throwDistinct(throwChoice[0]);
                    case 7 -> prov = (cx, cy, cz, pt, s) -> throwDistinct(throwChoice[0]);
                    case 8 -> prov = (cx, cy, cz, pt, s) -> throwDistinct(throwChoice[0]);
                    default -> prov = (cx, cy, cz, pt, s) -> throwDistinct(throwChoice[0]);
                }
                ArcaneLightApi.registerProvider(prov);
            }
            for (int e = 0; e < 7; e++) {
                throwChoice[0] = e;
                ArcaneLightApi.collectAll(0, 0, 0, 0.5f, st);
            }
            assertEquals(64, handled[0], "Fault cache strictly caps reported distinct faults at 64");
            String errText = errBytes.toString(java.nio.charset.StandardCharsets.UTF_8);
            int firstNotice = errText.indexOf("maximum tracked provider fault limit");
            assertTrue(firstNotice >= 0, "One-time cap-reached notice emitted to System.err");
            int secondNotice = errText.indexOf("maximum tracked provider fault limit", firstNotice + 1);
            assertEquals(-1, secondNotice, "Cap-reached notice emitted strictly ONCE even across 6 overflow faults");

            // Clearing fault cache resets both the 64-key cap and the one-time notice flag
            ArcaneLightApi.clearReportedProviderErrors();
            handled[0] = 0;
            errBytes.reset();
            for (int e = 0; e < 7; e++) {
                throwChoice[0] = e;
                ArcaneLightApi.collectAll(0, 0, 0, 0.5f, st);
            }
            assertEquals(64, handled[0], "After clearReportedProviderErrors(), cap again tracks exactly 64 faults");
            String errText2 = errBytes.toString(java.nio.charset.StandardCharsets.UTF_8);
            int resetNotice = errText2.indexOf("maximum tracked provider fault limit");
            assertTrue(resetNotice >= 0, "One-time cap-reached notice emitted again after clear");
            assertEquals(-1, errText2.indexOf("maximum tracked provider fault limit", resetNotice + 1),
                    "Reset notice also emitted strictly once");
        } finally {
            System.setErr(origErr);
            ArcaneLightApi.setErrorHandler(null);
            ArcaneLightApi.clearProviders();
        }
    }

    private static void throwDistinct(int kind) {
        switch (kind) {
            case 0 -> throw new RuntimeException("f0");
            case 1 -> throw new IllegalStateException("f1");
            case 2 -> throw new IllegalArgumentException("f2");
            case 3 -> throw new NullPointerException("f3");
            case 4 -> throw new UnsupportedOperationException("f4");
            case 5 -> throw new ArithmeticException("f5");
            default -> throw new IndexOutOfBoundsException("f6");
        }
    }
}
