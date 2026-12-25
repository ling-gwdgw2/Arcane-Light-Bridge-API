// Copyright (c) 2026 Aling7788565. All Rights Reserved.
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
    public static final ModConfigSpec.IntValue MAX_SHADOW_LIGHTS;
    public static final ModConfigSpec.IntValue SHADOW_STEPS;
    public static final ModConfigSpec.IntValue MAX_VOLUMETRIC_LIGHTS;
    public static final ModConfigSpec.DoubleValue VOLUMETRIC_SCALE;
    public static final ModConfigSpec.DoubleValue SPECULAR_SCALE;
    public static final ModConfigSpec.DoubleValue GLOBAL_STRENGTH;
    public static final ModConfigSpec.BooleanValue SOFT_VOXEL_SHADOWS;
    public static final ModConfigSpec.BooleanValue MACRO_VOXEL_SKIP;
    public static final ModConfigSpec.ConfigValue<String> TEXTURE_SYNTAX;
    public static final ModConfigSpec.BooleanValue AUTO_HANDOFF_TERRAIN;
    public static final ModConfigSpec.BooleanValue AUTO_HANDOFF_VOLUMETRIC;
    public static final ModConfigSpec.BooleanValue AUTO_PATCH_AND_SWITCH;
    public static final ModConfigSpec.BooleanValue AUTO_STATUS_BANNER;
    public static final ModConfigSpec.BooleanValue AUTO_TEST_PROBE_FIRST_PATCH;

    private static volatile LightBufferLayout.PackConfig cachedPackConfig;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();

        builder.comment("Arcane Light Bridge — Lighting & GPU Performance Budget").push("lighting");

        ENABLED = builder
                .comment("Master toggle for Arcane Light Bridge GPU uploads and shader handoff.")
                .define("enabled", true);

        MAX_ACTIVE_POINTS = builder
                .comment("Maximum active point lights evaluated per frame (default 16, ABI max 48).")
                .defineInRange("maxActivePoints", 16, 0, LightBufferLayout.MAX_POINT_LIGHTS_ABI);

        MAX_ACTIVE_CAPSULES = builder
                .comment("Maximum active capsule/beam lights evaluated per frame (default 8, ABI max 32).")
                .defineInRange("maxActiveCapsules", 8, 0, LightBufferLayout.MAX_CAPSULE_LIGHTS_ABI);

        MAX_SHADOW_LIGHTS = builder
                .comment("Maximum priority lights allowed to cast 3D Voxel + Contact Shadows (default 6).")
                .defineInRange("maxShadowLights", 6, 0, 16);

        SHADOW_STEPS = builder
                .comment("Shadow quality / contact shadow raymarch steps (0 = off, 6 = medium, 10 = high, 14 = ultra).")
                .defineInRange("shadowSteps", 10, 0, 16);

        MAX_VOLUMETRIC_LIGHTS = builder
                .comment("Maximum priority lights contributing to HDR volumetric fog scattering (default 4).")
                .defineInRange("maxVolumetricLights", 4, 0, 16);

        VOLUMETRIC_SCALE = builder
                .comment("Volumetric fog scattering strength multiplier (0.0 = off, 1.0 = default, 2.0 = intense).")
                .defineInRange("volumetricScale", 1.0d, 0.0d, 2.0d);

        SPECULAR_SCALE = builder
                .comment("LabPBR GGX specular reflection strength multiplier on water, wet stone, and metals.")
                .defineInRange("specularScale", 1.0d, 0.0d, 2.0d);

        GLOBAL_STRENGTH = builder
                .comment("Master linear HDR radiance multiplier for all bridged lights.")
                .defineInRange("globalStrength", 1.0d, 0.0d, 2.0d);

        SOFT_VOXEL_SHADOWS = builder
                .comment("Enable ABI v1.3 Adaptive 2->4 tap Static-IGN Soft Penumbra Voxel Shadows on Tier-1 hero lights (requires ABI v1.3 patched shader pack).")
                .define("softVoxelShadows", true);

        MACRO_VOXEL_SKIP = builder
                .comment("Enable ABI v1.3 4x4x4 Hierarchical Macro-Empty Skip to accelerate 3D voxel DDA rays across open air (requires ABI v1.3 patched shader pack).")
                .define("macroVoxelSkip", true);

        builder.pop();

        builder.comment("Patcher & Auto-Handoff Settings").push("compat");

        TEXTURE_SYNTAX = builder
                .comment("Iris/Oculus shaders.properties binding syntax: CUSTOM_TEXTURE (customTexture.albLightTex, recommended for Iris 1.6+) or TEXTURE_STAGE (texture.<stage>.albLightTex).")
                .define("textureSyntax", AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE.name());

        AUTO_HANDOFF_TERRAIN = builder
                .comment("Automatically disable Zoltraak's built-in screen-space terrain glow while a patched shader pack is active.")
                .define("autoHandoffTerrain", true);

        AUTO_HANDOFF_VOLUMETRIC = builder
                .comment("Automatically disable Zoltraak's screen-space beam bloom ONLY when volumetric fog is active inside the patched shader pack.")
                .define("autoHandoffVolumetric", true);

        AUTO_PATCH_AND_SWITCH = builder
                .comment("Automatically detect, patch (preserving .txt settings), upgrade old ABI packs, and activate supported shader packs when selected in Iris/Oculus (with auto-rollback on compile errors).")
                .define("autoPatchAndSwitch", true);

        AUTO_STATUS_BANNER = builder
                .comment("Show a concise 1-line 4-subsystem self-check status summary (Magic, Voxel, Water, Fog) when a patched shader pack activates in-world.")
                .define("autoStatusBanner", true);

        AUTO_TEST_PROBE_FIRST_PATCH = builder
                .comment("Automatically run the 8-second client-only Virtual Test Scene Probe once right after a shader pack finishes auto-patching for the first time.")
                .define("autoTestProbeOnFirstPatch", true);

        builder.pop();
        SPEC = builder.build();
    }

    private ArcaneLightConfig() {}

    public static boolean isEnabled() {
        try { return ENABLED.get(); } catch (Throwable t) { return true; }
    }

    public static int getMaxActivePoints() {
        try { return MAX_ACTIVE_POINTS.get(); } catch (Throwable t) { return 16; }
    }

    public static int getMaxActiveCapsules() {
        try { return MAX_ACTIVE_CAPSULES.get(); } catch (Throwable t) { return 8; }
    }

    public static int getMaxShadowLights() {
        try { return MAX_SHADOW_LIGHTS.get(); } catch (Throwable t) { return 6; }
    }

    public static int getShadowSteps() {
        try { return SHADOW_STEPS.get(); } catch (Throwable t) { return 10; }
    }

    public static int getMaxVolumetricLights() {
        try { return MAX_VOLUMETRIC_LIGHTS.get(); } catch (Throwable t) { return 4; }
    }

    public static float getVolumetricScale() {
        try { return VOLUMETRIC_SCALE.get().floatValue(); } catch (Throwable t) { return 1.0f; }
    }

    public static float getSpecularScale() {
        try { return SPECULAR_SCALE.get().floatValue(); } catch (Throwable t) { return 1.0f; }
    }

    public static float getGlobalStrength() {
        try { return GLOBAL_STRENGTH.get().floatValue(); } catch (Throwable t) { return 1.0f; }
    }

    public static boolean isSoftVoxelShadowsEnabled() {
        try { return SOFT_VOXEL_SHADOWS.get(); } catch (Throwable t) { return true; }
    }

    public static boolean isMacroVoxelSkipEnabled() {
        try { return MACRO_VOXEL_SKIP.get(); } catch (Throwable t) { return true; }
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

    public static boolean isAutoHandoffTerrain() {
        try { return AUTO_HANDOFF_TERRAIN.get(); } catch (Throwable t) { return true; }
    }

    public static boolean isAutoHandoffVolumetric() {
        try { return AUTO_HANDOFF_VOLUMETRIC.get(); } catch (Throwable t) { return true; }
    }

    public static boolean isAutoPatchAndSwitchEnabled() {
        try { return AUTO_PATCH_AND_SWITCH.get(); } catch (Throwable t) { return true; }
    }

    public static boolean isAutoStatusBannerEnabled() {
        try { return AUTO_STATUS_BANNER.get(); } catch (Throwable t) { return true; }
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
                && cur.maxShadowLights() == maxShad
                && cur.maxVolumetricLights() == maxVol
                && cur.shadowSteps() == steps
                && Float.compare(cur.volumetricScale(), volScale) == 0
                && Float.compare(cur.specularScale(), specScale) == 0
                && Float.compare(cur.globalStrength(), strength) == 0) {
            return cur;
        }
        LightBufferLayout.PackConfig updated = new LightBufferLayout.PackConfig(
                maxPts, maxCaps, maxShad, maxVol, steps, volScale, specScale, strength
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
