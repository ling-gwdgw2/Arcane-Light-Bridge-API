// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.patcher;

import com.frierenflight.arcanelight.api.LightBufferLayout;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Manifest written to {@code alb_manifest.json} inside every locally patched shader pack folder.
 * Cached in memory by {@code ActivePackDetector} (read at most once per shader pack load/reload).
 */
public final class PatchManifest {

    public static final String FILE_NAME = "alb_manifest.json";
    public static final String CURRENT_BRIDGE_VERSION = "1.2.0";
    public static final String CURRENT_ABI_VERSION = LightBufferLayout.ABI_VERSION; // "2.0"
    /**
     * Monotonic recipe/GLSL patch revision within the current ABI version.
     * Bumped whenever built-in GLSL includes or shader recipes fix rendering bugs so
     * {@link AutoPatchCoordinator} automatically upgrades stale local patched packs.
     * Rev 2: Dual-scale Capsule/Area volumetric cliff fix + Photon Rec.2020 color-space &amp; spidereyes guard.
     */
    public static final int CURRENT_PATCH_REVISION = 2;
    public static final String PROPERTIES_MARKER = "# ARCANE_LIGHT_BRIDGE_V1";

    public String bridgeVersion = CURRENT_BRIDGE_VERSION;
    /** GPU ABI version used when generating the shader pack ("1.1", "1.2", "1.3", or "2.0"). */
    public String abiVersion = CURRENT_ABI_VERSION;
    public int patchRevision = CURRENT_PATCH_REVISION;
    public String packFamily = "unknown";
    public String sourcePackName = "";
    public String sourceSha256 = "";
    public String uploadStage = LightBufferLayout.UploadStage.AFTER_BLOCK_ENTITIES.name();
    public String textureSyntax = "TEXTURE_STAGE";
    public boolean supportsTerrain = true;
    public boolean supportsVolumetric = true;
    public boolean supportsContactShadows = false;
    public boolean hookedTerrainPbr = false;
    public boolean hookedVoxelShadows = false;
    public boolean hookedWaterReflections = false;
    public boolean hookedVolumetricFog = false;
    public List<String> appliedRuleIds = Collections.emptyList();
    public List<String> patchedFiles = Collections.emptyList();
    public Map<String, Integer> samplerAudit = Collections.emptyMap();

    public LightBufferLayout.UploadStage resolvedUploadStage() {
        if ("AFTER_SKY".equalsIgnoreCase(uploadStage)) {
            return LightBufferLayout.UploadStage.AFTER_SKY;
        }
        return LightBufferLayout.UploadStage.AFTER_BLOCK_ENTITIES;
    }

    /**
     * Returns {@code true} if this shader pack was patched for ABI v1.2+ (supporting Toroidal
     * 8-Y-bit-packed 64x64x64 voxels, 8x6 screen-tile culling, and global bounds).
     */
    public boolean isAbiV12OrNewer() {
        return compareVersion(abiVersion, 1, 2) >= 0;
    }

    /**
     * Returns {@code true} if this shader pack was patched for ABI v1.3+ (supporting 256x130
     * 4x4x4 macro-empty voxel skip and adaptive Tier-1 soft penumbra voxel shadows).
     */
    public boolean isAbiV13OrNewer() {
        return compareVersion(abiVersion, 1, 3) >= 0;
    }

    /**
     * Returns {@code true} if this shader pack was patched for ABI v2.0+ (supporting 64x8 8 KB
     * buffer, Spot &amp; Area/Ring lights, 8x6 Extended Tiles, and 6x6 World-XZ Reflection Grid).
     */
    public boolean isAbiV20OrNewer() {
        return compareVersion(abiVersion, 2, 0) >= 0;
    }

    /**
     * Returns {@code true} if a locally patched pack should be auto-upgraded to the latest ABI/GLSL/recipe revision.
     */
    public boolean needsPatchUpgrade() {
        return !isAbiV20OrNewer() || patchRevision < CURRENT_PATCH_REVISION;
    }

    private static int compareVersion(String ver, int reqMajor, int reqMinor) {
        if (ver == null || ver.isBlank()) {
            return -1;
        }
        String[] parts = ver.trim().split("\\.");
        try {
            int maj = Integer.parseInt(parts[0]);
            int min = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            if (maj != reqMajor) return Integer.compare(maj, reqMajor);
            return Integer.compare(min, reqMinor);
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    public String toJson() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("bridgeVersion", bridgeVersion);
        root.put("abiVersion", abiVersion != null ? abiVersion : CURRENT_ABI_VERSION);
        root.put("patchRevision", patchRevision);
        root.put("packFamily", packFamily);
        root.put("sourcePackName", sourcePackName);
        root.put("sourceSha256", sourceSha256);
        root.put("uploadStage", uploadStage);
        root.put("textureSyntax", textureSyntax);
        root.put("supportsTerrain", supportsTerrain);
        root.put("supportsVolumetric", supportsVolumetric);
        root.put("supportsContactShadows", supportsContactShadows);
        root.put("hookedTerrainPbr", hookedTerrainPbr);
        root.put("hookedVoxelShadows", hookedVoxelShadows);
        root.put("hookedWaterReflections", hookedWaterReflections);
        root.put("hookedVolumetricFog", hookedVolumetricFog);
        root.put("appliedRuleIds", appliedRuleIds != null ? appliedRuleIds : Collections.emptyList());
        root.put("patchedFiles", patchedFiles != null ? patchedFiles : Collections.emptyList());
        root.put("samplerAudit", samplerAudit != null ? samplerAudit : Collections.emptyMap());
        return MiniJson.toPrettyJson(root);
    }

    public static PatchManifest fromJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        Map<String, Object> root = MiniJson.parseObject(json);
        PatchManifest m = new PatchManifest();
        m.bridgeVersion = MiniJson.asString(root, "bridgeVersion", CURRENT_BRIDGE_VERSION);
        // Packs patched prior to ABI v1.2 omit "abiVersion"; treat them safely as legacy "1.1"
        m.abiVersion = MiniJson.asString(root, "abiVersion", "1.1");
        m.patchRevision = MiniJson.asInt(root, "patchRevision", 0);
        m.packFamily = MiniJson.asString(root, "packFamily", "unknown");
        m.sourcePackName = MiniJson.asString(root, "sourcePackName", "");
        m.sourceSha256 = MiniJson.asString(root, "sourceSha256", "");
        m.uploadStage = MiniJson.asString(root, "uploadStage", LightBufferLayout.UploadStage.AFTER_BLOCK_ENTITIES.name());
        m.textureSyntax = MiniJson.asString(root, "textureSyntax", "TEXTURE_STAGE");
        m.supportsTerrain = MiniJson.asBoolean(root, "supportsTerrain", true);
        m.supportsVolumetric = MiniJson.asBoolean(root, "supportsVolumetric", true);
        m.supportsContactShadows = MiniJson.asBoolean(root, "supportsContactShadows", false);
        m.appliedRuleIds = MiniJson.asStringList(root, "appliedRuleIds");
        m.patchedFiles = MiniJson.asStringList(root, "patchedFiles");
        m.samplerAudit = MiniJson.asIntMap(root, "samplerAudit");

        // Explicit 4-subsystem hook flags (with safe inference fallback for manifests generated prior to this update)
        boolean hasWaterFile = m.patchedFiles.stream().anyMatch(f ->
                f.contains("water") || f.contains("translucent"));
        boolean hasVolFile = m.patchedFiles.stream().anyMatch(f ->
                f.contains("composite") || f.contains("blend_layers"));
        m.hookedTerrainPbr = root.containsKey("hookedTerrainPbr")
                ? MiniJson.asBoolean(root, "hookedTerrainPbr", m.supportsTerrain)
                : m.supportsTerrain;
        m.hookedVoxelShadows = root.containsKey("hookedVoxelShadows")
                ? MiniJson.asBoolean(root, "hookedVoxelShadows", m.isAbiV12OrNewer() || m.supportsContactShadows)
                : (m.supportsTerrain && (m.isAbiV12OrNewer() || m.supportsContactShadows));
        m.hookedWaterReflections = root.containsKey("hookedWaterReflections")
                ? MiniJson.asBoolean(root, "hookedWaterReflections", hasWaterFile)
                : hasWaterFile;
        m.hookedVolumetricFog = root.containsKey("hookedVolumetricFog")
                ? MiniJson.asBoolean(root, "hookedVolumetricFog", m.supportsVolumetric && hasVolFile)
                : (m.supportsVolumetric && hasVolFile);
        return m;
    }

    public static PatchManifest readFromDirectory(Path packDir) {
        if (packDir == null) return null;
        Path manifestPath = packDir.resolve(FILE_NAME);
        if (!Files.isRegularFile(manifestPath)) return null;
        try {
            return fromJson(Files.readString(manifestPath, StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
            return null;
        }
    }

    public void writeToDirectory(Path packDir) throws IOException {
        Files.writeString(packDir.resolve(FILE_NAME), toJson(), StandardCharsets.UTF_8);
    }
}
