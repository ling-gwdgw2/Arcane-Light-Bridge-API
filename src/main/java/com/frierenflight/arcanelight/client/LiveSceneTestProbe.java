// Copyright (c) 2026 Aling7788565. All Rights Reserved.
package com.frierenflight.arcanelight.client;

import com.frierenflight.arcanelight.api.LightBufferLayout;
import com.frierenflight.arcanelight.api.LightCollectorSink;
import com.frierenflight.arcanelight.api.LightProvider;

/**
 * Client-only, Zero-GC Virtual Test Scene Probe (100% Multiplayer-safe, zero server entities).
 * Emits a temporary 8-second hero Point Light (gentle orbit showing dynamic terrain lighting &amp;
 * flicker-free Soft Penumbra 3D Voxel Shadows) paired with a vertical arcane Capsule Beam
 * (showing continuous beam illumination, water reflection streaks, and voxel-occluded volumetric fog).
 */
public final class LiveSceneTestProbe implements LightProvider {

    public static final int DEFAULT_DURATION_TICKS = 160; // 8 seconds @ 20 TPS

    public record ProbeSummary(
            int verifiedFrames,
            boolean sawPointPacked,
            boolean sawCapsulePacked,
            boolean sawVoxelReady
    ) {
        public boolean passed() {
            return verifiedFrames > 0 && sawPointPacked && sawCapsulePacked;
        }
    }

    private volatile int remainingTicks = 0;
    private int elapsedTicks = 0;
    private double anchorX;
    private double anchorY;
    private double anchorZ;
    private double rightX = 1.0;
    private double rightZ = 0.0;

    private int verifiedFrames = 0;
    private boolean sawPointPacked = false;
    private boolean sawCapsulePacked = false;
    private boolean sawVoxelReady = false;

    public boolean isActive() {
        return remainingTicks > 0;
    }

    public int getRemainingSeconds() {
        return (remainingTicks + 19) / 20;
    }

    /** Anchors the virtual test light rig 3.5 blocks in front of the player camera. */
    public void start(double camX, double camY, double camZ, double lookX, double lookY, double lookZ, int durationTicks) {
        double horizLen = Math.hypot(lookX, lookZ);
        double fx = horizLen > 1.0e-4 ? (lookX / horizLen) : 0.0;
        double fz = horizLen > 1.0e-4 ? (lookZ / horizLen) : -1.0;
        this.rightX = -fz;
        this.rightZ = fx;

        this.anchorX = camX + fx * 3.5;
        this.anchorY = camY + Math.max(-0.5, Math.min(1.5, lookY * 2.0)) + 0.35;
        this.anchorZ = camZ + fz * 3.5;

        this.elapsedTicks = 0;
        this.verifiedFrames = 0;
        this.sawPointPacked = false;
        this.sawCapsulePacked = false;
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
        if (lastPack != null && (lastPack.packedPointCount() > 0 || lastPack.packedCapsuleCount() > 0)) {
            verifiedFrames++;
            if (lastPack.packedPointCount() > 0) sawPointPacked = true;
            if (lastPack.packedCapsuleCount() > 0) sawCapsulePacked = true;
            if (voxelReady) sawVoxelReady = true;
        }
        elapsedTicks++;
        remainingTicks--;
        if (remainingTicks <= 0) {
            return new ProbeSummary(verifiedFrames, sawPointPacked, sawCapsulePacked, sawVoxelReady);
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

        // 1. Gently orbiting cyan-gold Point Light orb (showcases terrain lighting, soft Voxel penumbra & water glow)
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
                999_000.0
        );

        // 2. Vertical arcane violet-cyan Capsule Beam offset 2.3 blocks to the right (showcases beam PBR, reflections & volumetric fog)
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
                998_000.0
        );
    }
}
