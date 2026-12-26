// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.client;

import com.frierenflight.arcanelight.api.LightBufferLayout;
import com.frierenflight.arcanelight.api.LightCollectorSink;
import com.frierenflight.arcanelight.api.LightPriority;
import com.frierenflight.arcanelight.api.LightProvider;

/**
 * Client-only, Zero-GC Virtual Test Scene Probe (100% Multiplayer-safe, zero server entities).
 *
 * <p>Emits a temporary 8-second showcase of all 4 ABI v2.0 light types in front of the player:
 * <ol>
 *   <li><b>Point Light Orb</b> — gently orbiting cyan-gold orb (terrain PBR, Soft Penumbra Voxel Shadows &amp; water glow)</li>
 *   <li><b>Capsule Beam</b> — vertical arcane violet-cyan beam on the right (continuous beam PBR, water streaks &amp; volumetric fog)</li>
 *   <li><b>Ring Light (Magic Circle)</b> — horizontal glowing arcane ring near the ground (analytical MRP ring illumination, water/glass ring reflection &amp; volumetric glow)</li>
 *   <li><b>Spot Light Cone</b> — elevated warm-gold spotlight on the left sweeping gently across the ground (cone falloff, voxel shadows &amp; volumetric god-ray cone)</li>
 * </ol>
 */
public final class LiveSceneTestProbe implements LightProvider {

    public static final int DEFAULT_DURATION_TICKS = 160; // 8 seconds @ 20 TPS

    /**
     * Completion telemetry snapshot for a {@link LiveSceneTestProbe} run.
     *
     * @param verifiedFrames number of observed client ticks (20 TPS) during which at least one light
     *                       was packed into the GPU buffer (method name retained for compatibility).
     */
    public record ProbeSummary(
            int verifiedFrames,
            boolean sawPointPacked,
            boolean sawCapsulePacked,
            boolean sawVoxelReady,
            boolean sawSpotPacked,
            boolean sawAreaPacked
    ) {
        public ProbeSummary(int verifiedFrames, boolean sawPointPacked, boolean sawCapsulePacked, boolean sawVoxelReady) {
            this(verifiedFrames, sawPointPacked, sawCapsulePacked, sawVoxelReady, false, false);
        }

        public boolean passed() {
            return verifiedFrames > 0 && (sawPointPacked || sawCapsulePacked || sawSpotPacked || sawAreaPacked);
        }

        public boolean allFourTypesPacked() {
            return verifiedFrames > 0 && sawPointPacked && sawCapsulePacked && sawSpotPacked && sawAreaPacked;
        }
    }

    private volatile int remainingTicks = 0;
    private int elapsedTicks = 0;
    private double anchorX;
    private double anchorY;
    private double anchorZ;
    private double forwardX = 0.0;
    private double forwardZ = -1.0;
    private double rightX = 1.0;
    private double rightZ = 0.0;

    private int verifiedFrames = 0;
    private boolean sawPointPacked = false;
    private boolean sawCapsulePacked = false;
    private boolean sawSpotPacked = false;
    private boolean sawAreaPacked = false;
    private boolean sawVoxelReady = false;

    public boolean isActive() {
        return remainingTicks > 0;
    }

    public int getRemainingSeconds() {
        return (remainingTicks + 19) / 20;
    }

    /** Anchors the virtual 4-light test rig 3.5 blocks in front of the player camera. */
    public void start(double camX, double camY, double camZ, double lookX, double lookY, double lookZ, int durationTicks) {
        double horizLen = Math.hypot(lookX, lookZ);
        double fx = horizLen > 1.0e-4 ? (lookX / horizLen) : 0.0;
        double fz = horizLen > 1.0e-4 ? (lookZ / horizLen) : -1.0;
        this.forwardX = fx;
        this.forwardZ = fz;
        this.rightX = -fz;
        this.rightZ = fx;

        this.anchorX = camX + fx * 3.5;
        this.anchorY = camY + Math.max(-0.5, Math.min(1.5, lookY * 2.0)) + 0.35;
        this.anchorZ = camZ + fz * 3.5;

        this.elapsedTicks = 0;
        this.verifiedFrames = 0;
        this.sawPointPacked = false;
        this.sawCapsulePacked = false;
        this.sawSpotPacked = false;
        this.sawAreaPacked = false;
        this.sawVoxelReady = false;
        this.remainingTicks = Math.max(20, durationTicks);
    }

    public void stop() {
        this.remainingTicks = 0;
    }

    /**
     * Advances probe lifetime by 1 client tick and observes live pack/voxel telemetry.
     *
     * @return non-null {@link ProbeSummary} on the exact tick the probe completes; {@code null} otherwise.
     */
    public ProbeSummary tickAndObserve(LightBufferLayout.PackResult lastPack, boolean voxelReady) {
        if (remainingTicks <= 0) {
            return null;
        }
        if (lastPack != null && lastPack.totalActiveLights() > 0) {
            verifiedFrames++;
            if (lastPack.packedPointCount() > 0) sawPointPacked = true;
            if (lastPack.packedCapsuleCount() > 0) sawCapsulePacked = true;
            if (lastPack.packedSpotCount() > 0) sawSpotPacked = true;
            if (lastPack.packedAreaCount() > 0) sawAreaPacked = true;
            if (voxelReady) sawVoxelReady = true;
        }
        elapsedTicks++;
        remainingTicks--;
        if (remainingTicks <= 0) {
            return new ProbeSummary(verifiedFrames, sawPointPacked, sawCapsulePacked, sawVoxelReady, sawSpotPacked, sawAreaPacked);
        }
        return null;
    }

    @Override
    public void collectLights(double camX, double camY, double camZ, float partialTick, LightCollectorSink sink) {
        if (remainingTicks <= 0) {
            return;
        }
        double t = (elapsedTicks + partialTick) * 0.10;
        // Fade smoothly in/out during first & last 10 ticks
        float fade = 1.0f;
        if (elapsedTicks < 10) {
            fade = (elapsedTicks + partialTick) / 10.0f;
        } else if (remainingTicks < 12) {
            fade = Math.max(0.0f, (remainingTicks - partialTick) / 12.0f);
        }
        if (fade <= 0.01f) {
            return;
        }

        // 1. Gently orbiting cyan-gold Point Light orb (terrain PBR, soft Voxel penumbra & water glow)
        double ox = Math.cos(t) * 0.45;
        double oz = Math.sin(t) * 0.45;
        double oy = Math.sin(t * 1.5) * 0.18;
        sink.addPoint(
                anchorX + ox, anchorY + oy, anchorZ + oz,
                20.0f,
                0.32f, 0.86f, 1.0f,
                2.5f * fade,
                0.75f,
                true,
                0.90f * fade,
                LightPriority.MAX_PUBLIC_PRIORITY
        );

        // 2. Vertical arcane violet-cyan Capsule Beam offset 2.3 blocks to the right
        double bx = anchorX + rightX * 2.3;
        double bz = anchorZ + rightZ * 2.3;
        sink.addCapsule(
                bx, anchorY - 1.2, bz,
                bx, anchorY + 2.8, bz,
                18.0f,
                0.24f,
                0.62f, 0.34f, 1.0f,
                2.2f * fade,
                false,
                true,
                1.05f * fade,
                LightPriority.MAX_PUBLIC_PRIORITY - 10.0
        );

        // 3. Horizontal Magic Circle Ring Light near the ground beneath the orb (ABI v2.0 analytical MRP ring)
        float ringPulse = 0.88f + 0.12f * (float) Math.sin(t * 2.0);
        sink.addRing(
                anchorX, anchorY - 1.05, anchorZ,
                0.0f, 1.0f, 0.0f,
                1.65f, 1.15f,
                true,
                16.0f,
                0.24f, 0.72f, 1.0f,
                2.0f * fade * ringPulse,
                true,
                0.75f * fade,
                LightPriority.MAX_PUBLIC_PRIORITY - 20.0
        );

        // 4. Gently sweeping warm-gold Spot Light cone offset 2.2 blocks to the left (ABI v2.0 cone + volumetric god-ray)
        double sx = anchorX - rightX * 2.2;
        double sy = anchorY + 1.85;
        double sz = anchorZ - rightZ * 2.2;
        double sweep = Math.sin(t * 0.85) * 0.45;
        float sDirX = (float) (forwardX * 0.38 + rightX * (0.35 + sweep));
        float sDirY = -0.86f;
        float sDirZ = (float) (forwardZ * 0.38 + rightZ * (0.35 + sweep));
        sink.addSpot(
                sx, sy, sz,
                sDirX, sDirY, sDirZ,
                22.0f,
                14.0f, 30.0f,
                1.0f, 0.78f, 0.36f,
                3.2f * fade,
                0.40f,
                1.35f,
                true,
                1.10f * fade,
                LightPriority.MAX_PUBLIC_PRIORITY - 30.0
        );
    }
}
