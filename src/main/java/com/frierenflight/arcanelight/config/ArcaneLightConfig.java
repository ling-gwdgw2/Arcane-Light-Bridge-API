// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.config;

import com.frierenflight.arcanelight.api.LightBufferLayout;
import com.frierenflight.arcanelight.patcher.AnchorPatchEngine;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Client-side performance budget, quality, and handoff configuration for Arcane Light Bridge.
 * Stored in {@code config/arcanelight_bridge-client.toml}.
 */
public final class ArcaneLightConfig {

    public static final ModConfigSpec SPEC;

    public static final ModConfigSpec.BooleanValue ENABLED;
    public static final ModConfigSpec.IntValue MAX_ACTIVE_POINTS;
    public static final ModConfigSpec.IntValue MAX_ACTIVE_CAPSULES;
    public static final ModConfigSpec.IntValue MAX_ACTIVE_SPOTS;
    public static final ModConfigSpec.IntValue MAX_ACTIVE_AREAS;
    public static final ModConfigSpec.IntValue MAX_SHADOW_LIGHTS;
    public static final ModConfigSpec.IntValue SHADOW_STEPS;
    public static final ModConfigSpec.IntValue MAX_VOLUMETRIC_LIGHTS;
    public static final ModConfigSpec.DoubleValue VOLUMETRIC_SCALE;
    public static final ModConfigSpec.DoubleValue SPECULAR_SCALE;
    public static final ModConfigSpec.DoubleValue GLOBAL_STRENGTH;
    public static final ModConfigSpec.BooleanValue SOFT_VOXEL_SHADOWS;
    public static final ModConfigSpec.BooleanValue MACRO_VOXEL_SKIP;
    public static final ModConfigSpec.BooleanValue XZ_REFLECTION_CULLING;
    public static final ModConfigSpec.ConfigValue<String> TEXTURE_SYNTAX;
    public static final ModConfigSpec.BooleanValue AUTO_HANDOFF_TERRAIN;
    public static final ModConfigSpec.BooleanValue AUTO_HANDOFF_VOLUMETRIC;
    public static final ModConfigSpec.BooleanValue AUTO_PATCH_AND_SWITCH;
    public static final ModConfigSpec.BooleanValue AUTO_STATUS_BANNER;
    public static final ModConfigSpec.BooleanValue AUTO_TEST_PROBE_FIRST_PATCH;

    private static volatile LightBufferLayout.PackConfig cachedPackConfig;

    static {
        ModConfigSpec spec = null;
        ModConfigSpec.BooleanValue enabled = null;
        ModConfigSpec.IntValue maxActivePoints = null;
        ModConfigSpec.IntValue maxActiveCapsules = null;
        ModConfigSpec.IntValue maxActiveSpots = null;
        ModConfigSpec.IntValue maxActiveAreas = null;
        ModConfigSpec.IntValue maxShadowLights = null;
        ModConfigSpec.IntValue shadowSteps = null;
        ModConfigSpec.IntValue maxVolumetricLights = null;
        ModConfigSpec.DoubleValue volumetricScale = null;
        ModConfigSpec.DoubleValue specularScale = null;
        ModConfigSpec.DoubleValue globalStrength = null;
        ModConfigSpec.BooleanValue softVoxelShadows = null;
        ModConfigSpec.BooleanValue macroVoxelSkip = null;
        ModConfigSpec.BooleanValue xzReflectionCulling = null;
        ModConfigSpec.ConfigValue<String> textureSyntax = null;
        ModConfigSpec.BooleanValue autoHandoffTerrain = null;
        ModConfigSpec.BooleanValue autoHandoffVolumetric = null;
        ModConfigSpec.BooleanValue autoPatchAndSwitch = null;
        ModConfigSpec.BooleanValue autoStatusBanner = null;
        ModConfigSpec.BooleanValue autoTestProbeFirstPatch = null;

        try {
            ModConfigSpec.Builder builder = new ModConfigSpec.Builder();

            builder.comment("Arcane Light Bridge — Lighting & GPU Performance Budget").push("lighting");

            enabled = builder
                    .comment("Master toggle for Arcane Light Bridge GPU uploads and shader handoff.")
                    .define("enabled", true);

            maxActivePoints = builder
                    .comment("Maximum active point lights evaluated per frame (default 16, ABI max 48).")
                    .defineInRange("maxActivePoints", 16, 0, LightBufferLayout.MAX_POINT_LIGHTS_ABI);

            maxActiveCapsules = builder
                    .comment("Maximum active capsule/beam lights evaluated per frame (default 8, ABI max 32).")
                    .defineInRange("maxActiveCapsules", 8, 0, LightBufferLayout.MAX_CAPSULE_LIGHTS_ABI);

            maxActiveSpots = builder
                    .comment("Maximum active directional spot lights evaluated per frame (ABI v2.0, default 8, ABI max 16).")
                    .defineInRange("maxActiveSpots", 8, 0, LightBufferLayout.MAX_SPOT_LIGHTS_ABI);

            maxActiveAreas = builder
                    .comment("Maximum active planar area / ring / disc / rect lights evaluated per frame (ABI v2.0, default 8, ABI max 16).")
                    .defineInRange("maxActiveAreas", 8, 0, LightBufferLayout.MAX_AREA_LIGHTS_ABI);

            maxShadowLights = builder
                    .comment("Maximum priority lights allowed to cast 3D Voxel + Contact Shadows (default 6).")
                    .defineInRange("maxShadowLights", 6, 0, 16);

            shadowSteps = builder
                    .comment("Shadow quality / contact shadow raymarch steps (0 = off, 6 = medium, 10 = high, 14 = ultra).")
                    .defineInRange("shadowSteps", 10, 0, 16);

            maxVolumetricLights = builder
                    .comment("Maximum priority lights contributing to HDR volumetric fog scattering (default 4).")
                    .defineInRange("maxVolumetricLights", 4, 0, 16);

            volumetricScale = builder
                    .comment("Volumetric fog scattering strength multiplier (0.0 = off, 1.0 = default, 2.0 = intense).")
                    .defineInRange("volumetricScale", 1.0d, 0.0d, 2.0d);

            specularScale = builder
                    .comment("LabPBR GGX specular reflection strength multiplier on water, wet stone, and metals.")
                    .defineInRange("specularScale", 1.0d, 0.0d, 2.0d);

            globalStrength = builder
                    .comment("Master linear HDR radiance multiplier for all bridged lights.")
                    .defineInRange("globalStrength", 1.0d, 0.0d, 2.0d);

            softVoxelShadows = builder
                    .comment("Enable ABI v1.3+ Adaptive 2->4 tap Static-IGN Soft Penumbra Voxel Shadows on Tier-1 hero lights.")
                    .define("softVoxelShadows", true);

            macroVoxelSkip = builder
                    .comment("Enable ABI v1.3+ 4x4x4 Hierarchical Macro-Empty Skip to accelerate 3D voxel DDA rays across open air.")
                    .define("macroVoxelSkip", true);

            xzReflectionCulling = builder
                    .comment("Enable ABI v2.0 6x6 World-XZ Coarse Grid culling to cut water/glass mirror reflection GPU cost while preserving off-screen sky reflections.")
                    .define("xzReflectionCulling", true);

            builder.pop();

            builder.comment("Patcher & Auto-Handoff Settings").push("compat");

            textureSyntax = builder
                    .comment("Iris/Oculus shaders.properties binding syntax: CUSTOM_TEXTURE (customTexture.albLightTex, recommended for Iris 1.6+) or TEXTURE_STAGE (texture.<stage>.albLightTex).")
                    .define("textureSyntax", AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE.name());

            autoHandoffTerrain = builder
                    .comment("Automatically disable Zoltraak's built-in screen-space terrain glow while a patched shader pack is active.")
                    .define("autoHandoffTerrain", true);

            autoHandoffVolumetric = builder
                    .comment("Automatically disable Zoltraak's screen-space beam bloom ONLY when volumetric fog is active inside the patched shader pack.")
                    .define("autoHandoffVolumetric", true);

            autoPatchAndSwitch = builder
                    .comment("Automatically detect, patch (preserving .txt settings), upgrade old ABI packs, and activate supported shader packs when selected in Iris/Oculus (with auto-rollback on compile errors).")
                    .define("autoPatchAndSwitch", true);

            autoStatusBanner = builder
                    .comment("Show a concise 1-line 4-subsystem self-check status summary (Magic, Voxel, Water, Fog) when a patched shader pack activates in-world.")
                    .define("autoStatusBanner", true);

            autoTestProbeFirstPatch = builder
                    .comment("Automatically run the 8-second client-only Virtual Test Scene Probe once right after a shader pack finishes auto-patching for the first time.")
                    .define("autoTestProbeOnFirstPatch", true);

            builder.pop();
            spec = builder.build();
        } catch (LinkageError ignored) {
            // Headless unit test environments omit Log4j needed by ModConfigSpec.<clinit>();
            // all getters/setters fall back cleanly to safe defaults.
        }

        SPEC = spec;
        ENABLED = enabled;
        MAX_ACTIVE_POINTS = maxActivePoints;
        MAX_ACTIVE_CAPSULES = maxActiveCapsules;
        MAX_ACTIVE_SPOTS = maxActiveSpots;
        MAX_ACTIVE_AREAS = maxActiveAreas;
        MAX_SHADOW_LIGHTS = maxShadowLights;
        SHADOW_STEPS = shadowSteps;
        MAX_VOLUMETRIC_LIGHTS = maxVolumetricLights;
        VOLUMETRIC_SCALE = volumetricScale;
        SPECULAR_SCALE = specularScale;
        GLOBAL_STRENGTH = globalStrength;
        SOFT_VOXEL_SHADOWS = softVoxelShadows;
        MACRO_VOXEL_SKIP = macroVoxelSkip;
        XZ_REFLECTION_CULLING = xzReflectionCulling;
        TEXTURE_SYNTAX = textureSyntax;
        AUTO_HANDOFF_TERRAIN = autoHandoffTerrain;
        AUTO_HANDOFF_VOLUMETRIC = autoHandoffVolumetric;
        AUTO_PATCH_AND_SWITCH = autoPatchAndSwitch;
        AUTO_STATUS_BANNER = autoStatusBanner;
        AUTO_TEST_PROBE_FIRST_PATCH = autoTestProbeFirstPatch;
    }

    private ArcaneLightConfig() {}

    public static boolean isEnabled() {
        try { return ENABLED.get(); } catch (Throwable t) { return true; }
    }

    public static void setEnabled(boolean enabled) {
        cachedPackConfig = null;
        try { ENABLED.set(enabled); } catch (Throwable ignored) {}
    }

    public static int getMaxActivePoints() {
        try { return MAX_ACTIVE_POINTS.get(); } catch (Throwable t) { return 16; }
    }

    public static void setMaxActivePoints(int value) {
        cachedPackConfig = null;
        int clamped = Math.max(0, Math.min(LightBufferLayout.MAX_POINT_LIGHTS_ABI, value));
        try { MAX_ACTIVE_POINTS.set(clamped); } catch (Throwable ignored) {}
    }

    public static int getMaxActiveCapsules() {
        try { return MAX_ACTIVE_CAPSULES.get(); } catch (Throwable t) { return 8; }
    }

    public static void setMaxActiveCapsules(int value) {
        cachedPackConfig = null;
        int clamped = Math.max(0, Math.min(LightBufferLayout.MAX_CAPSULE_LIGHTS_ABI, value));
        try { MAX_ACTIVE_CAPSULES.set(clamped); } catch (Throwable ignored) {}
    }

    public static int getMaxActiveSpots() {
        try { return MAX_ACTIVE_SPOTS.get(); } catch (Throwable t) { return 8; }
    }

    public static void setMaxActiveSpots(int value) {
        cachedPackConfig = null;
        int clamped = Math.max(0, Math.min(LightBufferLayout.MAX_SPOT_LIGHTS_ABI, value));
        try { MAX_ACTIVE_SPOTS.set(clamped); } catch (Throwable ignored) {}
    }

    public static int getMaxActiveAreas() {
        try { return MAX_ACTIVE_AREAS.get(); } catch (Throwable t) { return 8; }
    }

    public static void setMaxActiveAreas(int value) {
        cachedPackConfig = null;
        int clamped = Math.max(0, Math.min(LightBufferLayout.MAX_AREA_LIGHTS_ABI, value));
        try { MAX_ACTIVE_AREAS.set(clamped); } catch (Throwable ignored) {}
    }

    public static int getMaxShadowLights() {
        try { return MAX_SHADOW_LIGHTS.get(); } catch (Throwable t) { return 6; }
    }

    public static void setMaxShadowLights(int value) {
        cachedPackConfig = null;
        int clamped = Math.max(0, Math.min(16, value));
        try { MAX_SHADOW_LIGHTS.set(clamped); } catch (Throwable ignored) {}
    }

    public static int getShadowSteps() {
        try { return SHADOW_STEPS.get(); } catch (Throwable t) { return 10; }
    }

    public static void setShadowSteps(int value) {
        cachedPackConfig = null;
        int clamped = Math.max(0, Math.min(16, value));
        try { SHADOW_STEPS.set(clamped); } catch (Throwable ignored) {}
    }

    public static int getMaxVolumetricLights() {
        try { return MAX_VOLUMETRIC_LIGHTS.get(); } catch (Throwable t) { return 4; }
    }

    public static void setMaxVolumetricLights(int value) {
        cachedPackConfig = null;
        int clamped = Math.max(0, Math.min(16, value));
        try { MAX_VOLUMETRIC_LIGHTS.set(clamped); } catch (Throwable ignored) {}
    }

    public static float getVolumetricScale() {
        try { return VOLUMETRIC_SCALE.get().floatValue(); } catch (Throwable t) { return 1.0f; }
    }

    public static void setVolumetricScale(double value) {
        cachedPackConfig = null;
        double clamped = Double.isFinite(value) ? Math.max(0.0d, Math.min(2.0d, value)) : 1.0d;
        try { VOLUMETRIC_SCALE.set(clamped); } catch (Throwable ignored) {}
    }

    public static float getSpecularScale() {
        try { return SPECULAR_SCALE.get().floatValue(); } catch (Throwable t) { return 1.0f; }
    }

    public static void setSpecularScale(double value) {
        cachedPackConfig = null;
        double clamped = Double.isFinite(value) ? Math.max(0.0d, Math.min(2.0d, value)) : 1.0d;
        try { SPECULAR_SCALE.set(clamped); } catch (Throwable ignored) {}
    }

    public static float getGlobalStrength() {
        try { return GLOBAL_STRENGTH.get().floatValue(); } catch (Throwable t) { return 1.0f; }
    }

    public static void setGlobalStrength(double value) {
        cachedPackConfig = null;
        double clamped = Double.isFinite(value) ? Math.max(0.0d, Math.min(2.0d, value)) : 1.0d;
        try { GLOBAL_STRENGTH.set(clamped); } catch (Throwable ignored) {}
    }

    public static boolean isSoftVoxelShadowsEnabled() {
        try { return SOFT_VOXEL_SHADOWS.get(); } catch (Throwable t) { return true; }
    }

    public static void setSoftVoxelShadowsEnabled(boolean enabled) {
        try { SOFT_VOXEL_SHADOWS.set(enabled); } catch (Throwable ignored) {}
    }

    public static boolean isMacroVoxelSkipEnabled() {
        try { return MACRO_VOXEL_SKIP.get(); } catch (Throwable t) { return true; }
    }

    public static void setMacroVoxelSkipEnabled(boolean enabled) {
        try { MACRO_VOXEL_SKIP.set(enabled); } catch (Throwable ignored) {}
    }

    public static boolean isXzReflectionCullingEnabled() {
        try { return XZ_REFLECTION_CULLING.get(); } catch (Throwable t) { return true; }
    }

    public static void setXzReflectionCullingEnabled(boolean enabled) {
        try { XZ_REFLECTION_CULLING.set(enabled); } catch (Throwable ignored) {}
    }

    public static AnchorPatchEngine.TextureSyntax getTextureSyntax() {
        try {
            String raw = TEXTURE_SYNTAX.get();
            if ("TEXTURE_STAGE".equalsIgnoreCase(raw)) {
                return AnchorPatchEngine.TextureSyntax.TEXTURE_STAGE;
            }
        } catch (Throwable ignored) {
        }
        return AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE;
    }

    public static void setTextureSyntax(AnchorPatchEngine.TextureSyntax syntax) {
        String name = (syntax != null ? syntax : AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE).name();
        try { TEXTURE_SYNTAX.set(name); } catch (Throwable ignored) {}
    }

    public static boolean isAutoHandoffTerrain() {
        try { return AUTO_HANDOFF_TERRAIN.get(); } catch (Throwable t) { return true; }
    }

    public static void setAutoHandoffTerrain(boolean enabled) {
        try { AUTO_HANDOFF_TERRAIN.set(enabled); } catch (Throwable ignored) {}
    }

    public static boolean isAutoHandoffVolumetric() {
        try { return AUTO_HANDOFF_VOLUMETRIC.get(); } catch (Throwable t) { return true; }
    }

    public static void setAutoHandoffVolumetric(boolean enabled) {
        try { AUTO_HANDOFF_VOLUMETRIC.set(enabled); } catch (Throwable ignored) {}
    }

    public static boolean isAutoPatchAndSwitchEnabled() {
        try { return AUTO_PATCH_AND_SWITCH.get(); } catch (Throwable t) { return true; }
    }

    public static void setAutoPatchAndSwitchEnabled(boolean enabled) {
        try { AUTO_PATCH_AND_SWITCH.set(enabled); } catch (Throwable ignored) {}
    }

    public static boolean isAutoStatusBannerEnabled() {
        try { return AUTO_STATUS_BANNER.get(); } catch (Throwable t) { return true; }
    }

    public static void setAutoStatusBannerEnabled(boolean enabled) {
        try { AUTO_STATUS_BANNER.set(enabled); } catch (Throwable ignored) {}
    }

    public static boolean isAutoTestProbeOnFirstPatchEnabled() {
        try { return AUTO_TEST_PROBE_FIRST_PATCH.get(); } catch (Throwable t) { return true; }
    }

    public static void setAutoTestProbeOnFirstPatchEnabled(boolean enabled) {
        try { AUTO_TEST_PROBE_FIRST_PATCH.set(enabled); } catch (Throwable ignored) {}
    }

    /**
     * Returns a cached {@link LightBufferLayout.PackConfig} with zero steady-state heap allocations,
     * automatically rebuilding only when any config value changes (including external TOML hot-reloads).
     */
    public static LightBufferLayout.PackConfig toPackConfig() {
        int maxPts = getMaxActivePoints();
        int maxCaps = getMaxActiveCapsules();
        int maxSpots = getMaxActiveSpots();
        int maxAreas = getMaxActiveAreas();
        int maxShad = getMaxShadowLights();
        int maxVol = getMaxVolumetricLights();
        int steps = getShadowSteps();
        float volScale = getVolumetricScale();
        float specScale = getSpecularScale();
        float strength = isEnabled() ? getGlobalStrength() : 0.0f;

        LightBufferLayout.PackConfig cur = cachedPackConfig;
        if (cur != null
                && cur.maxActivePoints() == maxPts
                && cur.maxActiveCapsules() == maxCaps
                && cur.maxActiveSpots() == maxSpots
                && cur.maxActiveAreas() == maxAreas
                && cur.maxShadowLights() == maxShad
                && cur.maxVolumetricLights() == maxVol
                && cur.shadowSteps() == steps
                && Float.compare(cur.volumetricScale(), volScale) == 0
                && Float.compare(cur.specularScale(), specScale) == 0
                && Float.compare(cur.globalStrength(), strength) == 0) {
            return cur;
        }
        LightBufferLayout.PackConfig updated = new LightBufferLayout.PackConfig(
                maxPts, maxCaps, maxShad, maxVol, steps, volScale, specScale, strength, maxSpots, maxAreas
        );
        cachedPackConfig = updated;
        return updated;
    }

    public static void saveSafely() {
        cachedPackConfig = null;
        try {
            SPEC.save();
        } catch (Throwable ignored) {
        }
    }
}
