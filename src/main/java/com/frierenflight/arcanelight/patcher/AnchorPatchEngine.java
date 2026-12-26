// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.patcher;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Dry-run-first, resilient anchor-based local shader pack patcher (Zero Redistribution, ABI v1.2).
 *
 * <p>Guarantees:
 * <ul>
 *   <li>NEVER modifies the user's original {@code .zip} or shaderpack directory.</li>
 *   <li>Supports exact {@code REGEX}, {@code LITERAL}, and structural GLSL brace-scope anchors
 *       ({@code BRACE_BLOCK_START} / {@code BRACE_BLOCK_END}) to survive minor shaderpack refactors.</li>
 *   <li>Audits the OpenGL 3.3 / macOS 16-sampler limit accurately (counting BOTH {@code albLightTex}
 *       and {@code albVoxelTex}) in memory before writing a single file to disk.</li>
 *   <li>Idempotent via per-rule guard markers ({@code ALB_*_V1}) and version-stamped {@code alb_manifest.json}.</li>
 * </ul>
 */
public final class AnchorPatchEngine {

    public static final int GL33_MAX_FRAGMENT_SAMPLERS = 16;
    public static final String LIGHT_TEX_RESOURCE = "arcanelight_bridge:dynamic/light_data";
    public static final String VOXEL_TEX_RESOURCE = "arcanelight_bridge:dynamic/voxel_data";

    private static final Pattern UNIFORM_SAMPLER_DECL_PATTERN = Pattern.compile(
            "(?m)(?:layout\\s*\\([^)]*\\)\\s*)?\\buniform\\s+"
                    + "(?:(?:layout\\s*\\([^)]*\\)|highp|mediump|lowp)\\s+)*"
                    + "(?:[iu]?sampler(?:2DArrayShadow|1DArrayShadow|CubeArrayShadow|2DRectShadow|"
                    + "2DShadow|1DShadow|CubeShadow|2DMSArray|2DMS|2DArray|1DArray|CubeArray|"
                    + "2DRect|Buffer|Cube|1D|2D|3D))"
                    + "\\s+([^;]+);"
    );

    private static final Pattern IDENTIFIER_PREFIX_PATTERN =
            Pattern.compile("^\\s*([A-Za-z_][A-Za-z0-9_]*)");

    private static final Pattern GLSL_INCLUDE_PATTERN =
            Pattern.compile("(?m)^\\s*#\\s*include\\s+\"([^\"]+)\"");

    /** Process-wide guard & serialization lock preventing concurrent disk writes to shaderpack directories. */
    private static final ReentrantLock PATCH_WRITE_LOCK = new ReentrantLock();
    private static final AtomicInteger ACTIVE_WRITE_PATCHES = new AtomicInteger(0);

    /** Returns {@code true} while any non-dry-run patch write operation is currently active. */
    public static boolean isPatchInProgress() {
        return ACTIVE_WRITE_PATCHES.get() > 0;
    }

    public enum TextureSyntax {
        TEXTURE_STAGE,
        CUSTOM_TEXTURE
    }

    public record PatchReport(
            boolean success,
            Path outputDir,
            int appliedRuleCount,
            List<String> patchedFiles,
            List<String> warnings,
            List<String> errors,
            Map<String, Integer> samplerAudit
    ) {
        public String summaryError() {
            return errors.isEmpty() ? "" : String.join("; ", errors);
        }
    }

    private AnchorPatchEngine() {}

    /**
     * Patches a source shader pack ({@code .zip} or folder) into {@code outputDir} using {@code recipe}.
     * If {@code dryRun == true}, performs full anchor &amp; sampler validation without writing to disk.
     */
    public static PatchReport patch(
            Path sourcePack,
            Path outputDir,
            PatchRecipe recipe,
            TextureSyntax syntax,
            boolean dryRun
    ) {
        if (dryRun) {
            return patchInternal(sourcePack, outputDir, recipe, syntax, true);
        }
        ACTIVE_WRITE_PATCHES.incrementAndGet();
        try {
            PATCH_WRITE_LOCK.lock();
            try {
                return patchInternal(sourcePack, outputDir, recipe, syntax, false);
            } finally {
                PATCH_WRITE_LOCK.unlock();
            }
        } finally {
            ACTIVE_WRITE_PATCHES.decrementAndGet();
        }
    }

    private static PatchReport patchInternal(
            Path sourcePack,
            Path outputDir,
            PatchRecipe recipe,
            TextureSyntax syntax,
            boolean dryRun
    ) {
        List<String> warnings = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        Map<String, Integer> samplerAudit = new LinkedHashMap<>();

        if (sourcePack == null || !Files.exists(sourcePack)) {
            errors.add("Source shader pack does not exist: " + sourcePack);
            return new PatchReport(false, outputDir, 0, Collections.emptyList(), warnings, errors, samplerAudit);
        }
        if (recipe == null) {
            errors.add("Patch recipe is null");
            return new PatchReport(false, outputDir, 0, Collections.emptyList(), warnings, errors, samplerAudit);
        }
        TextureSyntax resolvedSyntax = (syntax != null) ? syntax : TextureSyntax.CUSTOM_TEXTURE;
        boolean isZip = Files.isRegularFile(sourcePack);

        Map<String, byte[]> filesInMemory;
        String sourceSha256;
        try {
            filesInMemory = readPackFiles(sourcePack, isZip);
            sourceSha256 = computeSha256(sourcePack, isZip, filesInMemory);
        } catch (IOException ex) {
            errors.add("Failed to read source shader pack: " + ex.getMessage());
            return new PatchReport(false, outputDir, 0, Collections.emptyList(), warnings, errors, samplerAudit);
        }

        // 1. Apply all declarative anchor rules in memory (dry-run phase)
        int appliedRules = 0;
        Set<String> touchedFiles = new LinkedHashSet<>();
        List<String> appliedRuleIds = new ArrayList<>();
        Set<String> succeededRuleIds = new LinkedHashSet<>();
        Set<String> samplerWarnedFiles = new HashSet<>();

        for (PatchRecipe.PatchRule rule : recipe.rules) {
            if (rule.requiresRule != null && !rule.requiresRule.isBlank()
                    && !succeededRuleIds.contains(rule.requiresRule)) {
                warnings.add("Rule '" + rule.id + "' skipped because prerequisite rule '"
                        + rule.requiresRule + "' did not succeed");
                continue;
            }

            List<String> targets = findMatchingTargetFiles(filesInMemory, rule.targetFiles, rule.matchMode);
            if (targets.isEmpty()) {
                if (rule.optional) {
                    warnings.add("Optional rule '" + rule.id + "' skipped (no target file in " + rule.targetFiles + ")");
                    continue;
                }
                errors.add("Required target file missing for rule '" + rule.id + "': " + rule.targetFiles);
                continue;
            }

            boolean ruleSucceededAny = false;
            boolean ruleFailedRequired = false;

            for (String chosenTarget : targets) {
                String original = new String(filesInMemory.get(chosenTarget), StandardCharsets.UTF_8);
                if (rule.guardMarker != null && !rule.guardMarker.isEmpty() && original.contains(rule.guardMarker)) {
                    touchedFiles.add(chosenTarget);
                    ruleSucceededAny = true;
                    continue;
                }

                String patched = applyAnchors(original, rule);
                if (patched == null) {
                    if (rule.optional) {
                        warnings.add("Optional rule '" + rule.id + "' anchor not found in " + chosenTarget);
                        continue;
                    }
                    errors.add("Required anchor mismatch for rule '" + rule.id + "' in " + chosenTarget);
                    ruleFailedRequired = true;
                    continue;
                }

                filesInMemory.put(chosenTarget, patched.getBytes(StandardCharsets.UTF_8));
                touchedFiles.add(chosenTarget);
                ruleSucceededAny = true;

                if (rule.checkSamplerBudget) {
                    int samplers = countActiveFragmentSamplers(patched, chosenTarget, filesInMemory);
                    samplerAudit.put(chosenTarget, samplers);
                    if (samplers > GL33_MAX_FRAGMENT_SAMPLERS && samplerWarnedFiles.add(chosenTarget)) {
                        warnings.add("Sampler audit: " + chosenTarget + " declares " + samplers
                                + " samplers (> " + GL33_MAX_FRAGMENT_SAMPLERS + " GL 3.3/macOS limit)");
                    }
                }
            }

            if (ruleSucceededAny && !ruleFailedRequired) {
                if (rule.id != null && !rule.id.isBlank()) {
                    appliedRuleIds.add(rule.id);
                    succeededRuleIds.add(rule.id);
                }
                appliedRules++;
            }
        }

        if (!errors.isEmpty()) {
            return new PatchReport(false, outputDir, appliedRules, new ArrayList<>(touchedFiles), warnings, errors, samplerAudit);
        }

        // 2. Merge shaders/shaders.properties idempotently
        String propsPath = "shaders/shaders.properties";
        String existingProps = filesInMemory.containsKey(propsPath)
                ? new String(filesInMemory.get(propsPath), StandardCharsets.UTF_8)
                : "";
        String mergedProps = mergeShadersProperties(existingProps, recipe.propertiesStages, resolvedSyntax);
        filesInMemory.put(propsPath, mergedProps.getBytes(StandardCharsets.UTF_8));
        touchedFiles.add(propsPath);

        // 3. Bundle our clean-room GLSL includes into shaders/lib/arcanelight/
        for (String inc : recipe.includesToCopy) {
            String glslContent = loadBuiltinGlsl(inc);
            if (glslContent == null) {
                errors.add("Missing bundled GLSL include: " + inc);
                return new PatchReport(false, outputDir, appliedRules, new ArrayList<>(touchedFiles), warnings, errors, samplerAudit);
            }
            String destPath = "shaders/lib/arcanelight/" + inc;
            filesInMemory.put(destPath, glslContent.getBytes(StandardCharsets.UTF_8));
            touchedFiles.add(destPath);
        }

        if (dryRun) {
            return new PatchReport(true, outputDir, appliedRules, new ArrayList<>(touchedFiles), warnings, errors, samplerAudit);
        }

        // 4. Write patched pack atomically via a temporary sibling staging directory (never touching sourcePack!)
        Path stagingDir = null;
        try {
            if (outputDir == null) {
                errors.add("Output directory is null");
                return new PatchReport(false, null, appliedRules, new ArrayList<>(touchedFiles), warnings, errors, samplerAudit);
            }
            Path normOut = outputDir.toAbsolutePath().normalize();
            if (normOut.equals(sourcePack.toAbsolutePath().normalize())) {
                errors.add("Refusing to overwrite original shader pack in place: " + sourcePack);
                return new PatchReport(false, outputDir, appliedRules, new ArrayList<>(touchedFiles), warnings, errors, samplerAudit);
            }

            Path parentDir = normOut.getParent();
            if (parentDir != null) {
                Files.createDirectories(parentDir);
            }
            String baseName = normOut.getFileName().toString();
            stagingDir = (parentDir != null ? parentDir : Path.of("."))
                    .resolve(baseName + ".alb_tmp_" + System.nanoTime())
                    .toAbsolutePath()
                    .normalize();
            Files.createDirectories(stagingDir);

            for (Map.Entry<String, byte[]> entry : filesInMemory.entrySet()) {
                Path target = stagingDir.resolve(entry.getKey()).normalize();
                if (!target.startsWith(stagingDir)) {
                    continue; // Zip-slip path traversal protection
                }
                Files.createDirectories(target.getParent());
                Files.write(target, entry.getValue());
            }

            PatchManifest manifest = new PatchManifest();
            manifest.bridgeVersion = PatchManifest.CURRENT_BRIDGE_VERSION;
            manifest.abiVersion = PatchManifest.CURRENT_ABI_VERSION;
            manifest.packFamily = recipe.packFamily;
            manifest.sourcePackName = sourcePack.getFileName().toString();
            manifest.sourceSha256 = sourceSha256;
            manifest.uploadStage = recipe.uploadStage;
            manifest.textureSyntax = resolvedSyntax.name();
            manifest.supportsTerrain = recipe.supportsTerrain;
            manifest.supportsVolumetric = recipe.supportsVolumetric;
            manifest.supportsContactShadows = recipe.supportsContactShadows;
            manifest.appliedRuleIds = new ArrayList<>(appliedRuleIds);
            populateHookFlags(manifest, recipe, appliedRuleIds);
            manifest.patchedFiles = new ArrayList<>(touchedFiles);
            manifest.samplerAudit = samplerAudit;
            manifest.writeToDirectory(stagingDir);

            replaceDirectoryAtomically(stagingDir, normOut);
            stagingDir = null; // Ownership transferred to normOut

            // Preserve the player's existing Iris/Oculus shader pack settings (.txt) if present
            syncShaderSettingsTxt(sourcePack, normOut);
        } catch (IOException ex) {
            deleteDirectoryQuietly(stagingDir);
            errors.add("Failed writing patched pack to " + outputDir + ": " + ex.getMessage());
            return new PatchReport(false, outputDir, appliedRules, new ArrayList<>(touchedFiles), warnings, errors, samplerAudit);
        }

        return new PatchReport(true, outputDir, appliedRules, new ArrayList<>(touchedFiles), warnings, errors, samplerAudit);
    }

    private static void replaceDirectoryAtomically(Path stagingDir, Path targetDir) throws IOException {
        if (!Files.exists(targetDir)) {
            moveDirectoryPreferAtomic(stagingDir, targetDir);
            return;
        }
        Path parent = targetDir.getParent();
        String baseName = targetDir.getFileName().toString();
        Path backupDir = (parent != null ? parent : Path.of("."))
                .resolve(baseName + ".alb_bak_" + System.nanoTime())
                .toAbsolutePath()
                .normalize();

        boolean movedOldToBackup = false;
        try {
            moveDirectoryPreferAtomic(targetDir, backupDir);
            movedOldToBackup = true;
        } catch (IOException lockEx) {
            // Windows fallback if an external viewer/scanner holds a handle on targetDir:
            // mirror stagingDir into targetDir and delete stale files left from older versions.
            syncDirectoryAndPruneStale(stagingDir, targetDir);
            deleteDirectoryQuietly(stagingDir);
            return;
        }

        try {
            moveDirectoryPreferAtomic(stagingDir, targetDir);
        } catch (IOException swapEx) {
            if (movedOldToBackup && Files.exists(backupDir) && !Files.exists(targetDir)) {
                try {
                    moveDirectoryPreferAtomic(backupDir, targetDir);
                } catch (IOException ignored) {
                }
            }
            throw swapEx;
        }
        deleteDirectoryQuietly(backupDir);
    }

    private static void moveDirectoryPreferAtomic(Path src, Path dst) throws IOException {
        try {
            Files.move(src, dst, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(src, dst);
        }
    }

    private static void syncDirectoryAndPruneStale(Path stagingDir, Path targetDir) throws IOException {
        Set<String> expectedRelFiles = new HashSet<>();
        try (var walk = Files.walk(stagingDir)) {
            List<Path> srcFiles = walk.filter(Files::isRegularFile).toList();
            for (Path srcFile : srcFiles) {
                String rel = stagingDir.relativize(srcFile).toString().replace('\\', '/');
                expectedRelFiles.add(rel);
                Path dstFile = targetDir.resolve(rel).normalize();
                if (!dstFile.startsWith(targetDir)) continue;
                Files.createDirectories(dstFile.getParent());
                Files.copy(srcFile, dstFile, StandardCopyOption.REPLACE_EXISTING);
            }
        }
        if (Files.isDirectory(targetDir)) {
            try (var walk = Files.walk(targetDir)) {
                List<Path> existing = walk.sorted(Comparator.reverseOrder()).toList();
                for (Path p : existing) {
                    if (p.equals(targetDir)) continue;
                    if (Files.isRegularFile(p)) {
                        String rel = targetDir.relativize(p).toString().replace('\\', '/');
                        if (!expectedRelFiles.contains(rel)) {
                            Files.deleteIfExists(p);
                        }
                    } else if (Files.isDirectory(p)) {
                        try (var ds = Files.list(p)) {
                            if (ds.findAny().isEmpty()) {
                                Files.deleteIfExists(p);
                            }
                        } catch (IOException ignored) {
                        }
                    }
                }
            }
        }
    }

    private static void deleteDirectoryQuietly(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
    }

    /**
     * Copies the user's existing Iris/Oculus shader settings file ({@code <sourcePack>.txt}) to
     * {@code <outputDir>.txt} ONLY when the destination does not yet exist (preserving user customizations).
     */
    public static boolean syncShaderSettingsTxt(Path sourcePack, Path outputDir) {
        if (sourcePack == null || outputDir == null) {
            return false;
        }
        Path parent = outputDir.getParent();
        if (parent == null || !Files.isDirectory(parent)) {
            return false;
        }
        Path dstTxt = parent.resolve(outputDir.getFileName().toString() + ".txt");
        if (Files.exists(dstTxt)) {
            return false;
        }
        Path srcParent = sourcePack.getParent();
        if (srcParent == null) {
            return false;
        }
        String srcName = sourcePack.getFileName().toString();
        Path srcTxt = srcParent.resolve(srcName + ".txt");
        if (!Files.isRegularFile(srcTxt) && srcName.toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) {
            srcTxt = srcParent.resolve(srcName.substring(0, srcName.length() - 4) + ".txt");
        }
        if (!Files.isRegularFile(srcTxt)) {
            return false;
        }
        try {
            Files.copy(srcTxt, dstTxt);
            return true;
        } catch (IOException ignored) {
            return false;
        }
    }

    /** Computes quick SHA-256 fingerprint of a source pack ZIP or folder for auto-patch cache validation. */
    public static String computeSourceSha256(Path sourcePack) {
        if (sourcePack == null || !Files.exists(sourcePack)) {
            return "";
        }
        try {
            boolean isZip = Files.isRegularFile(sourcePack);
            if (isZip) {
                return computeSha256(sourcePack, true, Collections.emptyMap());
            }
            Map<String, byte[]> files = readPackFiles(sourcePack, false);
            return computeSha256(sourcePack, false, files);
        } catch (IOException ignored) {
            return "";
        }
    }

    private static void populateHookFlags(PatchManifest manifest, PatchRecipe recipe, List<String> appliedRuleIds) {
        boolean pbr = false;
        boolean water = false;
        boolean vol = false;
        for (String id : appliedRuleIds) {
            String low = id != null ? id.toLowerCase(java.util.Locale.ROOT) : "";
            if (low.contains("pbr")) {
                pbr = true;
            }
            if (low.contains("water_reflect") || low.contains("water_glass_reflection")
                    || low.contains("translucent_reflection") || low.contains("water_refl")) {
                water = true;
            }
            if (low.contains("volumetric_inject") || low.contains("vol_inject")) {
                vol = true;
            }
        }
        manifest.hookedTerrainPbr = pbr;
        manifest.hookedVoxelShadows = pbr && recipe.includesToCopy != null
                && recipe.includesToCopy.contains("alb_eval_pbr.glsl");
        manifest.hookedWaterReflections = water;
        manifest.hookedVolumetricFog = vol;
    }

    public static String mergeShadersProperties(String existing, List<String> stages, TextureSyntax syntax) {
        String normalized = existing == null ? "" : existing;
        // Strip any prior ALB block cleanly so re-patching or switching syntax is 100% idempotent
        String startTag = PatchManifest.PROPERTIES_MARKER + " START";
        String endTag = PatchManifest.PROPERTIES_MARKER + " END";
        int sIdx = normalized.indexOf(startTag);
        int eIdx = normalized.indexOf(endTag);
        if (sIdx >= 0 && eIdx > sIdx) {
            normalized = (normalized.substring(0, sIdx).stripTrailing() + "\n"
                    + normalized.substring(eIdx + endTag.length()).stripLeading()).stripTrailing();
        }

        StringBuilder sb = new StringBuilder(normalized);
        if (!normalized.isEmpty() && !normalized.endsWith("\n")) {
            sb.append('\n');
        }
        sb.append('\n').append(startTag).append('\n');
        if (syntax == TextureSyntax.CUSTOM_TEXTURE) {
            sb.append("customTexture.albLightTex = ").append(LIGHT_TEX_RESOURCE).append('\n');
            sb.append("customTexture.albVoxelTex = ").append(VOXEL_TEX_RESOURCE).append('\n');
        } else {
            List<String> effectiveStages = (stages == null || stages.isEmpty())
                    ? List.of("gbuffers", "composite")
                    : stages;
            for (String stage : effectiveStages) {
                sb.append("texture.").append(stage).append(".albLightTex = ").append(LIGHT_TEX_RESOURCE).append('\n');
                sb.append("texture.").append(stage).append(".albVoxelTex = ").append(VOXEL_TEX_RESOURCE).append('\n');
            }
        }
        sb.append(endTag).append('\n');
        return sb.toString();
    }

    public static int countActiveFragmentSamplers(String glslSource) {
        return countActiveFragmentSamplers(glslSource, null, null);
    }

    /**
     * Counts unique fragment sampler uniforms declared directly in {@code glslSource} as well as
     * transitively across {@code #include "..."} files present in {@code filesInMemory} (with cycle
     * guard, multi-declarator parsing, {@code layout(...)} / precision qualifier support, and
     * accounting for {@code albLightTex} + {@code albVoxelTex} when {@code alb_binding_gl.glsl} is included).
     */
    public static int countActiveFragmentSamplers(
            String glslSource,
            String currentFilePath,
            Map<String, byte[]> filesInMemory
    ) {
        if (glslSource == null || glslSource.isEmpty()) return 0;
        Set<String> names = new LinkedHashSet<>();
        Set<String> visitedFiles = new HashSet<>();
        if (currentFilePath != null && !currentFilePath.isEmpty()) {
            visitedFiles.add(currentFilePath);
        }
        collectSamplersRecursive(glslSource, currentFilePath, filesInMemory, visitedFiles, names);
        return names.size();
    }

    private static void collectSamplersRecursive(
            String glslSource,
            String currentFilePath,
            Map<String, byte[]> filesInMemory,
            Set<String> visitedFiles,
            Set<String> outSamplerNames
    ) {
        String stripped = blankComments(glslSource);
        Matcher declMatcher = UNIFORM_SAMPLER_DECL_PATTERN.matcher(stripped);
        while (declMatcher.find()) {
            String declList = declMatcher.group(1);
            String[] parts = declList.split(",");
            for (String part : parts) {
                Matcher idM = IDENTIFIER_PREFIX_PATTERN.matcher(part);
                if (idM.find()) {
                    outSamplerNames.add(idM.group(1));
                }
            }
        }

        Matcher incMatcher = GLSL_INCLUDE_PATTERN.matcher(stripped);
        while (incMatcher.find()) {
            String incTarget = incMatcher.group(1).trim();
            if (incTarget.contains("alb_binding_gl.glsl")) {
                outSamplerNames.add("albLightTex");
                outSamplerNames.add("albVoxelTex");
            }
            if (filesInMemory == null || filesInMemory.isEmpty()) {
                continue;
            }
            String resolved = resolveGlslIncludePath(currentFilePath, incTarget);
            if (resolved == null || !visitedFiles.add(resolved)) {
                continue;
            }
            byte[] raw = filesInMemory.get(resolved);
            if (raw != null) {
                collectSamplersRecursive(
                        new String(raw, StandardCharsets.UTF_8),
                        resolved,
                        filesInMemory,
                        visitedFiles,
                        outSamplerNames
                );
            }
        }
    }

    private static String resolveGlslIncludePath(String currentFilePath, String includeTarget) {
        if (includeTarget == null || includeTarget.isEmpty()) {
            return null;
        }
        String normInc = includeTarget.replace('\\', '/');
        String combined;
        if (normInc.startsWith("/")) {
            combined = "shaders" + normInc;
        } else if (currentFilePath != null && currentFilePath.contains("/")) {
            String dir = currentFilePath.substring(0, currentFilePath.lastIndexOf('/') + 1);
            combined = dir + normInc;
        } else {
            combined = "shaders/" + normInc;
        }
        Deque<String> segments = new ArrayDeque<>();
        for (String seg : combined.split("/")) {
            if (seg.isEmpty() || ".".equals(seg)) {
                continue;
            }
            if ("..".equals(seg)) {
                if (segments.isEmpty()) {
                    return null;
                }
                segments.removeLast();
            } else {
                segments.addLast(seg);
            }
        }
        return String.join("/", segments);
    }

    /**
     * Produces a same-length shadow string with all {@code // ...} and {@code /* ... *\/} comments
     * replaced by spaces (preserving {@code \r} and {@code \n} so character indices and line anchors
     * remain 1-to-1 with {@code src}). String literals are left intact.
     */
    static String blankComments(String src) {
        int len = src.length();
        char[] out = src.toCharArray();
        int i = 0;
        while (i < len) {
            char c = out[i];
            if (c == '"') {
                i++;
                while (i < len) {
                    char sc = out[i];
                    if (sc == '\\') {
                        i += 2;
                        continue;
                    }
                    if (sc == '"') {
                        i++;
                        break;
                    }
                    i++;
                }
                continue;
            }
            if (c == '/' && i + 1 < len && out[i + 1] == '/') {
                while (i < len && out[i] != '\n' && out[i] != '\r') {
                    out[i] = ' ';
                    i++;
                }
                continue;
            }
            if (c == '/' && i + 1 < len && out[i + 1] == '*') {
                out[i] = ' ';
                out[i + 1] = ' ';
                i += 2;
                while (i < len) {
                    if (out[i] == '*' && i + 1 < len && out[i + 1] == '/') {
                        out[i] = ' ';
                        out[i + 1] = ' ';
                        i += 2;
                        break;
                    }
                    if (out[i] != '\n' && out[i] != '\r') {
                        out[i] = ' ';
                    }
                    i++;
                }
                continue;
            }
            i++;
        }
        return new String(out);
    }

    private static boolean patternTargetsComment(String pattern) {
        return pattern != null && (pattern.contains("//")
                || pattern.contains("/*")
                || pattern.contains("\\/\\/")
                || pattern.contains("\\/\\*"));
    }

    private static String applyAnchors(String source, PatchRecipe.PatchRule rule) {
        if (rule.anchors == null) return null;
        String commentBlanked = null;
        for (PatchRecipe.AnchorSpec anchor : rule.anchors) {
            if (anchor.pattern == null || anchor.pattern.isEmpty()) continue;
            String type = anchor.type != null ? anchor.type.toUpperCase(Locale.ROOT) : "REGEX";
            String matchSource;
            if (patternTargetsComment(anchor.pattern)) {
                matchSource = source;
            } else {
                if (commentBlanked == null) {
                    commentBlanked = blankComments(source);
                }
                matchSource = commentBlanked;
            }

            if ("LITERAL".equals(type)) {
                int idx = matchSource.indexOf(anchor.pattern);
                if (idx >= 0) {
                    boolean after = "AFTER".equalsIgnoreCase(anchor.position);
                    int insertAt = after ? idx + anchor.pattern.length() : idx;
                    return insertSnippet(source, insertAt, rule.snippet, after);
                }
            } else if ("BRACE_BLOCK_START".equals(type) || "BRACE_BLOCK_END".equals(type)) {
                Matcher m = Pattern.compile(anchor.pattern).matcher(matchSource);
                while (m.find()) {
                    int[] span = findBraceBlockSpan(source, m.end());
                    if (span != null) {
                        if ("BRACE_BLOCK_START".equals(type)) {
                            int insertAt = span[0] + 1;
                            if (insertAt < source.length() && source.charAt(insertAt) == '\r') insertAt++;
                            if (insertAt < source.length() && source.charAt(insertAt) == '\n') insertAt++;
                            return insertSnippet(source, insertAt, rule.snippet, true);
                        } else {
                            boolean after = "AFTER".equalsIgnoreCase(anchor.position);
                            int insertAt = after ? span[1] + 1 : span[1];
                            return insertSnippet(source, insertAt, rule.snippet, true);
                        }
                    }
                }
            } else {
                Matcher m = Pattern.compile(anchor.pattern).matcher(matchSource);
                if (m.find()) {
                    if ("AFTER".equalsIgnoreCase(anchor.position)) {
                        int insertAt = m.end();
                        int lineEnd = source.indexOf('\n', insertAt);
                        boolean prependNewline = false;
                        if (lineEnd >= 0) {
                            insertAt = lineEnd + 1;
                        } else {
                            insertAt = source.length();
                            prependNewline = true;
                        }
                        return insertSnippet(source, insertAt, rule.snippet, prependNewline);
                    }
                    return insertSnippet(source, m.start(), rule.snippet, false);
                }
            }
        }
        return null;
    }

    /**
     * Comment-, string-, and GLSL preprocessor-aware brace matcher locating {@code [openBraceIdx, closeBraceIdx]}
     * starting from {@code searchFrom}. Tracks {@code #if/#ifdef/#ifndef/#elif/#else/#endif} branch depths
     * so unbalanced braces across mutually exclusive preprocessor branches never cause depth drift.
     * Returns {@code null} if unbalanced or not found.
     */
    public static int[] findBraceBlockSpan(String src, int searchFrom) {
        int len = src.length();
        int openIdx = -1;
        int depth = 0;
        int i = Math.max(0, searchFrom);

        // Determine whether searchFrom starts at the beginning of a line (only horizontal ws since '\n')
        boolean atLineStart = true;
        for (int k = i - 1; k >= 0; k--) {
            char prev = src.charAt(k);
            if (prev == '\n') break;
            if (prev != ' ' && prev != '\t' && prev != '\r') {
                atLineStart = false;
                break;
            }
        }

        // Each frame: [0]=depthAtIf, [1]=hasRecordedFirstBranch (0/1), [2]=firstBranchEndDepth
        Deque<int[]> ppStack = new ArrayDeque<>();

        while (i < len) {
            char c = src.charAt(i);
            // Skip line comments
            if (c == '/' && i + 1 < len && src.charAt(i + 1) == '/') {
                int nl = src.indexOf('\n', i + 2);
                i = (nl >= 0) ? nl + 1 : len;
                atLineStart = true;
                continue;
            }
            // Skip block comments
            if (c == '/' && i + 1 < len && src.charAt(i + 1) == '*') {
                int end = src.indexOf("*/", i + 2);
                if (end < 0) {
                    return null;
                }
                i = end + 2;
                continue;
            }
            // Handle preprocessor directives at start of line
            if (atLineStart && c == '#') {
                int p = i + 1;
                while (p < len && (src.charAt(p) == ' ' || src.charAt(p) == '\t')) {
                    p++;
                }
                int kwStart = p;
                while (p < len && ((src.charAt(p) >= 'a' && src.charAt(p) <= 'z')
                        || (src.charAt(p) >= 'A' && src.charAt(p) <= 'Z'))) {
                    p++;
                }
                String directive = src.substring(kwStart, p);
                if ("if".equals(directive) || "ifdef".equals(directive) || "ifndef".equals(directive)) {
                    ppStack.push(new int[]{depth, 0, depth});
                } else if ("elif".equals(directive) || "else".equals(directive)) {
                    if (!ppStack.isEmpty()) {
                        int[] frame = ppStack.peek();
                        if (frame[1] == 0) {
                            frame[2] = depth;
                            frame[1] = 1;
                        }
                        depth = frame[0];
                    }
                } else if ("endif".equals(directive)) {
                    if (!ppStack.isEmpty()) {
                        int[] frame = ppStack.pop();
                        if (frame[1] == 1 && depth == frame[0]) {
                            depth = frame[2];
                        }
                    }
                }
                // Advance to end of preprocessor directive (honoring '\' line continuations & block comments)
                i = skipPreprocessorDirective(src, p);
                atLineStart = true;
                continue;
            }
            // Skip string literals
            if (c == '"') {
                atLineStart = false;
                i++;
                while (i < len) {
                    char sc = src.charAt(i);
                    if (sc == '\\') {
                        i += 2;
                        continue;
                    }
                    if (sc == '"') {
                        i++;
                        break;
                    }
                    i++;
                }
                continue;
            }

            if (c == '\n') {
                atLineStart = true;
            } else if (c != ' ' && c != '\t' && c != '\r') {
                atLineStart = false;
            }

            if (c == '{') {
                if (openIdx < 0) {
                    openIdx = i;
                }
                depth++;
            } else if (c == '}') {
                if (depth > 0) {
                    depth--;
                    if (depth == 0 && openIdx >= 0) {
                        return new int[]{openIdx, i};
                    }
                }
            } else if (c == ';' && openIdx < 0) {
                // Prototype forward declaration (e.g. "void DoLighting(...);") — keep searching for definition
                return null;
            }
            i++;
        }
        return null;
    }

    private static int skipPreprocessorDirective(String src, int start) {
        int len = src.length();
        int i = start;
        while (i < len) {
            char c = src.charAt(i);
            if (c == '/' && i + 1 < len && src.charAt(i + 1) == '*') {
                int end = src.indexOf("*/", i + 2);
                i = (end >= 0) ? end + 2 : len;
                continue;
            }
            if (c == '\\') {
                if (i + 1 < len && src.charAt(i + 1) == '\n') {
                    i += 2;
                    continue;
                }
                if (i + 2 < len && src.charAt(i + 1) == '\r' && src.charAt(i + 2) == '\n') {
                    i += 3;
                    continue;
                }
            }
            if (c == '\n') {
                return i + 1;
            }
            i++;
        }
        return len;
    }

    private static String insertSnippet(String source, int index, String snippet, boolean prependNewline) {
        StringBuilder sb = new StringBuilder(source.length() + snippet.length() + 4);
        sb.append(source, 0, index);
        if (prependNewline && index > 0 && source.charAt(index - 1) != '\n') {
            sb.append('\n');
        }
        sb.append(snippet);
        if (!snippet.endsWith("\n")) {
            sb.append('\n');
        }
        sb.append(source, index, source.length());
        return sb.toString();
    }

    private static List<String> findMatchingTargetFiles(
            Map<String, byte[]> files,
            List<String> candidates,
            String matchMode
    ) {
        if (candidates == null || candidates.isEmpty()) {
            return Collections.emptyList();
        }
        boolean matchAll = "ALL_MATCHING_FILES".equalsIgnoreCase(matchMode);
        List<String> matched = new ArrayList<>();
        for (String path : candidates) {
            if (files.containsKey(path) && !matched.contains(path)) {
                matched.add(path);
                if (!matchAll) {
                    break;
                }
            }
        }
        return matched;
    }

    private static Map<String, byte[]> readPackFiles(Path sourcePack, boolean isZip) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        if (!isZip) {
            Path root = ShaderPackDetector.resolveEffectivePackRoot(sourcePack).toAbsolutePath().normalize();
            try (var walk = Files.walk(root)) {
                walk.filter(Files::isRegularFile).forEach(p -> {
                    try {
                        String rel = root.relativize(p).toString().replace('\\', '/');
                        if (ShaderPackDetector.isMacMetadataPath(rel)
                                || ShaderPackDetector.hasUnsafePathSegment(rel)) {
                            return;
                        }
                        out.put(rel, Files.readAllBytes(p));
                    } catch (IOException ex) {
                        throw new RuntimeException(ex);
                    }
                });
            } catch (RuntimeException rex) {
                if (rex.getCause() instanceof IOException io) throw io;
                throw rex;
            }
            return out;
        }

        try (ZipFile zip = new ZipFile(sourcePack.toFile())) {
            String stripPrefix = "";
            boolean hasRootShaders = false;
            Enumeration<? extends ZipEntry> rootCheck = zip.entries();
            while (rootCheck.hasMoreElements()) {
                ZipEntry ze = rootCheck.nextElement();
                String norm = ze.getName().replace('\\', '/');
                if (ShaderPackDetector.isMacMetadataPath(norm)) continue;
                if (norm.startsWith("shaders/")) {
                    hasRootShaders = true;
                    break;
                }
            }
            if (!hasRootShaders) {
                Enumeration<? extends ZipEntry> scan = zip.entries();
                while (scan.hasMoreElements()) {
                    ZipEntry ze = scan.nextElement();
                    String name = ze.getName().replace('\\', '/');
                    if (ShaderPackDetector.isMacMetadataPath(name)) continue;
                    int idx = name.indexOf("/shaders/");
                    if (idx > 0) {
                        stripPrefix = name.substring(0, idx + 1);
                        break;
                    }
                }
            }
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry ze = entries.nextElement();
                if (ze.isDirectory()) continue;
                String name = ze.getName().replace('\\', '/');
                if (ShaderPackDetector.isMacMetadataPath(name)) continue;
                if (!stripPrefix.isEmpty() && name.startsWith(stripPrefix)) {
                    name = name.substring(stripPrefix.length());
                }
                if (ShaderPackDetector.isMacMetadataPath(name)
                        || ShaderPackDetector.hasUnsafePathSegment(name)) {
                    continue;
                }
                try (InputStream in = zip.getInputStream(ze)) {
                    out.put(name, in.readAllBytes());
                }
            }
        }
        return out;
    }

    private static String computeSha256(Path sourcePack, boolean isZip, Map<String, byte[]> files) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            if (isZip) {
                md.update(Files.readAllBytes(sourcePack));
            } else {
                List<String> keys = new ArrayList<>(files.keySet());
                Collections.sort(keys);
                for (String k : keys) {
                    md.update(k.getBytes(StandardCharsets.UTF_8));
                    md.update(files.get(k));
                }
            }
            byte[] dig = md.digest();
            StringBuilder hex = new StringBuilder(dig.length * 2);
            for (byte b : dig) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static String loadBuiltinGlsl(String fileName) {
        String resourcePath = "/assets/arcanelight_bridge/glsl/" + fileName;
        try (InputStream in = AnchorPatchEngine.class.getResourceAsStream(resourcePath)) {
            if (in == null) {
                return null;
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            return null;
        }
    }
}
