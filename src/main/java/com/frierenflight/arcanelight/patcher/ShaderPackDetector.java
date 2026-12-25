// Copyright (c) 2026 Aling7788565. All Rights Reserved.
package com.frierenflight.arcanelight.patcher;

import java.io.IOException;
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
                if (isDir && Files.isRegularFile(entry.resolve(PatchManifest.FILE_NAME))) {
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
        boolean hasSolasComp1 = false;
        boolean hasMakeUpSolid = false;
        boolean hasMakeUpComp = false;
        boolean hasMakeUpConfig = false;

        if (!isZip) {
            hasComplementaryMain = Files.isRegularFile(packPath.resolve("shaders/lib/lighting/mainLighting.glsl"));
            hasComplementaryComp = Files.isRegularFile(packPath.resolve("shaders/program/composite1.glsl"))
                    || Files.isRegularFile(packPath.resolve("shaders/program/composite.glsl"));
            hasBlissComp = Files.isRegularFile(packPath.resolve("shaders/dimensions/composite1.fsh"))
                    || Files.isRegularFile(packPath.resolve("shaders/dimensions/deferred1.fsh"));
            hasBlissWorld = Files.isRegularFile(packPath.resolve("shaders/world0/composite1.fsh"));
            hasBslForward = Files.isRegularFile(packPath.resolve("shaders/lib/lighting/forwardLighting.glsl"));
            hasBslComp = Files.isRegularFile(packPath.resolve("shaders/program/composite.glsl"));
            hasPhotonDeferred = Files.isRegularFile(packPath.resolve("shaders/program/d4_deferred_shading.fsh"));
            hasPhotonBlend = Files.isRegularFile(packPath.resolve("shaders/program/c1_blend_layers.fsh"));
            hasSolasLighting = Files.isRegularFile(packPath.resolve("shaders/lib/lighting/gbuffersLighting.glsl"));
            hasSolasComp1 = Files.isRegularFile(packPath.resolve("shaders/programs/composite1.glsl"));
            hasMakeUpSolid = Files.isRegularFile(packPath.resolve("shaders/common/solid_blocks_fragment.glsl"));
            hasMakeUpComp = Files.isRegularFile(packPath.resolve("shaders/common/composite_fragment.glsl"));
            hasMakeUpConfig = Files.isRegularFile(packPath.resolve("shaders/lib/config.glsl"));
        } else {
            // Single ZipFile open & linear central-directory pass (instant even with 10+ shader packs)
            try (ZipFile zip = new ZipFile(packPath.toFile())) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry ze = entries.nextElement();
                    if (ze.isDirectory()) continue;
                    String n = ze.getName().replace('\\', '/');
                    if (matchesRel(n, "shaders/lib/lighting/mainLighting.glsl")) hasComplementaryMain = true;
                    else if (matchesRel(n, "shaders/program/composite1.glsl")) hasComplementaryComp = true;
                    else if (matchesRel(n, "shaders/program/composite.glsl")) {
                        hasComplementaryComp = true;
                        hasBslComp = true;
                    } else if (matchesRel(n, "shaders/dimensions/composite1.fsh") || matchesRel(n, "shaders/dimensions/deferred1.fsh")) hasBlissComp = true;
                    else if (matchesRel(n, "shaders/world0/composite1.fsh")) hasBlissWorld = true;
                    else if (matchesRel(n, "shaders/lib/lighting/forwardLighting.glsl")) hasBslForward = true;
                    else if (matchesRel(n, "shaders/program/d4_deferred_shading.fsh")) hasPhotonDeferred = true;
                    else if (matchesRel(n, "shaders/program/c1_blend_layers.fsh")) hasPhotonBlend = true;
                    else if (matchesRel(n, "shaders/lib/lighting/gbuffersLighting.glsl")) hasSolasLighting = true;
                    else if (matchesRel(n, "shaders/programs/composite1.glsl")) hasSolasComp1 = true;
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
        if (hasSolasLighting && (lower.contains("solas") || hasSolasComp1)) {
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
