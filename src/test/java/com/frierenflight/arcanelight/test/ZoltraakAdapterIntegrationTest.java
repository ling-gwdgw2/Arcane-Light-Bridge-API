// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.test;

import com.frierenflight.arcanelight.api.ArcaneLightApi;
import com.frierenflight.arcanelight.api.AreaLightDesc;
import com.frierenflight.arcanelight.api.CapsuleLightDesc;
import com.frierenflight.arcanelight.api.LightBufferLayout;
import com.frierenflight.arcanelight.api.LightCollectorSink;
import com.frierenflight.arcanelight.api.LightStagingBuffer;
import com.frierenflight.arcanelight.api.PointLightDesc;
import com.frierenflight.arcanelight.api.SpotLightDesc;
import com.frierenflight.arcanelight.compat.ZoltraakLightAdapter;
import com.frierenflight.zoltraakcinematic.api.light.ZoltraakAreaLight;
import com.frierenflight.zoltraakcinematic.api.light.ZoltraakCapsuleLight;
import com.frierenflight.zoltraakcinematic.api.light.ZoltraakLightBridge;
import com.frierenflight.zoltraakcinematic.api.light.ZoltraakLightSnapshot;
import com.frierenflight.zoltraakcinematic.api.light.ZoltraakPointLight;
import com.frierenflight.zoltraakcinematic.api.light.ZoltraakSpotLight;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.frierenflight.arcanelight.test.Assertions.*;

/**
 * Live Cross-JAR Integration Test verifying end-to-end communication between
 * {@code Zoltraak: Cinematic Edition} ({@code ZoltraakLightBridge}) and
 * {@code Arcane Light Bridge} ({@code ZoltraakLightAdapter} + {@code ArcaneLightApi} + {@code LightBufferLayout}).
 */
public final class ZoltraakAdapterIntegrationTest {

    @UnitTest
    public void testDualAutoHandoffFlagsIndependent() {
        AtomicBoolean terrain = new AtomicBoolean(true);
        AtomicBoolean volumetric = new AtomicBoolean(false);
        try {
            ZoltraakLightAdapter.attach(terrain::get, volumetric::get);
            assertTrue(ZoltraakLightBridge.hasRegisteredHandler(), "Handler registered in ZoltraakLightBridge");
            assertTrue(ZoltraakLightBridge.isNativeTerrainLightingActive(), "Terrain handoff ON");
            assertFalse(ZoltraakLightBridge.isNativeVolumetricBloomActive(), "Volumetric handoff OFF preserves Zoltraak anime bloom");

            volumetric.set(true);
            assertTrue(ZoltraakLightBridge.isNativeVolumetricBloomActive(), "Volumetric handoff switches ON independently");

            terrain.set(false);
            assertFalse(ZoltraakLightBridge.isNativeTerrainLightingActive(), "Terrain handoff switches OFF independently");
        } finally {
            ZoltraakLightAdapter.detach();
        }
        assertFalse(ZoltraakLightBridge.hasRegisteredHandler(), "Handler cleanly detached");
        assertFalse(ZoltraakLightBridge.isNativeTerrainLightingActive(), "Terrain fallback restored after detach");
        assertFalse(ZoltraakLightBridge.isNativeVolumetricBloomActive(), "Volumetric fallback restored after detach");
    }

    @UnitTest
    public void testEndToEndZoltraakToArcaneLightBuffer() {
        double camX = 1000.0;
        double camY = 70.0;
        double camZ = -2000.0;

        ZoltraakPointLight explosion = new ZoltraakPointLight(
                camX + 12.0, camY + 4.0, camZ - 8.0,
                38.0f, 1.0f, 0.58f, 0.16f, 4.5f,
                2.5f, true, 1.4f, 420.0
        );
        ZoltraakCapsuleLight greatZoltraak = new ZoltraakCapsuleLight(
                camX + 1.5, camY + 1.0, camZ - 2.0,
                camX + 1.5, camY + 1.0, camZ - 62.0,
                24.0f, 0.6f, 0.25f, 0.78f, 1.0f, 3.2f,
                false, true, 1.25f, 500.0
        );
        ZoltraakCapsuleLight voidBlackHole = new ZoltraakCapsuleLight(
                camX - 5.0, camY + 3.0, camZ - 15.0,
                camX - 5.0, camY + 18.0, camZ - 15.0,
                32.0f, 1.8f, 0.55f, 0.12f, 0.95f, 2.8f,
                true, true, 1.1f, 380.0
        );

        try {
            ZoltraakLightBridge.registerCollector((cx, cy, cz, pt) ->
                    new ZoltraakLightSnapshot(List.of(explosion), List.of(greatZoltraak, voidBlackHole))
            );
            ZoltraakLightAdapter.attach(() -> true, () -> true);

            List<PointLightDesc> pts = new ArrayList<>();
            List<CapsuleLightDesc> caps = new ArrayList<>();
            ArcaneLightApi.collectAll(camX, camY, camZ, 0.5f, new LightCollectorSink() {
                @Override public void addPoint(PointLightDesc light) { pts.add(light); }
                @Override public void addCapsule(CapsuleLightDesc light) { caps.add(light); }
            });

            assertEquals(1, pts.size(), "Forwarded 1 Zoltraak point light");
            assertEquals(2, caps.size(), "Forwarded 2 Zoltraak capsule lights");

            ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
            LightBufferLayout.PackResult res = LightBufferLayout.pack(
                    buf, pts, caps, camX, camY, camZ, 7, LightBufferLayout.PackConfig.DEFAULT
            );
            assertEquals(1, res.packedPointCount(), "1 point packed into 4 KB GPU buffer");
            assertEquals(2, res.packedCapsuleCount(), "2 capsules packed into 4 KB GPU buffer");
            assertEquals(3, res.shadowCasterCount(), "All 3 top lights within MAX_SHADOW_LIGHTS=3");

            FloatBuffer fb = buf.asFloatBuffer();
            assertEquals(1001.0, fb.get(0), 1e-4, "ALB ABI magic verified");

            // Point 0 = Explosion camera-relative (+12, +4, -8)
            int p0 = LightBufferLayout.POINT_OFFSET * 4;
            assertEquals(12.0, fb.get(p0), 1e-3, "Explosion relX");
            assertEquals(4.0, fb.get(p0 + 1), 1e-3, "Explosion relY");
            assertEquals(-8.0, fb.get(p0 + 2), 1e-3, "Explosion relZ");

            // Capsule 0 = Great Zoltraak (priority 500 > 380), positive coreRadius
            int c0 = LightBufferLayout.CAPSULE_OFFSET * 4;
            assertEquals(-62.0, fb.get(c0 + 6), 1e-3, "Great Zoltraak beam end relZ");
            assertEquals(0.6, fb.get(c0 + 7), 1e-3, "Great Zoltraak positive coreRadius");

            // Capsule 1 = Void Black Hole (priority 380), negative coreRadius
            int c1 = (LightBufferLayout.CAPSULE_OFFSET + LightBufferLayout.CAPSULE_STRIDE) * 4;
            assertEquals(-1.8, fb.get(c1 + 7), 1e-3, "Void Black Hole negative coreRadius preserved across JAR bridge");

            // Also verify zero-GC primitive forwarding directly into LightStagingBuffer
            LightStagingBuffer staging = new LightStagingBuffer();
            ArcaneLightApi.collectAll(camX, camY, camZ, 0.5f, staging);
            assertEquals(1, staging.pointCount(), "Zero-GC staging received 1 point light");
            assertEquals(2, staging.capsuleCount(), "Zero-GC staging received 2 capsule lights");
        } finally {
            ZoltraakLightAdapter.detach();
            ZoltraakLightBridge.registerCollector(null);
        }
    }

    @UnitTest
    public void testZeroSplitPackageIsolation() {
        String albPkg = ArcaneLightApi.class.getPackageName();
        String zolPkg = ZoltraakLightBridge.class.getPackageName();
        assertFalse(albPkg.equals(zolPkg), "ArcaneLightApi and ZoltraakLightBridge must not share a package");
        assertTrue(albPkg.startsWith("com.frierenflight.arcanelight."), "Arcane Light Bridge root package");
        assertTrue(zolPkg.startsWith("com.frierenflight.zoltraakcinematic."), "Zoltraak root package");
    }

    @UnitTest
    public void testAdapterAbiV20ForwardingV1FallbackAndDirectDeduplication() {
        double camX = 100.0, camY = 70.0, camZ = -50.0;
        ZoltraakSpotLight chargeCone = new ZoltraakSpotLight(
                camX, camY, camZ - 3.0, 0, 0, -1, 24f, 14f, 32f,
                0.06f, 0.43f, 1.0f, 1.6f, 0.7f, 1.4f, true, 0.65f, ZoltraakLightBridge.PRIORITY_SPELL
        );
        ZoltraakAreaLight magicRing = ZoltraakAreaLight.ring(
                camX, camY, camZ - 3.0, 0, 0, -1, 2.2f, 1.2f, true, 16f,
                0.06f, 0.43f, 1.0f, 1.9f, false, 0.45f, ZoltraakLightBridge.PRIORITY_SPELL
        );
        ZoltraakAreaLight hexShield = ZoltraakAreaLight.disc(
                camX + 2.0, camY, camZ - 2.0, 0, 0, -1, 2.8f, true, 12.5f,
                0.03f, 0.51f, 1.0f, 1.5f, false, 0.55f, 115.0
        );

        AtomicBoolean packIsV20 = new AtomicBoolean(true);
        try {
            ArcaneLightApi.bindStatusSource(new ArcaneLightApi.StatusSource() {
                @Override public boolean isTerrainLightingActive() { return true; }
                @Override public boolean isVolumetricScatterActive() { return true; }
                @Override public LightBufferLayout.UploadStage getActiveUploadStage() {
                    return LightBufferLayout.UploadStage.AFTER_SKY;
                }
                @Override public boolean isAbiV20Active() { return packIsV20.get(); }
            });
            ZoltraakLightBridge.setDirectBridgeConnected(false);
            ZoltraakLightBridge.registerCollector((cx, cy, cz, pt) ->
                    new ZoltraakLightSnapshot(List.of(), List.of(), List.of(chargeCone), List.of(magicRing, hexShield))
            );
            ZoltraakLightAdapter.attach(() -> true, () -> true);

            // 1. Active ABI v2.0 shader pack -> forwards 1 Spot + 2 Areas (Ring + Disc) directly into LightStagingBuffer
            List<SpotLightDesc> capturedSpots = new ArrayList<>();
            List<AreaLightDesc> capturedAreas = new ArrayList<>();
            ArcaneLightApi.collectAll(camX, camY, camZ, 0.5f, new LightCollectorSink() {
                @Override public void addPoint(PointLightDesc light) {}
                @Override public void addCapsule(CapsuleLightDesc light) {}
                @Override public void addSpot(SpotLightDesc light) { capturedSpots.add(light); }
                @Override public void addArea(AreaLightDesc light) { capturedAreas.add(light); }
            });
            assertEquals(1, capturedSpots.size(), "ABI v2.0 forwarded 1 charge Spot light");
            assertEquals(2, capturedAreas.size(), "ABI v2.0 forwarded Ring + Disc Area lights");
            assertEquals(AreaLightDesc.Shape.RING, capturedAreas.get(0).shape(), "First area is RING");
            assertEquals(AreaLightDesc.Shape.DISC, capturedAreas.get(1).shape(), "Second area is DISC");

            LightStagingBuffer stagingV2 = new LightStagingBuffer();
            ArcaneLightApi.collectAll(camX, camY, camZ, 0.5f, stagingV2);
            assertEquals(0, stagingV2.pointCount(), "ABI v2.0 keeps Area lights native (0 fallback points)");
            assertEquals(1, stagingV2.spotCount(), "Zero-GC staging received 1 Spot");
            assertEquals(2, stagingV2.areaCount(), "Zero-GC staging received 2 Areas");

            ByteBuffer buf = LightBufferLayout.allocateReusableDirectBuffer();
            LightBufferLayout.FramePackContext ctx = new LightBufferLayout.FramePackContext();
            ctx.resetForFrame(camX, camY, camZ, 1, LightBufferLayout.VOXEL_MODE_OFF, 0, 0, 0, false, 0, 0, null, null);
            ctx.abiV20Enabled = true;
            LightBufferLayout.PackResult res = LightBufferLayout.packSoA(
                    buf.asFloatBuffer(), stagingV2, LightBufferLayout.PackConfig.DEFAULT, ctx);
            assertEquals(1, res.packedSpotCount(), "1 Spot packed into 64x8 ABI v2.0 buffer");
            assertEquals(2, res.packedAreaCount(), "2 Areas packed into 64x8 ABI v2.0 buffer");

            // 2. Legacy ABI v1.x shader pack -> automatically downgrades 2 Area lights -> 2 Point lights, skips Spot
            packIsV20.set(false);
            LightStagingBuffer stagingV1 = new LightStagingBuffer();
            ArcaneLightApi.collectAll(camX, camY, camZ, 0.5f, stagingV1);
            assertEquals(2, stagingV1.pointCount(), "ABI v1.x auto-downgraded Ring + Disc to 2 Point lights");
            assertEquals(0, stagingV1.spotCount(), "ABI v1.x cleanly skipped Spot light");
            assertEquals(0, stagingV1.areaCount(), "ABI v1.x emitted 0 Area lights");

            // 3. Direct Zero-GC bridge connected -> ZoltraakLightAdapter yields cleanly (0 duplicate emissions!)
            packIsV20.set(true);
            ZoltraakLightBridge.setDirectBridgeConnected(true);
            LightStagingBuffer stagingDedup = new LightStagingBuffer();
            ArcaneLightApi.collectAll(camX, camY, camZ, 0.5f, stagingDedup);
            assertEquals(0, stagingDedup.pointCount(), "Dedup yields 0 points");
            assertEquals(0, stagingDedup.capsuleCount(), "Dedup yields 0 capsules");
            assertEquals(0, stagingDedup.spotCount(), "Dedup yields 0 spots");
            assertEquals(0, stagingDedup.areaCount(), "Dedup yields 0 areas");
        } finally {
            ZoltraakLightBridge.setDirectBridgeConnected(false);
            ZoltraakLightAdapter.detach();
            ZoltraakLightBridge.registerCollector(null);
            ArcaneLightApi.bindStatusSource(null);
        }
    }
}
