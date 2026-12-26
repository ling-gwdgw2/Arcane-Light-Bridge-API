// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.config;

import com.frierenflight.arcanelight.api.LightBufferLayout;
import com.frierenflight.arcanelight.patcher.AnchorPatchEngine;
import com.frierenflight.arcanelight.platform.Services;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Loader-agnostic, zero-dependency Pure-Java client configuration for Arcane Light Bridge.
 *
 * <p>Reads and atomically writes the canonical {@code config/arcanelight_bridge-client.toml}
 * file across NeoForge, Forge, and Fabric with 100% backward compatibility for v1.0/v1.1
 * NightConfig/ModConfigSpec TOML files, zero external config dependencies, and zero-GC
 * {@link #toPackConfig()} caching on the render thread.
 */
public final class ArcaneLightConfig {

    public static final String CONFIG_FILE_NAME = "arcanelight_bridge-client.toml";

    private static final int TOTAL_KNOWN_KEYS = 20;
    private static final Object IO_LOCK = new Object();

    // [lighting]
    private static volatile boolean enabled = true;
    private static volatile int maxActivePoints = 16;
    private static volatile int maxActiveCapsules = 8;
    private static volatile int maxActiveSpots = 8;
    private static volatile int maxActiveAreas = 8;
    private static volatile int maxShadowLights = 6;
    private static volatile int shadowSteps = 10;
    private static volatile int maxVolumetricLights = 4;
    private static volatile double volumetricScale = 1.0d;
    private static volatile double specularScale = 1.0d;
    private static volatile double globalStrength = 1.0d;
    private static volatile boolean softVoxelShadows = true;
    private static volatile boolean macroVoxelSkip = true;
    private static volatile boolean xzReflectionCulling = true;

    // [compat]
    private static volatile AnchorPatchEngine.TextureSyntax textureSyntax = AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE;
    private static volatile boolean autoHandoffTerrain = true;
    private static volatile boolean autoHandoffVolumetric = true;
    private static volatile boolean autoPatchAndSwitch = true;
    private static volatile boolean autoStatusBanner = true;
    private static volatile boolean autoTestProbeFirstPatch = true;

    private static volatile LightBufferLayout.PackConfig cachedPackConfig;
    private static volatile Path activeConfigPath;
    private static volatile long lastLoadedMtimeMs = Long.MIN_VALUE;
    private static volatile boolean loadedOnce = false;

    private ArcaneLightConfig() {}

    /** Loads {@code config/arcanelight_bridge-client.toml} once using the active platform's config directory. */
    public static void load() {
        synchronized (IO_LOCK) {
            if (loadedOnce && activeConfigPath != null) {
                return;
            }
            Path path = resolveDefaultConfigPath();
            if (path == null) {
                loadedOnce = true;
                return;
            }
            loadFromPath(path);
        }
    }

    /**
     * Loads settings from the specified TOML file (creating it with commented defaults if missing,
     * or upgrading it in-place if newly added keys were absent from an older config file).
     */
    public static void loadFromPath(Path path) {
        if (path == null) {
            return;
        }
        synchronized (IO_LOCK) {
            activeConfigPath = path;
            resetFieldsToDefaults();
            cachedPackConfig = null;
            loadedOnce = true;

            if (!Files.isRegularFile(path)) {
                saveToPath(path);
                return;
            }

            try {
                List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
                int recognizedKeys = parseTomlLines(lines);
                lastLoadedMtimeMs = readMtimeMillis(path);
                if (recognizedKeys < TOTAL_KNOWN_KEYS) {
                    // Upgrade older v1.0/v1.1 TOML cleanly so new keys appear documented while preserving user values
                    saveToPath(path);
                }
            } catch (Throwable t) {
                System.err.println("[ArcaneLightBridge] Failed reading config '" + path
                        + "' (using safe defaults): " + t.getMessage());
                lastLoadedMtimeMs = readMtimeMillis(path);
            }
        }
    }

    /** Re-reads the active config file only if its modification timestamp changed on disk. */
    public static void reloadIfModified() {
        Path path = activeConfigPath;
        if (path == null) {
            load();
            return;
        }
        long currentMtime = readMtimeMillis(path);
        if (currentMtime != Long.MIN_VALUE && currentMtime != lastLoadedMtimeMs) {
            loadFromPath(path);
        }
    }

    /** Resets all in-memory settings to defaults (useful for unit tests and Studio reset actions). */
    public static void resetToDefaults() {
        synchronized (IO_LOCK) {
            resetFieldsToDefaults();
            cachedPackConfig = null;
        }
    }

    /** Resets both in-memory values and bound file path cleanly for isolated unit tests. */
    public static void resetForTest() {
        synchronized (IO_LOCK) {
            resetFieldsToDefaults();
            cachedPackConfig = null;
            activeConfigPath = null;
            lastLoadedMtimeMs = Long.MIN_VALUE;
            loadedOnce = false;
        }
    }

    public static Path getActiveConfigPath() {
        return activeConfigPath;
    }

    private static Path resolveDefaultConfigPath() {
        try {
            Path dir = Services.PLATFORM.getConfigDirectory();
            if (dir != null) {
                return dir.resolve(CONFIG_FILE_NAME);
            }
        } catch (Throwable ignored) {
            // Headless pure-Java unit test environments without ServiceLoader IPlatformHelper
        }
        return null;
    }

    private static void resetFieldsToDefaults() {
        enabled = true;
        maxActivePoints = 16;
        maxActiveCapsules = 8;
        maxActiveSpots = 8;
        maxActiveAreas = 8;
        maxShadowLights = 6;
        shadowSteps = 10;
        maxVolumetricLights = 4;
        volumetricScale = 1.0d;
        specularScale = 1.0d;
        globalStrength = 1.0d;
        softVoxelShadows = true;
        macroVoxelSkip = true;
        xzReflectionCulling = true;
        textureSyntax = AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE;
        autoHandoffTerrain = true;
        autoHandoffVolumetric = true;
        autoPatchAndSwitch = true;
        autoStatusBanner = true;
        autoTestProbeFirstPatch = true;
    }

    private static long readMtimeMillis(Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (Throwable ignored) {
            return Long.MIN_VALUE;
        }
    }

    private static int parseTomlLines(List<String> lines) {
        Set<String> seenKeys = new HashSet<>();
        for (int i = 0; i < lines.size(); i++) {
            String rawLine = lines.get(i);
            if (i == 0 && rawLine.startsWith("\uFEFF")) {
                rawLine = rawLine.substring(1);
            }
            String line = stripTomlComment(rawLine).trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("[") && line.endsWith("]")) {
                // Flat unique keys across [lighting] and [compat]; accept section headers gracefully
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = unquoteKey(line.substring(0, eq).trim());
            String val = line.substring(eq + 1).trim();
            if (key.isEmpty() || val.isEmpty()) {
                continue;
            }
            if (applyParsedEntry(key, val)) {
                seenKeys.add(key);
            }
        }
        return seenKeys.size();
    }

    private static String stripTomlComment(String line) {
        boolean inDouble = false;
        boolean inSingle = false;
        boolean escaped = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inDouble) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inDouble = false;
                }
            } else if (inSingle) {
                if (c == '\'') {
                    inSingle = false;
                }
            } else {
                if (c == '"') {
                    inDouble = true;
                } else if (c == '\'') {
                    inSingle = true;
                } else if (c == '#') {
                    return line.substring(0, i);
                }
            }
        }
        return line;
    }

    private static String unquoteKey(String key) {
        if (key.length() >= 2 && ((key.startsWith("\"") && key.endsWith("\""))
                || (key.startsWith("'") && key.endsWith("'")))) {
            return key.substring(1, key.length() - 1).trim();
        }
        return key;
    }

    private static String unquoteValue(String val) {
        if (val.length() >= 2 && val.startsWith("\"") && val.endsWith("\"")) {
            String inner = val.substring(1, val.length() - 1);
            StringBuilder sb = new StringBuilder(inner.length());
            for (int i = 0; i < inner.length(); i++) {
                char c = inner.charAt(i);
                if (c == '\\' && i + 1 < inner.length()) {
                    char next = inner.charAt(++i);
                    switch (next) {
                        case '"' -> sb.append('"');
                        case '\\' -> sb.append('\\');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        default -> {
                            sb.append('\\').append(next);
                        }
                    }
                } else {
                    sb.append(c);
                }
            }
            return sb.toString();
        }
        if (val.length() >= 2 && val.startsWith("'") && val.endsWith("'")) {
            return val.substring(1, val.length() - 1);
        }
        return val;
    }

    private static Boolean parseBool(String val) {
        if ("true".equalsIgnoreCase(val)) return Boolean.TRUE;
        if ("false".equalsIgnoreCase(val)) return Boolean.FALSE;
        return null;
    }

    private static Integer parseInt(String val) {
        try {
            return Integer.valueOf(Integer.parseInt(val.replace("_", "")));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static Double parseDouble(String val) {
        try {
            double d = Double.parseDouble(val.replace("_", ""));
            return Double.isFinite(d) ? Double.valueOf(d) : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static boolean applyParsedEntry(String key, String rawVal) {
        switch (key) {
            case "enabled" -> {
                Boolean b = parseBool(rawVal);
                if (b != null) enabled = b;
                return true;
            }
            case "maxActivePoints" -> {
                Integer v = parseInt(rawVal);
                if (v != null) maxActivePoints = clampInt(v, 0, LightBufferLayout.MAX_POINT_LIGHTS_ABI);
                return true;
            }
            case "maxActiveCapsules" -> {
                Integer v = parseInt(rawVal);
                if (v != null) maxActiveCapsules = clampInt(v, 0, LightBufferLayout.MAX_CAPSULE_LIGHTS_ABI);
                return true;
            }
            case "maxActiveSpots" -> {
                Integer v = parseInt(rawVal);
                if (v != null) maxActiveSpots = clampInt(v, 0, LightBufferLayout.MAX_SPOT_LIGHTS_ABI);
                return true;
            }
            case "maxActiveAreas" -> {
                Integer v = parseInt(rawVal);
                if (v != null) maxActiveAreas = clampInt(v, 0, LightBufferLayout.MAX_AREA_LIGHTS_ABI);
                return true;
            }
            case "maxShadowLights" -> {
                Integer v = parseInt(rawVal);
                if (v != null) maxShadowLights = clampInt(v, 0, 16);
                return true;
            }
            case "shadowSteps" -> {
                Integer v = parseInt(rawVal);
                if (v != null) shadowSteps = clampInt(v, 0, 16);
                return true;
            }
            case "maxVolumetricLights" -> {
                Integer v = parseInt(rawVal);
                if (v != null) maxVolumetricLights = clampInt(v, 0, 16);
                return true;
            }
            case "volumetricScale" -> {
                Double d = parseDouble(rawVal);
                if (d != null) volumetricScale = clampDouble(d, 0.0d, 2.0d);
                return true;
            }
            case "specularScale" -> {
                Double d = parseDouble(rawVal);
                if (d != null) specularScale = clampDouble(d, 0.0d, 2.0d);
                return true;
            }
            case "globalStrength" -> {
                Double d = parseDouble(rawVal);
                if (d != null) globalStrength = clampDouble(d, 0.0d, 2.0d);
                return true;
            }
            case "softVoxelShadows" -> {
                Boolean b = parseBool(rawVal);
                if (b != null) softVoxelShadows = b;
                return true;
            }
            case "macroVoxelSkip" -> {
                Boolean b = parseBool(rawVal);
                if (b != null) macroVoxelSkip = b;
                return true;
            }
            case "xzReflectionCulling" -> {
                Boolean b = parseBool(rawVal);
                if (b != null) xzReflectionCulling = b;
                return true;
            }
            case "textureSyntax" -> {
                String s = unquoteValue(rawVal).trim();
                if ("TEXTURE_STAGE".equalsIgnoreCase(s)) {
                    textureSyntax = AnchorPatchEngine.TextureSyntax.TEXTURE_STAGE;
                } else if ("CUSTOM_TEXTURE".equalsIgnoreCase(s)) {
                    textureSyntax = AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE;
                }
                return true;
            }
            case "autoHandoffTerrain" -> {
                Boolean b = parseBool(rawVal);
                if (b != null) autoHandoffTerrain = b;
                return true;
            }
            case "autoHandoffVolumetric" -> {
                Boolean b = parseBool(rawVal);
                if (b != null) autoHandoffVolumetric = b;
                return true;
            }
            case "autoPatchAndSwitch" -> {
                Boolean b = parseBool(rawVal);
                if (b != null) autoPatchAndSwitch = b;
                return true;
            }
            case "autoStatusBanner" -> {
                Boolean b = parseBool(rawVal);
                if (b != null) autoStatusBanner = b;
                return true;
            }
            case "autoTestProbeOnFirstPatch" -> {
                Boolean b = parseBool(rawVal);
                if (b != null) autoTestProbeFirstPatch = b;
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    private static int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double clampDouble(double value, double min, double max) {
        if (!Double.isFinite(value)) {
            return 1.0d;
        }
        return Math.max(min, Math.min(max, value));
    }

    private static String formatDouble(double value) {
        double safe = Double.isFinite(value) ? value : 1.0d;
        String formatted = String.format(Locale.ROOT, "%.4f", safe);
        // Trim redundant trailing zeros while keeping at least one decimal place (e.g., 1.0, 0.75)
        int dot = formatted.indexOf('.');
        if (dot >= 0) {
            int end = formatted.length();
            while (end > dot + 2 && formatted.charAt(end - 1) == '0') {
                end--;
            }
            formatted = formatted.substring(0, end);
        }
        return formatted;
    }

    /** Renders the canonical TOML file contents with section headers and human-readable comments. */
    public static String serializeToml() {
        StringBuilder sb = new StringBuilder(2048);
        sb.append("# Arcane Light Bridge — Lighting & GPU Performance Budget\n");
        sb.append("[lighting]\n");
        sb.append("\t# Master toggle for Arcane Light Bridge GPU uploads and shader handoff.\n");
        sb.append("\tenabled = ").append(enabled).append('\n');
        sb.append("\t# Maximum active point lights evaluated per frame (default 16, ABI max ")
                .append(LightBufferLayout.MAX_POINT_LIGHTS_ABI).append(").\n");
        sb.append("\tmaxActivePoints = ").append(maxActivePoints).append('\n');
        sb.append("\t# Maximum active capsule/beam lights evaluated per frame (default 8, ABI max ")
                .append(LightBufferLayout.MAX_CAPSULE_LIGHTS_ABI).append(").\n");
        sb.append("\tmaxActiveCapsules = ").append(maxActiveCapsules).append('\n');
        sb.append("\t# Maximum active directional spot lights evaluated per frame (ABI v2.0, default 8, ABI max ")
                .append(LightBufferLayout.MAX_SPOT_LIGHTS_ABI).append(").\n");
        sb.append("\tmaxActiveSpots = ").append(maxActiveSpots).append('\n');
        sb.append("\t# Maximum active planar area / ring / disc / rect lights evaluated per frame (ABI v2.0, default 8, ABI max ")
                .append(LightBufferLayout.MAX_AREA_LIGHTS_ABI).append(").\n");
        sb.append("\tmaxActiveAreas = ").append(maxActiveAreas).append('\n');
        sb.append("\t# Maximum priority lights allowed to cast 3D Voxel + Contact Shadows (default 6, range 0..16).\n");
        sb.append("\tmaxShadowLights = ").append(maxShadowLights).append('\n');
        sb.append("\t# Shadow quality / contact shadow raymarch steps (0 = off, 6 = medium, 10 = high, 14 = ultra, range 0..16).\n");
        sb.append("\tshadowSteps = ").append(shadowSteps).append('\n');
        sb.append("\t# Maximum priority lights contributing to HDR volumetric fog scattering (default 4, range 0..16).\n");
        sb.append("\tmaxVolumetricLights = ").append(maxVolumetricLights).append('\n');
        sb.append("\t# Volumetric fog scattering strength multiplier (0.0 = off, 1.0 = default, 2.0 = intense).\n");
        sb.append("\tvolumetricScale = ").append(formatDouble(volumetricScale)).append('\n');
        sb.append("\t# LabPBR GGX specular reflection strength multiplier on water, wet stone, and metals (0.0..2.0).\n");
        sb.append("\tspecularScale = ").append(formatDouble(specularScale)).append('\n');
        sb.append("\t# Master linear HDR radiance multiplier for all bridged lights (0.0..2.0).\n");
        sb.append("\tglobalStrength = ").append(formatDouble(globalStrength)).append('\n');
        sb.append("\t# Enable ABI v1.3+ Adaptive 2->4 tap Static-IGN Soft Penumbra Voxel Shadows on Tier-1 hero lights.\n");
        sb.append("\tsoftVoxelShadows = ").append(softVoxelShadows).append('\n');
        sb.append("\t# Enable ABI v1.3+ 4x4x4 Hierarchical Macro-Empty Skip to accelerate 3D voxel DDA rays across open air.\n");
        sb.append("\tmacroVoxelSkip = ").append(macroVoxelSkip).append('\n');
        sb.append("\t# Enable ABI v2.0 6x6 World-XZ Coarse Grid culling to cut water/glass mirror reflection GPU cost.\n");
        sb.append("\txzReflectionCulling = ").append(xzReflectionCulling).append('\n');
        sb.append('\n');
        sb.append("# Patcher & Auto-Handoff Settings\n");
        sb.append("[compat]\n");
        sb.append("\t# Iris/Oculus shaders.properties binding syntax: CUSTOM_TEXTURE (recommended) or TEXTURE_STAGE.\n");
        sb.append("\ttextureSyntax = \"").append(getTextureSyntax().name()).append("\"\n");
        sb.append("\t# Automatically disable Zoltraak's built-in screen-space terrain glow while a patched shader pack is active.\n");
        sb.append("\tautoHandoffTerrain = ").append(autoHandoffTerrain).append('\n');
        sb.append("\t# Automatically disable Zoltraak's screen-space beam bloom ONLY when volumetric fog is active inside the patched shader pack.\n");
        sb.append("\tautoHandoffVolumetric = ").append(autoHandoffVolumetric).append('\n');
        sb.append("\t# Automatically detect, patch (preserving .txt settings), upgrade old ABI packs, and activate supported shader packs.\n");
        sb.append("\tautoPatchAndSwitch = ").append(autoPatchAndSwitch).append('\n');
        sb.append("\t# Show a concise 1-line 4-subsystem self-check status summary (Magic, Voxel, Water, Fog) when a patched shader pack activates.\n");
        sb.append("\tautoStatusBanner = ").append(autoStatusBanner).append('\n');
        sb.append("\t# Automatically run the 8-second client-only Virtual Test Scene Probe once right after first auto-patch.\n");
        sb.append("\tautoTestProbeOnFirstPatch = ").append(autoTestProbeFirstPatch).append('\n');
        return sb.toString();
    }

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        cachedPackConfig = null;
        enabled = value;
    }

    public static int getMaxActivePoints() {
        return maxActivePoints;
    }

    public static void setMaxActivePoints(int value) {
        cachedPackConfig = null;
        maxActivePoints = clampInt(value, 0, LightBufferLayout.MAX_POINT_LIGHTS_ABI);
    }

    public static int getMaxActiveCapsules() {
        return maxActiveCapsules;
    }

    public static void setMaxActiveCapsules(int value) {
        cachedPackConfig = null;
        maxActiveCapsules = clampInt(value, 0, LightBufferLayout.MAX_CAPSULE_LIGHTS_ABI);
    }

    public static int getMaxActiveSpots() {
        return maxActiveSpots;
    }

    public static void setMaxActiveSpots(int value) {
        cachedPackConfig = null;
        maxActiveSpots = clampInt(value, 0, LightBufferLayout.MAX_SPOT_LIGHTS_ABI);
    }

    public static int getMaxActiveAreas() {
        return maxActiveAreas;
    }

    public static void setMaxActiveAreas(int value) {
        cachedPackConfig = null;
        maxActiveAreas = clampInt(value, 0, LightBufferLayout.MAX_AREA_LIGHTS_ABI);
    }

    public static int getMaxShadowLights() {
        return maxShadowLights;
    }

    public static void setMaxShadowLights(int value) {
        cachedPackConfig = null;
        maxShadowLights = clampInt(value, 0, 16);
    }

    public static int getShadowSteps() {
        return shadowSteps;
    }

    public static void setShadowSteps(int value) {
        cachedPackConfig = null;
        shadowSteps = clampInt(value, 0, 16);
    }

    public static int getMaxVolumetricLights() {
        return maxVolumetricLights;
    }

    public static void setMaxVolumetricLights(int value) {
        cachedPackConfig = null;
        maxVolumetricLights = clampInt(value, 0, 16);
    }

    public static float getVolumetricScale() {
        return (float) volumetricScale;
    }

    public static void setVolumetricScale(double value) {
        cachedPackConfig = null;
        volumetricScale = clampDouble(value, 0.0d, 2.0d);
    }

    public static float getSpecularScale() {
        return (float) specularScale;
    }

    public static void setSpecularScale(double value) {
        cachedPackConfig = null;
        specularScale = clampDouble(value, 0.0d, 2.0d);
    }

    public static float getGlobalStrength() {
        return (float) globalStrength;
    }

    public static void setGlobalStrength(double value) {
        cachedPackConfig = null;
        globalStrength = clampDouble(value, 0.0d, 2.0d);
    }

    public static boolean isSoftVoxelShadowsEnabled() {
        return softVoxelShadows;
    }

    public static void setSoftVoxelShadowsEnabled(boolean value) {
        softVoxelShadows = value;
    }

    public static boolean isMacroVoxelSkipEnabled() {
        return macroVoxelSkip;
    }

    public static void setMacroVoxelSkipEnabled(boolean value) {
        macroVoxelSkip = value;
    }

    public static boolean isXzReflectionCullingEnabled() {
        return xzReflectionCulling;
    }

    public static void setXzReflectionCullingEnabled(boolean value) {
        xzReflectionCulling = value;
    }

    public static AnchorPatchEngine.TextureSyntax getTextureSyntax() {
        AnchorPatchEngine.TextureSyntax syn = textureSyntax;
        return syn != null ? syn : AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE;
    }

    public static void setTextureSyntax(AnchorPatchEngine.TextureSyntax syntax) {
        textureSyntax = (syntax != null) ? syntax : AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE;
    }

    public static boolean isAutoHandoffTerrain() {
        return autoHandoffTerrain;
    }

    public static void setAutoHandoffTerrain(boolean value) {
        autoHandoffTerrain = value;
    }

    public static boolean isAutoHandoffVolumetric() {
        return autoHandoffVolumetric;
    }

    public static void setAutoHandoffVolumetric(boolean value) {
        autoHandoffVolumetric = value;
    }

    public static boolean isAutoPatchAndSwitchEnabled() {
        return autoPatchAndSwitch;
    }

    public static void setAutoPatchAndSwitchEnabled(boolean value) {
        autoPatchAndSwitch = value;
    }

    public static boolean isAutoStatusBannerEnabled() {
        return autoStatusBanner;
    }

    public static void setAutoStatusBannerEnabled(boolean value) {
        autoStatusBanner = value;
    }

    public static boolean isAutoTestProbeOnFirstPatchEnabled() {
        return autoTestProbeFirstPatch;
    }

    public static void setAutoTestProbeOnFirstPatchEnabled(boolean value) {
        autoTestProbeFirstPatch = value;
    }

    /**
     * Returns a cached {@link LightBufferLayout.PackConfig} with zero steady-state heap allocations,
     * automatically rebuilding only when any config value changes (including external TOML reloads).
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

    /** Atomically writes the current settings to the active TOML config path. */
    public static void saveSafely() {
        cachedPackConfig = null;
        synchronized (IO_LOCK) {
            Path path = activeConfigPath;
            if (path == null) {
                path = resolveDefaultConfigPath();
                activeConfigPath = path;
            }
            if (path != null) {
                saveToPath(path);
            }
        }
    }

    /** Atomically writes the current settings to an explicit TOML path. */
    public static void saveToPath(Path path) {
        if (path == null) {
            return;
        }
        synchronized (IO_LOCK) {
            Path tmp = null;
            try {
                Path parent = path.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                tmp = path.resolveSibling(path.getFileName().toString() + ".tmp");
                Files.writeString(tmp, serializeToml(), StandardCharsets.UTF_8);
                try {
                    Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException moveErr) {
                    Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
                }
                lastLoadedMtimeMs = readMtimeMillis(path);
            } catch (Throwable t) {
                System.err.println("[ArcaneLightBridge] Failed saving config '" + path + "': " + t.getMessage());
                if (tmp != null) {
                    try {
                        Files.deleteIfExists(tmp);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }
}
