// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.test;

import com.frierenflight.arcanelight.api.LightBufferLayout;
import com.frierenflight.arcanelight.config.ArcaneLightConfig;
import com.frierenflight.arcanelight.patcher.AnchorPatchEngine;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

/**
 * Pure-Java unit tests verifying the decoupled zero-dependency Flat-TOML {@link ArcaneLightConfig}
 * engine: v1.0/v1.1 NightConfig TOML compatibility, 20-key round-trip persistence, bounds clamping,
 * malformed/NaN recovery, BOM/CRLF tolerance, external mtime hot-reload, and zero-GC PackConfig cache.
 */
public final class ArcaneLightConfigTest {

    @UnitTest
    public void testLegacyNeoForgeTomlUpgradeAndPreservation() throws Exception {
        Path tmpDir = Files.createTempDirectory("alb_cfg_legacy_");
        try {
            ArcaneLightConfig.resetForTest();
            Path cfgPath = tmpDir.resolve(ArcaneLightConfig.CONFIG_FILE_NAME);
            // Simulate a real v1.1 NightConfig/ModConfigSpec TOML file with UTF-8 BOM, CRLF, and comments
            String legacyToml = "\uFEFF#Arcane Light Bridge — Lighting & GPU Performance Budget\r\n"
                    + "[lighting]\r\n"
                    + "\t#Master toggle\r\n"
                    + "\tenabled = false\r\n"
                    + "\tmaxActivePoints = 24 # inline comment\r\n"
                    + "\tmaxActiveCapsules = 12\r\n"
                    + "\tmaxShadowLights = 9\r\n"
                    + "\tshadowSteps = 14\r\n"
                    + "\tmaxVolumetricLights = 6\r\n"
                    + "\tvolumetricScale = 1.35\r\n"
                    + "\tspecularScale = 0.65\r\n"
                    + "\tglobalStrength = 1.5\r\n"
                    + "\tsoftVoxelShadows = false\r\n"
                    + "\tmacroVoxelSkip = false\r\n"
                    + "\r\n"
                    + "[compat]\r\n"
                    + "\ttextureSyntax = \"TEXTURE_STAGE\"\r\n"
                    + "\tautoHandoffTerrain = false\r\n"
                    + "\tautoHandoffVolumetric = false\r\n"
                    + "\tautoPatchAndSwitch = false\r\n"
                    + "\tautoStatusBanner = false\r\n"
                    + "\tautoTestProbeOnFirstPatch = false\r\n"
                    + "\tunknownLegacyKey = \"ignored\"\r\n";
            Files.writeString(cfgPath, legacyToml, StandardCharsets.UTF_8);

            ArcaneLightConfig.loadFromPath(cfgPath);

            Assertions.assertFalse(ArcaneLightConfig.isEnabled(), "enabled must load from legacy TOML");
            Assertions.assertEquals(24, ArcaneLightConfig.getMaxActivePoints(), "maxActivePoints");
            Assertions.assertEquals(12, ArcaneLightConfig.getMaxActiveCapsules(), "maxActiveCapsules");
            // Missing ABI v2.0 keys should fall back to safe defaults AND be upgraded on disk
            Assertions.assertEquals(8, ArcaneLightConfig.getMaxActiveSpots(), "missing maxActiveSpots defaults to 8");
            Assertions.assertEquals(8, ArcaneLightConfig.getMaxActiveAreas(), "missing maxActiveAreas defaults to 8");
            Assertions.assertTrue(ArcaneLightConfig.isXzReflectionCullingEnabled(), "missing xzReflectionCulling defaults to true");
            Assertions.assertEquals(9, ArcaneLightConfig.getMaxShadowLights(), "maxShadowLights");
            Assertions.assertEquals(14, ArcaneLightConfig.getShadowSteps(), "shadowSteps");
            Assertions.assertEquals(6, ArcaneLightConfig.getMaxVolumetricLights(), "maxVolumetricLights");
            Assertions.assertEquals(1.35, ArcaneLightConfig.getVolumetricScale(), 1e-4, "volumetricScale");
            Assertions.assertEquals(0.65, ArcaneLightConfig.getSpecularScale(), 1e-4, "specularScale");
            Assertions.assertEquals(1.50, ArcaneLightConfig.getGlobalStrength(), 1e-4, "globalStrength");
            Assertions.assertFalse(ArcaneLightConfig.isSoftVoxelShadowsEnabled(), "softVoxelShadows");
            Assertions.assertFalse(ArcaneLightConfig.isMacroVoxelSkipEnabled(), "macroVoxelSkip");
            Assertions.assertEquals(AnchorPatchEngine.TextureSyntax.TEXTURE_STAGE, ArcaneLightConfig.getTextureSyntax(), "textureSyntax");
            Assertions.assertFalse(ArcaneLightConfig.isAutoHandoffTerrain(), "autoHandoffTerrain");
            Assertions.assertFalse(ArcaneLightConfig.isAutoHandoffVolumetric(), "autoHandoffVolumetric");
            Assertions.assertFalse(ArcaneLightConfig.isAutoPatchAndSwitchEnabled(), "autoPatchAndSwitch");
            Assertions.assertFalse(ArcaneLightConfig.isAutoStatusBannerEnabled(), "autoStatusBanner");
            Assertions.assertFalse(ArcaneLightConfig.isAutoTestProbeOnFirstPatchEnabled(), "autoTestProbeOnFirstPatch");

            // File should now contain upgraded keys written cleanly
            String upgraded = Files.readString(cfgPath, StandardCharsets.UTF_8);
            Assertions.assertTrue(upgraded.contains("maxActiveSpots = 8"), "upgraded TOML should include maxActiveSpots");
            Assertions.assertTrue(upgraded.contains("xzReflectionCulling = true"), "upgraded TOML should include xzReflectionCulling");
            Assertions.assertTrue(upgraded.contains("maxActivePoints = 24"), "upgraded TOML must preserve user values");
        } finally {
            ArcaneLightConfig.resetForTest();
            deleteDir(tmpDir);
        }
    }

    @UnitTest
    public void testAllTwentyKeysRoundTripSaveAndReload() throws Exception {
        Path tmpDir = Files.createTempDirectory("alb_cfg_rt_");
        try {
            ArcaneLightConfig.resetForTest();
            Path cfgPath = tmpDir.resolve(ArcaneLightConfig.CONFIG_FILE_NAME);
            ArcaneLightConfig.loadFromPath(cfgPath);
            Assertions.assertTrue(Files.isRegularFile(cfgPath), "Missing config must be auto-created on first load");

            ArcaneLightConfig.setEnabled(true);
            ArcaneLightConfig.setMaxActivePoints(36);
            ArcaneLightConfig.setMaxActiveCapsules(20);
            ArcaneLightConfig.setMaxActiveSpots(14);
            ArcaneLightConfig.setMaxActiveAreas(11);
            ArcaneLightConfig.setMaxShadowLights(10);
            ArcaneLightConfig.setShadowSteps(12);
            ArcaneLightConfig.setMaxVolumetricLights(7);
            ArcaneLightConfig.setVolumetricScale(1.75);
            ArcaneLightConfig.setSpecularScale(0.45);
            ArcaneLightConfig.setGlobalStrength(1.25);
            ArcaneLightConfig.setSoftVoxelShadowsEnabled(false);
            ArcaneLightConfig.setMacroVoxelSkipEnabled(false);
            ArcaneLightConfig.setXzReflectionCullingEnabled(false);
            ArcaneLightConfig.setTextureSyntax(AnchorPatchEngine.TextureSyntax.TEXTURE_STAGE);
            ArcaneLightConfig.setAutoHandoffTerrain(false);
            ArcaneLightConfig.setAutoHandoffVolumetric(true);
            ArcaneLightConfig.setAutoPatchAndSwitchEnabled(false);
            ArcaneLightConfig.setAutoStatusBannerEnabled(false);
            ArcaneLightConfig.setAutoTestProbeOnFirstPatchEnabled(false);
            ArcaneLightConfig.saveSafely();

            // Reset in-memory values then reload from disk
            ArcaneLightConfig.resetToDefaults();
            Assertions.assertEquals(16, ArcaneLightConfig.getMaxActivePoints(), "resetToDefaults restores 16");
            ArcaneLightConfig.loadFromPath(cfgPath);

            Assertions.assertTrue(ArcaneLightConfig.isEnabled(), "enabled");
            Assertions.assertEquals(36, ArcaneLightConfig.getMaxActivePoints(), "maxActivePoints");
            Assertions.assertEquals(20, ArcaneLightConfig.getMaxActiveCapsules(), "maxActiveCapsules");
            Assertions.assertEquals(14, ArcaneLightConfig.getMaxActiveSpots(), "maxActiveSpots");
            Assertions.assertEquals(11, ArcaneLightConfig.getMaxActiveAreas(), "maxActiveAreas");
            Assertions.assertEquals(10, ArcaneLightConfig.getMaxShadowLights(), "maxShadowLights");
            Assertions.assertEquals(12, ArcaneLightConfig.getShadowSteps(), "shadowSteps");
            Assertions.assertEquals(7, ArcaneLightConfig.getMaxVolumetricLights(), "maxVolumetricLights");
            Assertions.assertEquals(1.75, ArcaneLightConfig.getVolumetricScale(), 1e-4, "volumetricScale");
            Assertions.assertEquals(0.45, ArcaneLightConfig.getSpecularScale(), 1e-4, "specularScale");
            Assertions.assertEquals(1.25, ArcaneLightConfig.getGlobalStrength(), 1e-4, "globalStrength");
            Assertions.assertFalse(ArcaneLightConfig.isSoftVoxelShadowsEnabled(), "softVoxelShadows");
            Assertions.assertFalse(ArcaneLightConfig.isMacroVoxelSkipEnabled(), "macroVoxelSkip");
            Assertions.assertFalse(ArcaneLightConfig.isXzReflectionCullingEnabled(), "xzReflectionCulling");
            Assertions.assertEquals(AnchorPatchEngine.TextureSyntax.TEXTURE_STAGE, ArcaneLightConfig.getTextureSyntax(), "textureSyntax");
            Assertions.assertFalse(ArcaneLightConfig.isAutoHandoffTerrain(), "autoHandoffTerrain");
            Assertions.assertTrue(ArcaneLightConfig.isAutoHandoffVolumetric(), "autoHandoffVolumetric");
            Assertions.assertFalse(ArcaneLightConfig.isAutoPatchAndSwitchEnabled(), "autoPatchAndSwitch");
            Assertions.assertFalse(ArcaneLightConfig.isAutoStatusBannerEnabled(), "autoStatusBanner");
            Assertions.assertFalse(ArcaneLightConfig.isAutoTestProbeOnFirstPatchEnabled(), "autoTestProbeOnFirstPatch");
        } finally {
            ArcaneLightConfig.resetForTest();
            deleteDir(tmpDir);
        }
    }

    @UnitTest
    public void testClampingMalformedValuesAndHotReload() throws Exception {
        Path tmpDir = Files.createTempDirectory("alb_cfg_clamp_");
        try {
            ArcaneLightConfig.resetForTest();
            Path cfgPath = tmpDir.resolve(ArcaneLightConfig.CONFIG_FILE_NAME);
            String badToml = "[lighting]\n"
                    + "enabled = not_a_bool\n"
                    + "maxActivePoints = 9999\n"
                    + "maxActiveCapsules = -50\n"
                    + "maxActiveSpots = 100\n"
                    + "maxActiveAreas = -1\n"
                    + "volumetricScale = NaN\n"
                    + "specularScale = 9.5\n"
                    + "globalStrength = -3.0\n"
                    + "[compat]\n"
                    + "textureSyntax = \"INVALID_SYNTAX\"\n";
            Files.writeString(cfgPath, badToml, StandardCharsets.UTF_8);

            ArcaneLightConfig.loadFromPath(cfgPath);
            Assertions.assertTrue(ArcaneLightConfig.isEnabled(), "invalid bool retains default true");
            Assertions.assertEquals(LightBufferLayout.MAX_POINT_LIGHTS_ABI, ArcaneLightConfig.getMaxActivePoints(), "clamped to 48");
            Assertions.assertEquals(0, ArcaneLightConfig.getMaxActiveCapsules(), "clamped to 0");
            Assertions.assertEquals(LightBufferLayout.MAX_SPOT_LIGHTS_ABI, ArcaneLightConfig.getMaxActiveSpots(), "clamped to 16");
            Assertions.assertEquals(0, ArcaneLightConfig.getMaxActiveAreas(), "clamped to 0");
            Assertions.assertEquals(1.0, ArcaneLightConfig.getVolumetricScale(), 1e-4, "NaN retains default 1.0");
            Assertions.assertEquals(2.0, ArcaneLightConfig.getSpecularScale(), 1e-4, "clamped to 2.0");
            Assertions.assertEquals(0.0, ArcaneLightConfig.getGlobalStrength(), 1e-4, "clamped to 0.0");
            Assertions.assertEquals(AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, ArcaneLightConfig.getTextureSyntax(), "invalid syntax defaults to CUSTOM_TEXTURE");

            // Zero-GC PackConfig caching check
            LightBufferLayout.PackConfig c1 = ArcaneLightConfig.toPackConfig();
            LightBufferLayout.PackConfig c2 = ArcaneLightConfig.toPackConfig();
            Assertions.assertTrue(c1 == c2, "Steady-state toPackConfig() must return cached instance");

            // Simulate external manual edit on disk + mtime bump -> reloadIfModified()
            String edited = Files.readString(cfgPath, StandardCharsets.UTF_8)
                    .replace("maxActivePoints = 48", "maxActivePoints = 30");
            Files.writeString(cfgPath, edited, StandardCharsets.UTF_8);
            Files.setLastModifiedTime(cfgPath, FileTime.fromMillis(System.currentTimeMillis() + 5000L));

            ArcaneLightConfig.reloadIfModified();
            Assertions.assertEquals(30, ArcaneLightConfig.getMaxActivePoints(), "reloadIfModified must pick up external edit");
            LightBufferLayout.PackConfig c3 = ArcaneLightConfig.toPackConfig();
            Assertions.assertTrue(c3 != c1 && c3.maxActivePoints() == 30, "PackConfig must rebuild after reload");
        } finally {
            ArcaneLightConfig.resetForTest();
            deleteDir(tmpDir);
        }
    }

    private static void deleteDir(Path dir) {
        if (dir == null || !Files.exists(dir)) return;
        try (var stream = Files.walk(dir)) {
            stream.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (Exception ignored) {}
            });
        } catch (Exception ignored) {
        }
    }
}
