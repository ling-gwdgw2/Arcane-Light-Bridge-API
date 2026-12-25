// Copyright (c) 2026 Aling7788565. All Rights Reserved.
package com.frierenflight.arcanelight.compat;

import com.frierenflight.arcanelight.api.LightBufferLayout;
import com.frierenflight.arcanelight.patcher.PatchManifest;

/**
 * Zero-stall live 4-subsystem pipeline health verifier for Arcane Light Bridge.
 * Audits compiled shader pipeline health, Magic PBR terrain/entity lighting, 3D Voxel Shadows
 * (including ABI v1.3 Macro-Skip &amp; Soft Penumbra), Water/Glass Mirror Reflections,
 * Volumetric Fog, and RGBA32F GPU texture precision without triggering any GPU readback stalls.
 */
public final class BridgeSelfCheck {

    public record Report(
            String packName,
            String packFamily,
            String abiVersion,
            boolean pipelineHealthy,
            boolean magicLightOk,
            boolean voxelShadowOk,
            boolean waterReflectionOk,
            boolean volumetricFogOk,
            boolean fullFloatPrecision,
            boolean macroSkipActive,
            boolean softShadowsActive,
            int activePoints,
            int activeCapsules
    ) {
        public boolean allFourVisualSystemsOk() {
            return pipelineHealthy && magicLightOk && voxelShadowOk && waterReflectionOk && volumetricFogOk;
        }

        public static final Report INACTIVE = new Report(
                "", "none", "0.0", false, false, false, false, false, true, false, false, 0, 0
        );
    }

    private BridgeSelfCheck() {}

    public static Report evaluate(
            String packName,
            PatchManifest manifest,
            boolean pipelineHealthy,
            boolean lightTexReady,
            boolean voxelTexReady,
            boolean halfFloatFallback,
            float globalStrength,
            int shadowSteps,
            float specularScale,
            float volumetricScale,
            int maxVolumetricLights,
            boolean macroSkipConfigured,
            boolean softShadowsConfigured,
            LightBufferLayout.PackResult lastPack
    ) {
        if (manifest == null) {
            return Report.INACTIVE;
        }
        boolean abi12 = manifest.isAbiV12OrNewer();
        boolean abi13 = manifest.isAbiV13OrNewer();

        boolean strengthActive = globalStrength > 0.01f;

        boolean magicOk = pipelineHealthy
                && lightTexReady
                && manifest.supportsTerrain
                && manifest.hookedTerrainPbr
                && strengthActive;

        boolean voxelOk = pipelineHealthy
                && voxelTexReady
                && abi12
                && manifest.hookedVoxelShadows
                && shadowSteps > 0
                && strengthActive;

        boolean waterOk = pipelineHealthy
                && lightTexReady
                && manifest.hookedWaterReflections
                && specularScale > 0.01f
                && strengthActive;

        boolean volOk = pipelineHealthy
                && lightTexReady
                && manifest.supportsVolumetric
                && manifest.hookedVolumetricFog
                && volumetricScale > 0.01f
                && maxVolumetricLights > 0
                && strengthActive;

        int pts = lastPack != null ? lastPack.packedPointCount() : 0;
        int caps = lastPack != null ? lastPack.packedCapsuleCount() : 0;

        return new Report(
                packName != null ? packName : "",
                manifest.packFamily != null ? manifest.packFamily : "unknown",
                manifest.abiVersion != null ? manifest.abiVersion : "1.1",
                pipelineHealthy,
                magicOk,
                voxelOk,
                waterOk,
                volOk,
                !halfFloatFallback,
                voxelOk && abi13 && macroSkipConfigured,
                voxelOk && abi13 && softShadowsConfigured,
                pts,
                caps
        );
    }
}
