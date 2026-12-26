// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.patcher;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Declarative anchor-based patch recipe loaded from external user overrides
 * ({@code config/arcanelight_bridge/patches/<family>.json}) with fallback to bundled
 * {@code assets/arcanelight_bridge/patches/<family>.json}.
 */
public final class PatchRecipe {

    public String packFamily = "";
    public String displayName = "";
    public String uploadStage = "AFTER_BLOCK_ENTITIES";
    public boolean supportsTerrain = true;
    public boolean supportsVolumetric = true;
    public boolean supportsContactShadows = false;
    public List<String> detectFiles = Collections.emptyList();
    public List<String> propertiesStages = Collections.emptyList();
    public List<String> includesToCopy = Collections.emptyList();
    public List<PatchRule> rules = Collections.emptyList();

    public static final class PatchRule {
        public String id = "";
        public String description = "";
        public List<String> targetFiles = Collections.emptyList();
        public String matchMode = "FIRST_MATCHING_FILE";
        public boolean optional = false;
        public String requiresRule = "";
        public boolean checkSamplerBudget = true;
        public String guardMarker = "";
        public List<AnchorSpec> anchors = Collections.emptyList();
        public String snippet = "";
    }

    public static final class AnchorSpec {
        /** REGEX, LITERAL, BRACE_BLOCK_START, or BRACE_BLOCK_END. */
        public String type = "REGEX";
        public String pattern = "";
        public String position = "BEFORE"; // BEFORE or AFTER
    }

    @SuppressWarnings("unchecked")
    public static PatchRecipe fromJson(String json) {
        Map<String, Object> root = MiniJson.parseObject(json);
        PatchRecipe r = new PatchRecipe();
        r.packFamily = MiniJson.asString(root, "packFamily", "");
        r.displayName = MiniJson.asString(root, "displayName", "");
        r.uploadStage = MiniJson.asString(root, "uploadStage", "AFTER_BLOCK_ENTITIES");
        r.supportsTerrain = MiniJson.asBoolean(root, "supportsTerrain", true);
        r.supportsVolumetric = MiniJson.asBoolean(root, "supportsVolumetric", true);
        r.supportsContactShadows = MiniJson.asBoolean(root, "supportsContactShadows", false);
        r.detectFiles = MiniJson.asStringList(root, "detectFiles");
        r.propertiesStages = MiniJson.asStringList(root, "propertiesStages");
        r.includesToCopy = MiniJson.asStringList(root, "includesToCopy");

        List<PatchRule> parsedRules = new ArrayList<>();
        Object rawRules = root.get("rules");
        if (rawRules instanceof List<?> list) {
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> rawRule)) continue;
                Map<String, Object> rm = (Map<String, Object>) rawRule;
                PatchRule rule = new PatchRule();
                rule.id = MiniJson.asString(rm, "id", "");
                rule.description = MiniJson.asString(rm, "description", "");
                rule.targetFiles = MiniJson.asStringList(rm, "targetFiles");
                rule.matchMode = MiniJson.asString(rm, "matchMode", "FIRST_MATCHING_FILE");
                rule.optional = MiniJson.asBoolean(rm, "optional", false);
                rule.requiresRule = MiniJson.asString(rm, "requiresRule", "");
                rule.checkSamplerBudget = MiniJson.asBoolean(rm, "checkSamplerBudget", true);
                rule.guardMarker = MiniJson.asString(rm, "guardMarker", "");
                rule.snippet = MiniJson.asString(rm, "snippet", "");

                List<AnchorSpec> parsedAnchors = new ArrayList<>();
                Object rawAnchors = rm.get("anchors");
                if (rawAnchors instanceof List<?> aList) {
                    for (Object aItem : aList) {
                        if (!(aItem instanceof Map<?, ?> rawA)) continue;
                        Map<String, Object> am = (Map<String, Object>) rawA;
                        AnchorSpec spec = new AnchorSpec();
                        spec.type = MiniJson.asString(am, "type", "REGEX");
                        spec.pattern = MiniJson.asString(am, "pattern", "");
                        spec.position = MiniJson.asString(am, "position", "BEFORE");
                        parsedAnchors.add(spec);
                    }
                }
                rule.anchors = parsedAnchors;
                parsedRules.add(rule);
            }
        }
        r.rules = parsedRules;
        return r;
    }

    /**
     * Resolves an external recipe override file ({@code <externalPatchesDir>/<family>.json})
     * if present and safely contained within {@code externalPatchesDir}, otherwise {@code null}.
     */
    public static Path findExternalOverrideFile(String family, Path externalPatchesDir) {
        if (family == null || family.isBlank() || externalPatchesDir == null || !Files.isDirectory(externalPatchesDir)) {
            return null;
        }
        Path root = externalPatchesDir.toAbsolutePath().normalize();
        Path overrideFile = root.resolve(family + ".json").normalize();
        if (overrideFile.startsWith(root) && Files.isRegularFile(overrideFile)) {
            return overrideFile;
        }
        return null;
    }

    /**
     * Loads a recipe for {@code family}, prioritizing an external override JSON in
     * {@code externalPatchesDir} (e.g., {@code config/arcanelight_bridge/patches/<family>.json})
     * before falling back to the bundled JAR recipe.
     */
    public static PatchRecipe loadWithExternalOverride(String family, Path externalPatchesDir) {
        if (family == null || family.isBlank()) {
            return null;
        }
        Path overrideFile = findExternalOverrideFile(family, externalPatchesDir);
        if (overrideFile != null) {
            try {
                String json = Files.readString(overrideFile, StandardCharsets.UTF_8);
                PatchRecipe recipe = fromJson(json);
                System.out.println("[ArcaneLightBridge] Loaded external patch recipe override: " + overrideFile);
                return recipe;
            } catch (Throwable t) {
                System.err.println("[ArcaneLightBridge] Invalid external recipe " + overrideFile
                        + " (" + t.getMessage() + "); falling back to bundled recipe.");
            }
        }
        return loadBuiltin(family);
    }

    public static PatchRecipe loadBuiltin(String family) {
        String resourcePath = "/assets/arcanelight_bridge/patches/" + family + ".json";
        try (InputStream in = PatchRecipe.class.getResourceAsStream(resourcePath)) {
            if (in == null) {
                return null;
            }
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return fromJson(json);
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to load patch recipe " + resourcePath, t);
        }
    }
}
