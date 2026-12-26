// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.patcher;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Scans {@code .minecraft/shaderpacks/} for unmodified supported shader packs
 * (Bliss, Complementary r5, BSL, Photon, Solas, MakeUp - Ultra Fast)
 * using a single-pass ZIP directory inspection (fast, zero-mutation).
 */
public final class ShaderPackDetector {

    public static final String PATCHED_SUFFIX = " + ArcaneLightBridge";

    public record DetectedPack(
            Path sourcePath,
            String displayName,
            String baseName,
            String packFamily,
            boolean isZip,
            Path expectedPatchedDir,
            boolean alreadyPatched
    ) {}

    private ShaderPackDetector() {}

    public static List<DetectedPack> scanShaderpacksDir(Path shaderpacksDir) {
        if (shaderpacksDir == null || !Files.isDirectory(shaderpacksDir)) {
            return Collections.emptyList();
        }
        List<DetectedPack> found = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(shaderpacksDir)) {
            for (Path entry : stream) {
                String name = entry.getFileName().toString();
                if (name.endsWith(PATCHED_SUFFIX) || name.equals(PocShaderPackGenerator.POC_PACK_NAME)) {
                    continue;
                }
                boolean isDir = Files.isDirectory(entry);
                boolean isZip = Files.isRegularFile(entry) && name.toLowerCase(Locale.ROOT).endsWith(".zip");
                if (!isDir && !isZip) {
                    continue;
                }
                if (readManifestFromPack(entry) != null) {
                    continue;
                }

                String family = detectPackFamily(entry, isZip, name);
                if (family == null) {
                    continue;
                }
                String baseName = isZip ? name.substring(0, name.length() - 4) : name;
                Path outDir = shaderpacksDir.resolve(baseName + PATCHED_SUFFIX);
                boolean alreadyPatched = Files.isRegularFile(outDir.resolve(PatchManifest.FILE_NAME));
                found.add(new DetectedPack(entry, name, baseName, family, isZip, outDir, alreadyPatched));
            }
        } catch (IOException ignored) {
        }
        found.sort(Comparator.comparing(DetectedPack::displayName, String.CASE_INSENSITIVE_ORDER));
        return found;
    }

    /**
     * Unwraps a 1-level nested pack folder for unpacked directory shaderpacks
     * (e.g. {@code shaderpacks/Bliss-main/Bliss-main/shaders/...}) when the top directory
     * does not directly contain {@code shaders/} or {@code alb_manifest.json}.
     */
    public static Path resolveEffectivePackRoot(Path packDir) {
        if (packDir == null || !Files.isDirectory(packDir)) {
            return packDir;
        }
        if (Files.isDirectory(packDir.resolve("shaders"))
                || Files.isRegularFile(packDir.resolve(PatchManifest.FILE_NAME))) {
            return packDir;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(packDir)) {
            for (Path child : stream) {
                if (!Files.isDirectory(child)) {
                    continue;
                }
                String childName = child.getFileName().toString();
                if (isMacMetadataPath(childName)) {
                    continue;
                }
                if (Files.isDirectory(child.resolve("shaders"))
                        || Files.isRegularFile(child.resolve(PatchManifest.FILE_NAME))) {
                    return child;
                }
            }
        } catch (IOException ignored) {
        }
        return packDir;
    }

    /** Returns {@code true} for macOS ZIP/archive metadata paths ({@code __MACOSX/} or {@code ._*}). */
    public static boolean isMacMetadataPath(String normalizedPath) {
        if (normalizedPath == null || normalizedPath.isEmpty()) {
            return false;
        }
        String[] parts = normalizedPath.split("/");
        for (String part : parts) {
            if ("__MACOSX".equals(part) || part.startsWith("._")) {
                return true;
            }
        }
        return false;
    }

    /** Returns {@code true} if {@code normalizedPath} contains a {@code ..} traversal segment or invalid root/null. */
    public static boolean hasUnsafePathSegment(String normalizedPath) {
        if (normalizedPath == null || normalizedPath.isEmpty()
                || normalizedPath.startsWith("/") || normalizedPath.indexOf('\0') >= 0) {
            return true;
        }
        String[] parts = normalizedPath.split("/");
        for (String part : parts) {
            if ("..".equals(part)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Reads {@code alb_manifest.json} from either a shaderpack directory (including 1-level nested
     * unpacked folder) or a native {@code .zip} shaderpack (root or nested {@code *\/alb_manifest.json}),
     * ignoring macOS metadata entries.
     */
    public static PatchManifest readManifestFromPack(Path packPath) {
        if (packPath == null || !Files.exists(packPath)) {
            return null;
        }
        if (Files.isDirectory(packPath)) {
            PatchManifest direct = PatchManifest.readFromDirectory(packPath);
            if (direct != null) {
                return direct;
            }
            Path effective = resolveEffectivePackRoot(packPath);
            if (effective != null && !effective.equals(packPath)) {
                return PatchManifest.readFromDirectory(effective);
            }
            return null;
        }
        String fileName = packPath.getFileName() != null ? packPath.getFileName().toString() : "";
        if (Files.isRegularFile(packPath) && fileName.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            try (ZipFile zip = new ZipFile(packPath.toFile())) {
                ZipEntry rootEntry = zip.getEntry(PatchManifest.FILE_NAME);
                if (rootEntry != null && !rootEntry.isDirectory()) {
                    try (InputStream in = zip.getInputStream(rootEntry)) {
                        return PatchManifest.fromJson(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                    }
                }
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry ze = entries.nextElement();
                    if (ze.isDirectory()) continue;
                    String n = ze.getName().replace('\\', '/');
                    if (isMacMetadataPath(n) || hasUnsafePathSegment(n)) continue;
                    if (matchesRel(n, PatchManifest.FILE_NAME)) {
                        try (InputStream in = zip.getInputStream(ze)) {
                            PatchManifest parsed = PatchManifest.fromJson(
                                    new String(in.readAllBytes(), StandardCharsets.UTF_8));
                            if (parsed != null) {
                                return parsed;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    public static String detectPackFamily(Path packPath, boolean isZip, String fileName) {
        boolean hasComplementaryMain = false;
        boolean hasComplementaryComp = false;
        boolean hasBlissComp = false;
        boolean hasBlissWorld = false;
        boolean hasBslForward = false;
        boolean hasBslComp = false;
        boolean hasPhotonDeferred = false;
        boolean hasPhotonBlend = false;
        boolean hasSolasLighting = false;
        boolean hasSolasComp = false;
        boolean hasMakeUpSolid = false;
        boolean hasMakeUpComp = false;
        boolean hasMakeUpConfig = false;

        if (!isZip) {
            Path root = resolveEffectivePackRoot(packPath);
            hasComplementaryMain = Files.isRegularFile(root.resolve("shaders/lib/lighting/mainLighting.glsl"));
            hasComplementaryComp = Files.isRegularFile(root.resolve("shaders/program/composite1.glsl"))
                    || Files.isRegularFile(root.resolve("shaders/program/composite.glsl"));
            hasBlissComp = Files.isRegularFile(root.resolve("shaders/dimensions/composite1.fsh"));
            hasBlissWorld = Files.isRegularFile(root.resolve("shaders/world0/composite1.fsh"));
            hasBslForward = Files.isRegularFile(root.resolve("shaders/lib/lighting/forwardLighting.glsl"));
            hasBslComp = Files.isRegularFile(root.resolve("shaders/program/composite.glsl"));
            hasPhotonDeferred = Files.isRegularFile(root.resolve("shaders/program/d4_deferred_shading.fsh"));
            hasPhotonBlend = Files.isRegularFile(root.resolve("shaders/program/c1_blend_layers.fsh"));
            hasSolasLighting = Files.isRegularFile(root.resolve("shaders/lib/lighting/gbuffersLighting.glsl"));
            hasSolasComp = Files.isRegularFile(root.resolve("shaders/programs/composite1.glsl"))
                    || Files.isRegularFile(root.resolve("shaders/programs/composite.glsl"));
            hasMakeUpSolid = Files.isRegularFile(root.resolve("shaders/common/solid_blocks_fragment.glsl"));
            hasMakeUpComp = Files.isRegularFile(root.resolve("shaders/common/composite_fragment.glsl"));
            hasMakeUpConfig = Files.isRegularFile(root.resolve("shaders/lib/config.glsl"));
        } else {
            // Single ZipFile open & linear central-directory pass (instant even with 10+ shader packs)
            try (ZipFile zip = new ZipFile(packPath.toFile())) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry ze = entries.nextElement();
                    if (ze.isDirectory()) continue;
                    String n = ze.getName().replace('\\', '/');
                    if (isMacMetadataPath(n) || hasUnsafePathSegment(n)) continue;
                    if (matchesRel(n, "shaders/lib/lighting/mainLighting.glsl")) hasComplementaryMain = true;
                    else if (matchesRel(n, "shaders/program/composite1.glsl")) hasComplementaryComp = true;
                    else if (matchesRel(n, "shaders/program/composite.glsl")) {
                        hasComplementaryComp = true;
                        hasBslComp = true;
                    } else if (matchesRel(n, "shaders/dimensions/composite1.fsh")) hasBlissComp = true;
                    else if (matchesRel(n, "shaders/world0/composite1.fsh")) hasBlissWorld = true;
                    else if (matchesRel(n, "shaders/lib/lighting/forwardLighting.glsl")) hasBslForward = true;
                    else if (matchesRel(n, "shaders/program/d4_deferred_shading.fsh")) hasPhotonDeferred = true;
                    else if (matchesRel(n, "shaders/program/c1_blend_layers.fsh")) hasPhotonBlend = true;
                    else if (matchesRel(n, "shaders/lib/lighting/gbuffersLighting.glsl")) hasSolasLighting = true;
                    else if (matchesRel(n, "shaders/programs/composite1.glsl")
                            || matchesRel(n, "shaders/programs/composite.glsl")) hasSolasComp = true;
                    else if (matchesRel(n, "shaders/common/solid_blocks_fragment.glsl")) hasMakeUpSolid = true;
                    else if (matchesRel(n, "shaders/common/composite_fragment.glsl")) hasMakeUpComp = true;
                    else if (matchesRel(n, "shaders/lib/config.glsl")) hasMakeUpConfig = true;
                }
            } catch (IOException ignored) {
                return null;
            }
        }

        String lower = fileName != null ? fileName.toLowerCase(Locale.ROOT) : "";
        if (hasComplementaryMain && (lower.contains("complementary") || hasComplementaryComp)) {
            return "complementary";
        }
        if (hasBlissComp && (lower.contains("bliss") || hasBlissWorld)) {
            return "bliss";
        }
        if (hasPhotonDeferred && (lower.contains("photon") || hasPhotonBlend)) {
            return "photon";
        }
        if (hasSolasLighting && (lower.contains("solas") || hasSolasComp)) {
            return "solas";
        }
        if (hasBslForward && (lower.contains("bsl") || hasBslComp)) {
            return "bsl";
        }
        if (hasMakeUpSolid && hasMakeUpComp && (lower.contains("makeup") || hasMakeUpConfig)) {
            return "makeup";
        }
        return null;
    }

    private static boolean matchesRel(String entryName, String rel) {
        return entryName.equals(rel) || entryName.endsWith("/" + rel);
    }
}
