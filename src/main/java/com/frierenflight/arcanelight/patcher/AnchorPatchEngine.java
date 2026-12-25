// Copyright (c) 2026 Aling7788565. All Rights Reserved.
package com.frierenflight.arcanelight.patcher;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

    private static final Pattern UNIFORM_SAMPLER_PATTERN =
            Pattern.compile("(?m)^\\s*uniform\\s+(?:[iu]?sampler(?:1D|2D|3D|Cube|2DShadow|2DArray|Buffer))\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*;");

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

        for (PatchRecipe.PatchRule rule : recipe.rules) {
            String chosenTarget = findFirstPresentFile(filesInMemory, rule.targetFiles);
            if (chosenTarget == null) {
                if (rule.optional) {
                    warnings.add("Optional rule '" + rule.id + "' skipped (no target file in " + rule.targetFiles + ")");
                    continue;
                }
                errors.add("Required target file missing for rule '" + rule.id + "': " + rule.targetFiles);
                continue;
            }

            String original = new String(filesInMemory.get(chosenTarget), StandardCharsets.UTF_8);
            if (rule.guardMarker != null && !rule.guardMarker.isEmpty() && original.contains(rule.guardMarker)) {
                touchedFiles.add(chosenTarget);
                appliedRuleIds.add(rule.id);
                appliedRules++;
                continue;
            }

            String patched = applyAnchors(original, rule);
            if (patched == null) {
                if (rule.optional) {
                    warnings.add("Optional rule '" + rule.id + "' anchor not found in " + chosenTarget);
                    continue;
                }
                errors.add("Required anchor mismatch for rule '" + rule.id + "' in " + chosenTarget);
                continue;
            }

            if (rule.checkSamplerBudget) {
                int samplers = countActiveFragmentSamplers(patched);
                // alb_binding_gl.glsl declares BOTH albLightTex AND albVoxelTex (+2 samplers)
                if (patched.contains("alb_binding_gl.glsl")) {
                    if (!patched.contains("uniform sampler2D albLightTex")) {
                        samplers++;
                    }
                    if (!patched.contains("uniform sampler2D albVoxelTex")) {
                        samplers++;
                    }
                }
                samplerAudit.put(chosenTarget, samplers);
                if (samplers > GL33_MAX_FRAGMENT_SAMPLERS) {
                    warnings.add("Sampler audit: " + chosenTarget + " declares " + samplers
                            + " samplers (> " + GL33_MAX_FRAGMENT_SAMPLERS + " GL 3.3/macOS limit)");
                }
            }

            filesInMemory.put(chosenTarget, patched.getBytes(StandardCharsets.UTF_8));
            touchedFiles.add(chosenTarget);
            appliedRuleIds.add(rule.id);
            appliedRules++;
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

        // 4. Write patched pack to separate outputDir (never touching sourcePack!)
        try {
            if (outputDir == null) {
                errors.add("Output directory is null");
                return new PatchReport(false, null, appliedRules, new ArrayList<>(touchedFiles), warnings, errors, samplerAudit);
            }
            if (outputDir.toAbsolutePath().normalize().equals(sourcePack.toAbsolutePath().normalize())) {
                errors.add("Refusing to overwrite original shader pack in place: " + sourcePack);
                return new PatchReport(false, outputDir, appliedRules, new ArrayList<>(touchedFiles), warnings, errors, samplerAudit);
            }

            Files.createDirectories(outputDir);
            for (Map.Entry<String, byte[]> entry : filesInMemory.entrySet()) {
                Path target = outputDir.resolve(entry.getKey()).normalize();
                if (!target.startsWith(outputDir.normalize())) {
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
            manifest.writeToDirectory(outputDir);

            // Preserve the player's existing Iris/Oculus shader pack settings (.txt) if present
            syncShaderSettingsTxt(sourcePack, outputDir);
        } catch (IOException ex) {
            errors.add("Failed writing patched pack to " + outputDir + ": " + ex.getMessage());
            return new PatchReport(false, outputDir, appliedRules, new ArrayList<>(touchedFiles), warnings, errors, samplerAudit);
        }

        return new PatchReport(true, outputDir, appliedRules, new ArrayList<>(touchedFiles), warnings, errors, samplerAudit);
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
        if (glslSource == null || glslSource.isEmpty()) return 0;
        String stripped = glslSource.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\\n]*", "");
        Set<String> names = new LinkedHashSet<>();
        Matcher m = UNIFORM_SAMPLER_PATTERN.matcher(stripped);
        while (m.find()) {
            names.add(m.group(1));
        }
        return names.size();
    }

    private static String applyAnchors(String source, PatchRecipe.PatchRule rule) {
        if (rule.anchors == null) return null;
        for (PatchRecipe.AnchorSpec anchor : rule.anchors) {
            if (anchor.pattern == null || anchor.pattern.isEmpty()) continue;
            String type = anchor.type != null ? anchor.type.toUpperCase(java.util.Locale.ROOT) : "REGEX";

            if ("LITERAL".equals(type)) {
                int idx = source.indexOf(anchor.pattern);
                if (idx >= 0) {
                    boolean after = "AFTER".equalsIgnoreCase(anchor.position);
                    int insertAt = after ? idx + anchor.pattern.length() : idx;
                    return insertSnippet(source, insertAt, rule.snippet, after);
                }
            } else if ("BRACE_BLOCK_START".equals(type) || "BRACE_BLOCK_END".equals(type)) {
                Matcher m = Pattern.compile(anchor.pattern).matcher(source);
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
                Matcher m = Pattern.compile(anchor.pattern).matcher(source);
                if (m.find()) {
                    int insertAt = "AFTER".equalsIgnoreCase(anchor.position) ? m.end() : m.start();
                    if ("AFTER".equalsIgnoreCase(anchor.position)) {
                        int lineEnd = source.indexOf('\n', insertAt);
                        insertAt = (lineEnd >= 0) ? lineEnd + 1 : source.length();
                    }
                    return insertSnippet(source, insertAt, rule.snippet, false);
                }
            }
        }
        return null;
    }

    /**
     * Comment- and string-aware GLSL brace matcher locating {@code [openBraceIdx, closeBraceIdx]}
     * starting from {@code searchFrom}. Returns {@code null} if unbalanced or not found.
     */
    static int[] findBraceBlockSpan(String src, int searchFrom) {
        int len = src.length();
        int openIdx = -1;
        int depth = 0;
        int i = Math.max(0, searchFrom);

        while (i < len) {
            char c = src.charAt(i);
            // Skip line comments
            if (c == '/' && i + 1 < len && src.charAt(i + 1) == '/') {
                int nl = src.indexOf('\n', i + 2);
                i = (nl >= 0) ? nl + 1 : len;
                continue;
            }
            // Skip block comments
            if (c == '/' && i + 1 < len && src.charAt(i + 1) == '*') {
                int end = src.indexOf("*/", i + 2);
                i = (end >= 0) ? end + 2 : len;
                continue;
            }
            // Skip string literals
            if (c == '"') {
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

    private static String findFirstPresentFile(Map<String, byte[]> files, List<String> candidates) {
        if (candidates == null) return null;
        for (String path : candidates) {
            if (files.containsKey(path)) {
                return path;
            }
        }
        return null;
    }

    private static Map<String, byte[]> readPackFiles(Path sourcePack, boolean isZip) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        if (!isZip) {
            Path root = sourcePack.toAbsolutePath().normalize();
            try (var walk = Files.walk(root)) {
                walk.filter(Files::isRegularFile).forEach(p -> {
                    try {
                        String rel = root.relativize(p).toString().replace('\\', '/');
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
            if (zip.getEntry("shaders/shaders.properties") == null) {
                Enumeration<? extends ZipEntry> scan = zip.entries();
                while (scan.hasMoreElements()) {
                    ZipEntry ze = scan.nextElement();
                    String name = ze.getName();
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
                if (!stripPrefix.isEmpty() && name.startsWith(stripPrefix)) {
                    name = name.substring(stripPrefix.length());
                }
                if (name.isEmpty() || name.startsWith("/") || name.contains("..")) continue;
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
