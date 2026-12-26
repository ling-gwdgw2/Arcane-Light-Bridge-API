// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.test;

import com.frierenflight.arcanelight.api.LightBufferLayout;
import com.frierenflight.arcanelight.api.LightStagingBuffer;
import com.frierenflight.arcanelight.client.LiveSceneTestProbe;
import com.frierenflight.arcanelight.compat.ActivePackDetector;
import com.frierenflight.arcanelight.compat.BridgeSelfCheck;
import com.frierenflight.arcanelight.compat.IrisOculusBridge;
import com.frierenflight.arcanelight.compat.ShaderPipelineBridge;
import com.frierenflight.arcanelight.config.ArcaneLightConfig;
import com.frierenflight.arcanelight.patcher.AnchorPatchEngine;
import com.frierenflight.arcanelight.patcher.AutoPatchCoordinator;
import com.frierenflight.arcanelight.patcher.PatchManifest;
import com.frierenflight.arcanelight.patcher.PatchRecipe;
import com.frierenflight.arcanelight.patcher.PocShaderPackGenerator;
import com.frierenflight.arcanelight.patcher.ShaderPackDetector;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static com.frierenflight.arcanelight.test.Assertions.*;

public final class AnchorPatchEngineTest {

    private static Path createZipPack(Path zipPath, Map<String, String> entries) throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zipPath))) {
            for (Map.Entry<String, String> e : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
        return zipPath;
    }

    private static void deleteTree(Path root) throws IOException {
        if (root == null || !Files.exists(root)) return;
        try (var walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        }
    }

    @UnitTest
    public void testBlissMultiDimensionZipPatchWithoutMutatingSource() throws Exception {
        Path tmp = Files.createTempDirectory("alb_bliss_test");
        try {
            Map<String, String> files = new LinkedHashMap<>();
            files.put("Bliss-main/shaders/shaders.properties", "shadow.resolution=2048\n");
            files.put("Bliss-main/shaders/world0/composite2.fsh", "#version 120\n#include \"/dimensions/composite1.fsh\"\n");
            files.put("Bliss-main/shaders/world-1/composite2.fsh", "#version 120\n#include \"/dimensions/composite1.fsh\"\n");
            files.put("Bliss-main/shaders/world1/composite2.fsh", "#version 120\n#include \"/dimensions/composite1.fsh\"\n");
            files.put("Bliss-main/shaders/world0/composite1.fsh", "#version 120\n#include \"/dimensions/composite.fsh\"\n");
            files.put("Bliss-main/shaders/dimensions/composite1.fsh", """
                    uniform sampler2D colortex1;
                    uniform sampler2D colortex8;
                    uniform sampler2D depthtex0;
                    void main() {
                        gl_FragData[0].rgb = (Indirect_lighting + Direct_lighting) * albedo;
                    }
                    """);
            files.put("Bliss-main/shaders/dimensions/all_translucent.fsh", """
                    uniform sampler2D depthtex0;
                    void main() {
                        vec3 FinalColor = (Indirect_lighting + Direct_lighting) * Albedo;
                        vec3 Reflections_Final = vec3(0.0);
                        Reflections_Final += SunReflection;
                    }
                    """);
            files.put("Bliss-main/shaders/dimensions/composite3.fsh", """
                    uniform sampler2D colortex3;
                    uniform sampler2D depthtex0;
                    void main() {
                        vec3 color = texture2D(colortex3, texcoord).rgb;
                        color += vl.rgb;
                        gl_FragData[1].rgb = clamp(color.rgb, 0.0, 68000.0);
                    }
                    """);

            Path zip = createZipPack(tmp.resolve("Bliss_v2.1.2_Synthetic.zip"), files);
            byte[] originalBytes = Files.readAllBytes(zip);

            List<ShaderPackDetector.DetectedPack> detected = ShaderPackDetector.scanShaderpacksDir(tmp);
            assertEquals(1, detected.size(), "Bliss zip detected");
            assertEquals("bliss", detected.get(0).packFamily(), "Family is bliss");
            assertTrue(detected.get(0).isZip(), "Detected as zip");
            assertFalse(detected.get(0).alreadyPatched(), "Not yet patched");

            PatchRecipe recipe = PatchRecipe.loadBuiltin("bliss");
            assertNotNull(recipe, "Builtin bliss recipe loaded");

            AnchorPatchEngine.PatchReport report = AnchorPatchEngine.patch(
                    zip, detected.get(0).expectedPatchedDir(), recipe, AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, false
            );
            assertTrue(report.success(), "Bliss patch succeeded: " + report.summaryError());
            assertTrue(java.util.Arrays.equals(originalBytes, Files.readAllBytes(zip)), "Original ZIP never mutated");

            Path outDir = detected.get(0).expectedPatchedDir();
            String defFsh = Files.readString(outDir.resolve("shaders/dimensions/composite1.fsh"));
            assertTrue(defFsh.contains("ALB_BLISS_DEFERRED_INCLUDE_V1"), "Bliss composite1 include present");
            assertTrue(defFsh.contains("albEvaluateDeferredPbr"), "Bliss Deferred PBR call injected");

            String compFsh = Files.readString(outDir.resolve("shaders/dimensions/composite3.fsh"));
            assertTrue(compFsh.contains("ALB_BLISS_VOL_INCLUDE_V1"), "Bliss composite3 include present");
            assertTrue(compFsh.contains("albEvaluateVolumetricScatter"), "Bliss Volumetric call injected");

            String transFsh = Files.readString(outDir.resolve("shaders/dimensions/all_translucent.fsh"));
            assertTrue(transFsh.contains("ALB_BLISS_TRANS_REFL_V1"), "Bliss water/glass reflection injected");
            assertTrue(transFsh.contains("albEvaluateMirrorReflection"), "Bliss mirror reflection call present");

            String props = Files.readString(outDir.resolve("shaders/shaders.properties"));
            assertTrue(props.contains("customTexture.albLightTex = arcanelight_bridge:dynamic/light_data"), "CUSTOM_TEXTURE light sampler bound");
            assertTrue(props.contains("customTexture.albVoxelTex = arcanelight_bridge:dynamic/voxel_data"), "CUSTOM_TEXTURE voxel sampler bound");

            assertTrue(Files.isRegularFile(outDir.resolve("shaders/lib/arcanelight/alb_binding_gl.glsl")), "Binding GLSL copied");
            assertTrue(Files.isRegularFile(outDir.resolve("shaders/lib/arcanelight/alb_eval_pbr.glsl")), "PBR GLSL copied");
            assertTrue(Files.isRegularFile(outDir.resolve("shaders/lib/arcanelight/alb_volumetric.glsl")), "Volumetric GLSL copied");

            PatchManifest manifest = PatchManifest.readFromDirectory(outDir);
            assertNotNull(manifest, "Manifest written");
            assertEquals("2.0", manifest.abiVersion, "Manifest ABI version stamped 2.0");
            assertEquals("1.2.0", manifest.bridgeVersion, "Manifest bridgeVersion stamped 1.2.0");
            assertTrue(manifest.isAbiV12OrNewer(), "Manifest recognized as ABI v1.2+");
            assertTrue(manifest.isAbiV13OrNewer(), "Manifest recognized as ABI v1.3+");
            assertTrue(manifest.isAbiV20OrNewer(), "Manifest recognized as ABI v2.0+");
            assertEquals("bliss", manifest.packFamily, "Manifest family");
            assertEquals(LightBufferLayout.UploadStage.AFTER_SKY, manifest.resolvedUploadStage(), "Bliss stage AFTER_SKY for water/glass + deferred");
            assertTrue(manifest.supportsContactShadows, "Bliss supports 3D voxel + contact shadows");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testComplementaryForwardAndCompositeZipPatch() throws Exception {
        Path tmp = Files.createTempDirectory("alb_comp_test");
        try {
            Map<String, String> files = new LinkedHashMap<>();
            files.put("shaders/shaders.properties", "profile.HIGH=...\n");
            files.put("shaders/lib/lighting/mainLighting.glsl", """
                    uniform sampler2D tex;
                    uniform sampler2D lightmap;
                    void DoLighting(inout vec4 color, vec3 playerPos, vec3 normalM, float smoothnessG) {
                        vec3 finalDiffuse = vec3(1.0);
                        vec3 lightHighlight = vec3(0.0);
                        color.rgb *= finalDiffuse;
                        color.rgb += lightHighlight;
                    }
                    """);
            files.put("shaders/program/gbuffers_water.glsl", """
                    void main() {
                        vec4 color = vec4(1.0);
                        vec4 reflection = vec4(0.0);
                        color.rgb = mix(color.rgb, reflection.rgb, fresnelM);
                    }
                    """);
            files.put("shaders/program/composite1.glsl", """
                    uniform sampler2D colortex0;
                    uniform sampler2D depthtex0;
                    void main() {
                        vec3 color = texelFetch(colortex0, texelCoord, 0).rgb;
                        gl_FragData[0] = vec4(color, 1.0);
                    }
                    """);

            Path zip = createZipPack(tmp.resolve("ComplementaryUnbound_r5.10.1.zip"), files);
            List<ShaderPackDetector.DetectedPack> detected = ShaderPackDetector.scanShaderpacksDir(tmp);
            assertEquals(1, detected.size(), "Complementary zip detected");
            assertEquals("complementary", detected.get(0).packFamily(), "Family is complementary");

            PatchRecipe recipe = PatchRecipe.loadBuiltin("complementary");
            AnchorPatchEngine.PatchReport report = AnchorPatchEngine.patch(
                    zip, detected.get(0).expectedPatchedDir(), recipe, AnchorPatchEngine.TextureSyntax.TEXTURE_STAGE, false
            );
            assertTrue(report.success(), "Complementary patch succeeded: " + report.summaryError());

            Path outDir = detected.get(0).expectedPatchedDir();
            String mainLit = Files.readString(outDir.resolve("shaders/lib/lighting/mainLighting.glsl"));
            assertTrue(mainLit.contains("ALB_COMP_FORWARD_INCLUDE_V1"), "Complementary forward include present");
            assertTrue(mainLit.contains("ALB_COMP_SAVE_ALBEDO_V1"), "Complementary unlit albedo captured before finalDiffuse");
            assertTrue(mainLit.contains("albEvaluateForwardPbr"), "Complementary Forward PBR injected in DoLighting");

            String comp = Files.readString(outDir.resolve("shaders/program/composite1.glsl"));
            assertTrue(comp.contains("ALB_COMP_VOL_INJECT_V1"), "Complementary volumetric injected");
            assertTrue(comp.contains("albEvaluateVolumetricScatter"), "Complementary volumetric call");

            String waterGlsl = Files.readString(outDir.resolve("shaders/program/gbuffers_water.glsl"));
            assertTrue(waterGlsl.contains("ALB_COMP_WATER_REFLECT_V1"), "Complementary water/glass reflection injected");
            assertTrue(waterGlsl.contains("albEvaluateMirrorReflection"), "Complementary mirror reflection call");

            String props = Files.readString(outDir.resolve("shaders/shaders.properties"));
            assertTrue(props.contains("texture.gbuffers.albLightTex = arcanelight_bridge:dynamic/light_data"), "Gbuffers stage bound");
            assertTrue(props.contains("texture.gbuffers.albVoxelTex = arcanelight_bridge:dynamic/voxel_data"), "Gbuffers voxel bound");
            assertTrue(props.contains("texture.composite.albLightTex = arcanelight_bridge:dynamic/light_data"), "Composite stage bound");

            PatchManifest manifest = PatchManifest.readFromDirectory(outDir);
            assertNotNull(manifest, "Manifest written");
            assertEquals("complementary", manifest.packFamily, "Manifest family");
            assertEquals(LightBufferLayout.UploadStage.AFTER_SKY, manifest.resolvedUploadStage(), "Complementary stage AFTER_SKY");
            assertFalse(manifest.supportsContactShadows, "Complementary is forward-only (uses 3D Voxel shadows, not deferred contact shadows)");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testIdempotentDoublePatch() throws Exception {
        Path tmp = Files.createTempDirectory("alb_idemp_test");
        try {
            Path src = tmp.resolve("Complementary_Raw");
            Files.createDirectories(src.resolve("shaders/lib/lighting"));
            Files.writeString(src.resolve("shaders/shaders.properties"), "a=1\n");
            Files.writeString(src.resolve("shaders/lib/lighting/mainLighting.glsl"), """
                    void DoLighting(inout vec4 color, vec3 playerPos, vec3 normalM, float smoothnessG) {
                        vec3 finalDiffuse = vec3(1.0);
                        vec3 lightHighlight = vec3(0.0);
                        color.rgb *= finalDiffuse;
                        color.rgb += lightHighlight;
                    }
                    """);

            PatchRecipe recipe = PatchRecipe.loadBuiltin("complementary");
            Path out1 = tmp.resolve("Out1");
            Path out2 = tmp.resolve("Out2");
            assertTrue(AnchorPatchEngine.patch(src, out1, recipe, AnchorPatchEngine.TextureSyntax.TEXTURE_STAGE, false).success(), "First patch ok");
            assertTrue(AnchorPatchEngine.patch(out1, out2, recipe, AnchorPatchEngine.TextureSyntax.TEXTURE_STAGE, false).success(), "Second patch ok");

            String lit = Files.readString(out2.resolve("shaders/lib/lighting/mainLighting.glsl"));
            int firstIdx = lit.indexOf("ALB_COMP_FORWARD_PBR_V1");
            int lastIdx = lit.lastIndexOf("ALB_COMP_FORWARD_PBR_V1");
            assertTrue(firstIdx >= 0 && firstIdx == lastIdx, "Guard marker must appear strictly once");

            String props = Files.readString(out2.resolve("shaders/shaders.properties"));
            int pFirst = props.indexOf(PatchManifest.PROPERTIES_MARKER + " START");
            int pLast = props.lastIndexOf(PatchManifest.PROPERTIES_MARKER + " START");
            assertTrue(pFirst >= 0 && pFirst == pLast, "Properties block must appear strictly once");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testMissingRequiredAnchorFailsDryRunWithoutWritingDisk() throws Exception {
        Path tmp = Files.createTempDirectory("alb_fail_test");
        try {
            Path src = tmp.resolve("BrokenPack");
            Files.createDirectories(src.resolve("shaders/lib/lighting"));
            Files.writeString(src.resolve("shaders/lib/lighting/mainLighting.glsl"), "// completely unrelated file\n");

            Path outDir = tmp.resolve("ShouldNotExist");
            PatchRecipe recipe = PatchRecipe.loadBuiltin("complementary");
            AnchorPatchEngine.PatchReport rep = AnchorPatchEngine.patch(
                    src, outDir, recipe, AnchorPatchEngine.TextureSyntax.TEXTURE_STAGE, false
            );
            assertFalse(rep.success(), "Missing required anchor must fail");
            assertFalse(rep.errors().isEmpty(), "Error diagnostics populated");
            assertFalse(Files.exists(outDir), "Failed dry-run must never create output directory on disk");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testSixteenSamplerGl33AuditWarning() throws Exception {
        Path tmp = Files.createTempDirectory("alb_sampler_test");
        try {
            StringBuilder glsl = new StringBuilder("#version 120\n");
            for (int i = 0; i < 16; i++) {
                glsl.append("uniform sampler2D s").append(i).append(";\n");
            }
            glsl.append("void main() {\n    gl_FragData[0].rgb = (Indirect_lighting + Direct_lighting) * albedo;\n}\n");

            Path src = tmp.resolve("Bliss_Heavy");
            Files.createDirectories(src.resolve("shaders/dimensions"));
            Files.writeString(src.resolve("shaders/dimensions/composite1.fsh"), glsl.toString());

            PatchRecipe recipe = PatchRecipe.loadBuiltin("bliss");
            AnchorPatchEngine.PatchReport rep = AnchorPatchEngine.patch(
                    src, tmp.resolve("DryOut"), recipe, AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, true
            );
            assertTrue(rep.success(), "Patch succeeds while emitting audit warning");
            assertEquals(18, rep.samplerAudit().get("shaders/dimensions/composite1.fsh").intValue(), "16 + 2 (albLightTex + albVoxelTex) = 18 samplers audited");
            boolean warned = rep.warnings().stream().anyMatch(w -> w.contains("16 GL 3.3/macOS limit"));
            assertTrue(warned, "16-sampler GL 3.3/macOS warning emitted");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testCustomTextureSyntaxToggle() {
        String custom = AnchorPatchEngine.mergeShadersProperties(
                "foo=bar\n", List.of("deferred", "composite"), AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE
        );
        assertTrue(custom.contains("customTexture.albLightTex = arcanelight_bridge:dynamic/light_data"), "CUSTOM_TEXTURE emitted");
        assertFalse(custom.contains("texture.deferred.albLightTex"), "No stage syntax in CUSTOM_TEXTURE mode");

        String switched = AnchorPatchEngine.mergeShadersProperties(
                custom, List.of("gbuffers", "composite"), AnchorPatchEngine.TextureSyntax.TEXTURE_STAGE
        );
        assertFalse(switched.contains("customTexture.albLightTex"), "Old CUSTOM_TEXTURE cleanly stripped");
        assertTrue(switched.contains("texture.gbuffers.albLightTex = arcanelight_bridge:dynamic/light_data"), "New TEXTURE_STAGE emitted");
    }

    @UnitTest
    public void testActivePackDetectorZeroDiskIoCachingAndReloadInvalidation() throws Exception {
        Path tmp = Files.createTempDirectory("alb_cache_test");
        try {
            PocShaderPackGenerator.generate(tmp, AnchorPatchEngine.TextureSyntax.TEXTURE_STAGE);
            ActivePackDetector det = new ActivePackDetector(tmp);

            for (int frame = 0; frame < 100; frame++) {
                det.refreshIfChanged(true, PocShaderPackGenerator.POC_PACK_NAME, 424242);
            }
            assertTrue(det.isPatchedPackActive(), "PoC pack detected as patched");
            assertEquals(1, det.getDiskCheckCount(), "100 identical frames must execute strictly 1 disk check");

            // Simulate F3+R / Iris.reload() changing pipeline identity
            det.refreshIfChanged(true, PocShaderPackGenerator.POC_PACK_NAME, 999999);
            assertEquals(2, det.getDiskCheckCount(), "Pipeline identity change triggers re-read");

            det.invalidate();
            det.refreshIfChanged(true, PocShaderPackGenerator.POC_PACK_NAME, 999999);
            assertEquals(3, det.getDiskCheckCount(), "Explicit invalidate triggers re-read");

            det.refreshIfChanged(true, "UnpatchedPack.zip", 111);
            assertFalse(det.isPatchedPackActive(), "Unpatched pack returns false");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testPocShaderPackGeneratorRoundTrip() throws Exception {
        Path tmp = Files.createTempDirectory("alb_poc_test");
        try {
            Path pack = PocShaderPackGenerator.generate(tmp, AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE);
            assertTrue(Files.isRegularFile(pack.resolve("alb_manifest.json")), "PoC manifest created");
            assertTrue(Files.isRegularFile(pack.resolve("shaders/composite.fsh")), "PoC composite.fsh created");
            assertTrue(Files.isRegularFile(pack.resolve("shaders/final.fsh")), "PoC final.fsh created");
            assertTrue(Files.isRegularFile(pack.resolve("shaders/lib/arcanelight/alb_binding_gl.glsl")), "PoC binding GLSL copied");

            String props = Files.readString(pack.resolve("shaders/shaders.properties"));
            assertTrue(props.contains("customTexture.albLightTex = arcanelight_bridge:dynamic/light_data"), "PoC respects CUSTOM_TEXTURE toggle");

            PatchManifest pocManifest = PatchManifest.readFromDirectory(pack);
            assertNotNull(pocManifest, "PoC manifest readable");
            assertFalse(pocManifest.supportsTerrain, "Diagnostic PoC pack must not disable Zoltraak terrain fallback (M-9)");
            assertFalse(pocManifest.supportsVolumetric, "Diagnostic PoC pack must not disable Zoltraak volumetric fallback (M-9)");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testBraceBlockStructuralFallbackAndExternalRecipeOverride() throws Exception {
        Path tmp = Files.createTempDirectory("alb_resilient_test");
        try {
            // Synthetic future Complementary update where finalDiffuse & lightHighlight lines were refactored,
            // plus a forward declaration and braces inside comments/strings to stress-test BRACE_BLOCK matching!
            Path src = tmp.resolve("Complementary_FutureRefactored");
            Files.createDirectories(src.resolve("shaders/lib/lighting"));
            Files.writeString(src.resolve("shaders/shaders.properties"), "profile.HIGH=1\n");
            Files.writeString(src.resolve("shaders/lib/lighting/mainLighting.glsl"), """
                    void DoLighting(inout vec4 color, vec3 playerPos, vec3 normalM, float smoothnessG);
                    void DoLighting(inout vec4 color, vec3 playerPos, vec3 normalM, float smoothnessG) {
                        // comment with fake braces } {
                        /* block comment } */
                        vec3 refactoredLighting = vec3(1.0);
                        if (smoothnessG > 0.0) {
                            color.rgb *= refactoredLighting;
                        }
                    }
                    """);

            PatchRecipe builtin = PatchRecipe.loadBuiltin("complementary");
            Path outDir = tmp.resolve("OutRefactored");
            AnchorPatchEngine.PatchReport rep = AnchorPatchEngine.patch(
                    src, outDir, builtin, AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, false
            );
            assertTrue(rep.success(), "Structural BRACE_BLOCK fallback patched refactored pack: " + rep.summaryError());

            String patched = Files.readString(outDir.resolve("shaders/lib/lighting/mainLighting.glsl"));
            int saveIdx = patched.indexOf("ALB_COMP_SAVE_ALBEDO_V1");
            int pbrIdx = patched.indexOf("ALB_COMP_FORWARD_PBR_V1");
            int bodyRefIdx = patched.indexOf("refactoredLighting");
            assertTrue(saveIdx > 0 && saveIdx < bodyRefIdx, "BRACE_BLOCK_START injected unlit albedo capture at start of DoLighting body");
            assertTrue(pbrIdx > bodyRefIdx, "BRACE_BLOCK_END injected Forward PBR right before closing brace of DoLighting");

            // Test legacy v1.1 & v1.2 manifest detection vs v1.3 manifest
            PatchManifest legacy11 = PatchManifest.fromJson("{\"packFamily\":\"bliss\",\"uploadStage\":\"AFTER_SKY\"}");
            assertNotNull(legacy11, "Legacy 1.1 manifest parsed");
            assertEquals("1.1", legacy11.abiVersion, "Missing abiVersion defaults safely to 1.1");
            assertFalse(legacy11.isAbiV12OrNewer(), "Legacy 1.1 manifest must not be treated as ABI v1.2+");
            assertFalse(legacy11.isAbiV13OrNewer(), "Legacy 1.1 manifest must not be treated as ABI v1.3+");

            PatchManifest legacy12 = PatchManifest.fromJson("{\"packFamily\":\"bliss\",\"abiVersion\":\"1.2\",\"uploadStage\":\"AFTER_SKY\"}");
            assertNotNull(legacy12, "Legacy 1.2 manifest parsed");
            assertTrue(legacy12.isAbiV12OrNewer(), "Legacy 1.2 manifest is v1.2+");
            assertFalse(legacy12.isAbiV13OrNewer(), "Legacy 1.2 manifest must keep 256x128 compatibility mode (not v1.3+)");

            // Test external recipe override directory
            Path extDir = tmp.resolve("external_patches");
            Files.createDirectories(extDir);
            Files.writeString(extDir.resolve("complementary.json"), """
                    {
                      "packFamily": "complementary",
                      "displayName": "Custom External Override Recipe",
                      "uploadStage": "AFTER_SKY",
                      "rules": []
                    }
                    """);
            PatchRecipe loaded = PatchRecipe.loadWithExternalOverride("complementary", extDir);
            assertNotNull(loaded, "External override recipe loaded");
            assertEquals("Custom External Override Recipe", loaded.displayName, "External JSON overrides bundled JAR recipe");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testBslZipPatch() throws Exception {
        Path tmp = Files.createTempDirectory("alb_bsl_test");
        try {
            Map<String, String> files = new LinkedHashMap<>();
            files.put("shaders/shaders.properties", "profile.HIGH=1\n");
            files.put("shaders/lib/lighting/forwardLighting.glsl", """
                    void GetLighting(inout vec3 albedo, out vec3 shadow, vec3 viewPos, vec3 worldPos, vec3 normal) {
                        vec3 sceneLighting = vec3(0.2);
                        albedo *= max(sceneLighting, vec3(0.0));
                        albedo *= vanillaDiffuse;
                        #ifdef DESATURATION
                        albedo = mix(vec3(0.1), albedo, 0.5);
                        #endif
                    }
                    """);
            files.put("shaders/program/gbuffers_water.glsl", """
                    void main() {
                        vec4 albedo = vec4(1.0);
                        vec4 reflection = vec4(0.0);
                        albedo.rgb = mix(albedo.rgb, reflection.rgb, fresnel);
                    }
                    """);
            files.put("shaders/program/composite.glsl", """
                    #ifdef FSH
                    uniform sampler2D colortex0;
                    uniform sampler2D depthtex0;
                    uniform mat4 gbufferProjectionInverse;
                    uniform mat4 gbufferModelViewInverse;
                    void main() {
                        vec4 color = texture2D(colortex0, texCoord);
                        vec3 reflectionColor = pow(color.rgb, vec3(0.125)) * 0.5;
                        gl_FragData[0] = color;
                    }
                    #endif
                    #ifdef VSH
                    void main() { gl_Position = ftransform(); }
                    #endif
                    """);

            Path zip = createZipPack(tmp.resolve("BSL_v10.1.8_Synthetic.zip"), files);
            List<ShaderPackDetector.DetectedPack> detected = ShaderPackDetector.scanShaderpacksDir(tmp);
            assertEquals(1, detected.size(), "BSL zip detected");
            assertEquals("bsl", detected.get(0).packFamily(), "Family is bsl");

            PatchRecipe recipe = PatchRecipe.loadBuiltin("bsl");
            AnchorPatchEngine.PatchReport report = AnchorPatchEngine.patch(
                    zip, detected.get(0).expectedPatchedDir(), recipe, AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, false
            );
            assertTrue(report.success(), "BSL patch succeeded: " + report.summaryError());
            assertEquals(6, report.appliedRuleCount(), "All 6 BSL rules applied");

            Path outDir = detected.get(0).expectedPatchedDir();
            String fl = Files.readString(outDir.resolve("shaders/lib/lighting/forwardLighting.glsl"));
            int saveIdx = fl.indexOf("ALB_BSL_SAVE_ALBEDO_V1");
            int desatIdx = fl.indexOf("#ifdef DESATURATION");
            int pbrIdx = fl.indexOf("ALB_BSL_FORWARD_PBR_V1");
            assertTrue(saveIdx > 0 && saveIdx < desatIdx, "BSL saves unlit albedo before lighting/desaturation");
            assertTrue(pbrIdx > desatIdx, "BSL injects Forward PBR after desaturation block");

            String water = Files.readString(outDir.resolve("shaders/program/gbuffers_water.glsl"));
            assertTrue(water.contains("ALB_BSL_WATER_REFLECT_V1") && water.contains("albEvaluateMirrorReflection"), "BSL water reflection injected");

            String comp = Files.readString(outDir.resolve("shaders/program/composite.glsl"));
            int volInc = comp.indexOf("ALB_BSL_VOL_INCLUDE_V1");
            int vshIdx = comp.indexOf("#ifdef VSH");
            int volInj = comp.indexOf("ALB_BSL_VOL_INJECT_V1");
            int reflColIdx = comp.indexOf("vec3 reflectionColor = pow(color.rgb");
            assertTrue(volInc > 0 && volInc < vshIdx, "BSL volumetric include placed inside FSH");
            assertTrue(volInj > 0 && volInj < reflColIdx, "BSL volumetric injected before reflectionColor");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testPhotonDeferredAndTranslucentZipPatch() throws Exception {
        Path tmp = Files.createTempDirectory("alb_photon_test");
        try {
            Map<String, String> files = new LinkedHashMap<>();
            files.put("shaders/shaders.properties", "profile.high=1\n");
            files.put("shaders/program/d4_deferred_shading.fsh", """
                    uniform sampler3D depthtex0;
                    uniform sampler2D depthtex1;
                    void main() {
                        vec3 fragment_color = vec3(0.0);
                        // Specular reflections
                    #if defined ENVIRONMENT_REFLECTIONS || defined SKY_REFLECTIONS
                        fragment_color += vec3(0.0);
                    #endif
                    }
                    """);
            files.put("shaders/program/gbuffers_all_translucent.fsh", """
                    uniform sampler2D depthtex1;
                    void main() {
                        vec4 fragment_color = vec4(1.0);
                        // Specular highlight
                    #if (defined WORLD_OVERWORLD || defined WORLD_END) && !defined NO_NORMAL
                        fragment_color.rgb += vec3(0.0);
                    #endif
                        // Blending
                    #if defined PROGRAM_GBUFFERS_WATER
                        fragment_color.a = 0.8;
                    #endif
                    }
                    """);
            files.put("shaders/program/c1_blend_layers.fsh", """
                    uniform sampler2D colortex0;
                    uniform sampler2D depthtex0;
                    void main() {
                        vec3 fragment_color = vec3(0.0);
                    }
                    """);

            Path zip = createZipPack(tmp.resolve("photon_v1.4_Synthetic.zip"), files);
            List<ShaderPackDetector.DetectedPack> detected = ShaderPackDetector.scanShaderpacksDir(tmp);
            assertEquals(1, detected.size(), "Photon zip detected");
            assertEquals("photon", detected.get(0).packFamily(), "Family is photon");

            PatchRecipe recipe = PatchRecipe.loadBuiltin("photon");
            AnchorPatchEngine.PatchReport report = AnchorPatchEngine.patch(
                    zip, detected.get(0).expectedPatchedDir(), recipe, AnchorPatchEngine.TextureSyntax.TEXTURE_STAGE, false
            );
            assertTrue(report.success(), "Photon patch succeeded: " + report.summaryError());
            assertEquals(7, report.appliedRuleCount(), "All 7 Photon rules applied");

            Path outDir = detected.get(0).expectedPatchedDir();
            String d4 = Files.readString(outDir.resolve("shaders/program/d4_deferred_shading.fsh"));
            assertTrue(d4.contains("ALB_PHOTON_DEFERRED_PBR_V1"), "Photon deferred PBR present");
            assertTrue(d4.contains("albEvaluateDeferredPbrGeo") && d4.contains("depthtex1"), "Photon uses opaque sampler2D depthtex1 (not sampler3D depthtex0)");
            assertTrue(d4.contains("working_to_display_color") && d4.contains("rec709_to_working_color"), "Photon deferred converts Rec.2020 <-> Rec.709");

            String tr = Files.readString(outDir.resolve("shaders/program/gbuffers_all_translucent.fsh"));
            assertTrue(tr.contains("ALB_PHOTON_TRANS_DIFF_V1") && tr.contains("ALB_PHOTON_TRANS_REFL_V1"), "Photon translucent diffuse + reflection injected");
            assertTrue(tr.contains("PROGRAM_GBUFFERS_SPIDEREYES"), "Photon translucent skips emissive spidereyes");
            assertTrue(tr.contains("rec709_to_working_color") && tr.contains("working_to_display_color"), "Photon translucent converts Rec.2020 <-> Rec.709");

            String c1 = Files.readString(outDir.resolve("shaders/program/c1_blend_layers.fsh"));
            assertTrue(c1.contains("ALB_PHOTON_VOL_INJECT_V1") && c1.contains("albEvaluateVolumetricScatterUv"), "Photon volumetric injected");
            assertTrue(c1.contains("rec709_to_working_color"), "Photon volumetric converts Rec.709 -> Rec.2020");

            String props = Files.readString(outDir.resolve("shaders/shaders.properties"));
            assertTrue(props.contains("texture.deferred.albLightTex = arcanelight_bridge:dynamic/light_data"), "Photon TEXTURE_STAGE binds deferred stage");
            assertTrue(props.contains("texture.gbuffers.albLightTex = arcanelight_bridge:dynamic/light_data"), "Photon TEXTURE_STAGE binds gbuffers stage");
            assertTrue(props.contains("texture.composite.albLightTex = arcanelight_bridge:dynamic/light_data"), "Photon TEXTURE_STAGE binds composite stage");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testSolasZipPatch() throws Exception {
        Path tmp = Files.createTempDirectory("alb_solas_test");
        try {
            Map<String, String> files = new LinkedHashMap<>();
            files.put("shaders/shaders.properties", "profile.HIGH=1\n");
            files.put("shaders/lib/lighting/gbuffersLighting.glsl", """
                    void gbuffersLighting(in vec4 color, inout vec4 albedo, in vec3 screenPos, in vec3 viewPos, in vec3 worldPos, in vec3 newNormal) {
                        vec3 worldNormal = normalize(ToWorld(newNormal * 100000000.0));
                        albedo.rgb = pow(albedo.rgb, vec3(2.2));
                        vec3 finalColor = diffuseAlbedo + specularHighlight * vanillaDiffuse;
                        albedo.rgb = pow(max(finalColor, vec3(0.0)), vec3(1.0 / 2.2));
                    }
                    """);
            files.put("shaders/programs/gbuffers_water.glsl", """
                    void main() {
                        getReflection(albedo, viewPos, newNormal, fresnel, lightmap.y);
                        albedo.a = 0.9;
                    }
                    """);
            files.put("shaders/programs/composite1.glsl", "#ifdef FSH\nvoid main() { gl_FragData[0].rgb = color; }\n#endif\n");
            files.put("shaders/programs/composite.glsl", """
                    #ifdef FSH
                    uniform sampler2D colortex0;
                    #ifdef WATER_FOG
                    uniform sampler2D depthtex0;
                    uniform mat4 gbufferProjectionInverse;
                    #endif
                    void main() {
                        vec3 color = texture2D(colortex0, texCoord).rgb;
                        gl_FragData[0].rgb = color;
                    }
                    #endif
                    #ifdef VSH
                    void main() { gl_Position = ftransform(); }
                    #endif
                    """);

            Path zip = createZipPack(tmp.resolve("Solas-Shader-V3.10_Synthetic.zip"), files);
            List<ShaderPackDetector.DetectedPack> detected = ShaderPackDetector.scanShaderpacksDir(tmp);
            assertEquals(1, detected.size(), "Solas zip detected");
            assertEquals("solas", detected.get(0).packFamily(), "Family is solas");

            PatchRecipe recipe = PatchRecipe.loadBuiltin("solas");
            AnchorPatchEngine.PatchReport report = AnchorPatchEngine.patch(
                    zip, detected.get(0).expectedPatchedDir(), recipe, AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, false
            );
            assertTrue(report.success(), "Solas patch succeeded: " + report.summaryError());
            assertEquals(5, report.appliedRuleCount(), "All 5 Solas rules applied");

            Path outDir = detected.get(0).expectedPatchedDir();
            String gl = Files.readString(outDir.resolve("shaders/lib/lighting/gbuffersLighting.glsl"));
            int pbrIdx = gl.indexOf("ALB_SOLAS_FORWARD_PBR_V1");
            int powBackIdx = gl.indexOf("albedo.rgb = pow(max(finalColor");
            assertTrue(pbrIdx > 0 && pbrIdx < powBackIdx, "Solas Forward PBR injected BEFORE gamma 2.2 re-encoding");
            assertFalse(gl.contains("gbufferModelViewInverse"), "Solas gbuffersLighting stays Voxy-safe with zero gbufferModelViewInverse");

            String water = Files.readString(outDir.resolve("shaders/programs/gbuffers_water.glsl"));
            assertTrue(water.contains("ALB_SOLAS_WATER_REFLECT_V1") && water.contains("albEvaluateMirrorReflection"), "Solas water reflection injected");

            String c0 = Files.readString(outDir.resolve("shaders/programs/composite.glsl"));
            assertTrue(c0.contains("#ifndef WATER_FOG"), "Solas composite.glsl adds fallback uniform guard for LOW/MEDIUM/HIGH/ULTRA");
            assertTrue(c0.contains("ALB_SOLAS_VOL_INJECT_V1"), "Solas volumetric injected in composite.glsl");

            PatchManifest solasManifest = PatchManifest.readFromDirectory(outDir);
            assertNotNull(solasManifest, "Solas manifest written");
            assertFalse(solasManifest.supportsContactShadows, "Solas is forward-only (supportsContactShadows == false)");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testMakeUpZipPatch() throws Exception {
        Path tmp = Files.createTempDirectory("alb_makeup_test");
        try {
            Map<String, String> files = new LinkedHashMap<>();
            files.put("shaders/shaders.properties", "profile.FAST=1\n");
            files.put("shaders/lib/config.glsl", "#define BLOOM\n");
            files.put("shaders/common/solid_blocks_fragment.glsl", """
                    uniform float pixelSizeX;
                    uniform float pixelSizeY;
                    uniform mat4 gbufferProjectionInverse;
                    uniform mat4 gbufferModelViewInverse;
                    void main() {
                        vec4 blockColor = vec4(1.0);
                        #if defined GBUFFER_BEACONBEAM
                            blockColor.rgb *= 1.5;
                        #else
                            blockColor.rgb *= mix(realLight, vec3(1.0), nightVision * 0.125);
                            blockColor.rgb *= mix(vec3(1.0, 1.0, 1.0), vec3(NV_COLOR_R, NV_COLOR_G, NV_COLOR_B), nightVision);
                        #endif
                        #include "/src/finalcolor.glsl"
                    }
                    """);
            files.put("shaders/common/water_blocks_fragment.glsl", """
                    #if defined CLOUD_REFLECTION && (V_CLOUDS != 0 && !defined UNKNOWN_DIM) && !defined NETHER
                        uniform mat4 gbufferModelViewInverse;
                    #endif
                    void main() {
                        vec4 blockColor = vec4(1.0);
                        #include "/src/finalcolor.glsl"
                    }
                    """);
            files.put("shaders/common/composite_fragment.glsl", """
                    uniform sampler2D colortex1;
                    uniform sampler2D depthtex0;
                    void main() {
                        vec4 blockColor = texture2DLod(colortex1, texcoord, 0);
                        float d = texture2DLod(depthtex0, texcoord, 0).r;
                        #ifdef BLOOM
                            if(isEyeInWater == 3) { blockColor.rgb = vec3(1.0); }
                        #endif
                        #ifdef BLOOM
                            // Bloom source
                            float bloom_luma = 0.0;
                            gl_FragData[0] = blockColor * bloom_luma;
                        #endif
                    }
                    """);

            Path zip = createZipPack(tmp.resolve("MakeUp-UltraFast-9.6b_Synthetic.zip"), files);
            List<ShaderPackDetector.DetectedPack> detected = ShaderPackDetector.scanShaderpacksDir(tmp);
            assertEquals(1, detected.size(), "MakeUp zip detected");
            assertEquals("makeup", detected.get(0).packFamily(), "Family is makeup");

            PatchRecipe recipe = PatchRecipe.loadBuiltin("makeup");
            AnchorPatchEngine.PatchReport report = AnchorPatchEngine.patch(
                    zip, detected.get(0).expectedPatchedDir(), recipe, AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, false
            );
            assertTrue(report.success(), "MakeUp patch succeeded: " + report.summaryError());
            assertEquals(7, report.appliedRuleCount(), "All 7 MakeUp rules applied");

            Path outDir = detected.get(0).expectedPatchedDir();
            String solid = Files.readString(outDir.resolve("shaders/common/solid_blocks_fragment.glsl"));
            assertTrue(solid.contains("ALB_MAKEUP_SAVE_ALBEDO_V1") && solid.contains("ALB_MAKEUP_SOLID_PBR_V1"), "MakeUp solid PBR injected");
            assertTrue(solid.contains("dFdx(albPlayerPos)"), "MakeUp uses unconditional geometric normal");

            String water = Files.readString(outDir.resolve("shaders/common/water_blocks_fragment.glsl"));
            assertTrue(water.contains("ALB_MAKEUP_WATER_INCLUDE_V1") && water.contains("ALB_MAKEUP_WATER_REFL_V1"), "MakeUp water reflection + guard injected");

            String comp = Files.readString(outDir.resolve("shaders/common/composite_fragment.glsl"));
            int snowIdx = comp.indexOf("isEyeInWater == 3");
            int volIdx = comp.indexOf("ALB_MAKEUP_VOL_INJECT_V1");
            int bloomSrcIdx = comp.indexOf("// Bloom source");
            assertTrue(volIdx > snowIdx && volIdx < bloomSrcIdx, "MakeUp volumetric injected AFTER snow fog and BEFORE Bloom source");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testAllSixFamiliesDetectedUnambiguouslyTogether() throws Exception {
        Path tmp = Files.createTempDirectory("alb_all6_detect_test");
        try {
            createZipPack(tmp.resolve("Alpha.zip"), Map.of(
                    "shaders/dimensions/composite1.fsh", "", "shaders/world0/composite1.fsh", ""));
            createZipPack(tmp.resolve("Beta.zip"), Map.of(
                    "shaders/lib/lighting/mainLighting.glsl", "", "shaders/program/composite1.glsl", ""));
            createZipPack(tmp.resolve("Gamma.zip"), Map.of(
                    "shaders/lib/lighting/forwardLighting.glsl", "", "shaders/program/composite.glsl", ""));
            createZipPack(tmp.resolve("Delta.zip"), Map.of(
                    "shaders/program/d4_deferred_shading.fsh", "", "shaders/program/c1_blend_layers.fsh", ""));
            createZipPack(tmp.resolve("Epsilon.zip"), Map.of(
                    "shaders/lib/lighting/gbuffersLighting.glsl", "", "shaders/programs/composite1.glsl", ""));
            createZipPack(tmp.resolve("Zeta.zip"), Map.of(
                    "shaders/common/solid_blocks_fragment.glsl", "",
                    "shaders/common/composite_fragment.glsl", "",
                    "shaders/lib/config.glsl", ""));

            List<ShaderPackDetector.DetectedPack> found = ShaderPackDetector.scanShaderpacksDir(tmp);
            assertEquals(6, found.size(), "All 6 packs detected by file layout alone (neutral ZIP filenames)");
            Map<String, String> byName = new LinkedHashMap<>();
            for (ShaderPackDetector.DetectedPack p : found) {
                byName.put(p.displayName(), p.packFamily());
            }
            assertEquals("bliss", byName.get("Alpha.zip"), "Bliss detected");
            assertEquals("complementary", byName.get("Beta.zip"), "Complementary detected");
            assertEquals("bsl", byName.get("Gamma.zip"), "BSL detected");
            assertEquals("photon", byName.get("Delta.zip"), "Photon detected");
            assertEquals("solas", byName.get("Epsilon.zip"), "Solas detected");
            assertEquals("makeup", byName.get("Zeta.zip"), "MakeUp detected");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testAutoPatchDetectsSyncsTxtAndSwitchesToPatchedPack() throws Exception {
        Path tmp = Files.createTempDirectory("alb_autopatch_ok");
        try {
            Map<String, String> files = new LinkedHashMap<>();
            files.put("shaders/shaders.properties", "profile.HIGH=1\n");
            files.put("shaders/lib/lighting/forwardLighting.glsl", """
                    void GetLighting(inout vec3 albedo, out vec3 shadow, vec3 viewPos, vec3 worldPos, vec3 normal) {
                        albedo *= max(sceneLighting, vec3(0.0));
                        albedo *= vanillaDiffuse;
                    }
                    """);
            files.put("shaders/program/gbuffers_water.glsl", """
                    void main() {
                        albedo.rgb = mix(albedo.rgb, reflection.rgb, fresnel);
                    }
                    """);
            files.put("shaders/program/composite.glsl", """
                    #ifdef FSH
                    void main() {
                        vec3 reflectionColor = pow(color.rgb, vec3(0.125)) * 0.5;
                        gl_FragData[0] = color;
                    }
                    #endif
                    """);
            createZipPack(tmp.resolve("BSL_Auto.zip"), files);
            Files.writeString(tmp.resolve("BSL_Auto.zip.txt"), "SHADOW_DISTANCE=160.0\nWATER_NORMALS=2\n");

            final String[] activePack = {"BSL_Auto.zip"};
            final int[] switchCount = {0};
            final boolean[] readyFired = {false};
            final boolean[] freshFlag = {false};

            AutoPatchCoordinator coord = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                @Override public boolean selectAndReloadShaderPack(String packName) {
                    activePack[0] = packName;
                    switchCount[0]++;
                    return true;
                }
                @Override public boolean reloadShaderPack() { return true; }
                @Override public void invalidatePackCache() {}
                @Override public void onPackReadyForSelfCheck(String pack, PatchManifest m, boolean fresh) {
                    readyFired[0] = true;
                    freshFlag[0] = fresh;
                }
            }, Runnable::run, 1, 1);

            // Tick 1: settle start -> Tick 2: settle expires & async patch (synchronous test executor) -> Tick 3: switch -> Tick 4-5: verify
            for (int t = 0; t < 6; t++) {
                PatchManifest m = Files.isDirectory(tmp.resolve(activePack[0]))
                        ? PatchManifest.readFromDirectory(tmp.resolve(activePack[0])) : null;
                coord.tick(true, false, true, true, activePack[0], 100 + switchCount[0], true, m,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            }

            String expectedPatched = "BSL_Auto" + ShaderPackDetector.PATCHED_SUFFIX;
            assertEquals(expectedPatched, activePack[0], "Auto-switched to patched BSL folder");
            assertEquals(1, switchCount[0], "Switched strictly once");
            assertTrue(readyFired[0] && freshFlag[0], "Post-reload self-check callback fired with freshAutoPatched=true");
            assertTrue(Files.isRegularFile(tmp.resolve(expectedPatched + ".txt")), "User .txt shader settings preserved");
            assertTrue(Files.readString(tmp.resolve(expectedPatched + ".txt")).contains("SHADOW_DISTANCE=160.0"), "User .txt content copied intact");

            PatchManifest manifest = PatchManifest.readFromDirectory(tmp.resolve(expectedPatched));
            assertNotNull(manifest, "Patched manifest exists");
            assertTrue(manifest.hookedTerrainPbr && manifest.hookedVoxelShadows
                    && manifest.hookedWaterReflections && manifest.hookedVolumetricFog,
                    "All 4 visual subsystems hooked in manifest");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testAutoUpgradeOutdatedAbiV12PackToV13() throws Exception {
        Path tmp = Files.createTempDirectory("alb_autoupgrade_test");
        try {
            Map<String, String> files = new LinkedHashMap<>();
            files.put("shaders/shaders.properties", "profile.HIGH=1\n");
            files.put("shaders/lib/lighting/gbuffersLighting.glsl", """
                    void gbuffersLighting(in vec4 color, inout vec4 albedo, in vec3 screenPos, in vec3 viewPos, in vec3 worldPos, in vec3 newNormal) {
                        vec3 worldNormal = normalize(ToWorld(newNormal * 100000000.0));
                        vec3 finalColor = diffuseAlbedo;
                        albedo.rgb = pow(max(finalColor, vec3(0.0)), vec3(1.0 / 2.2));
                    }
                    """);
            files.put("shaders/programs/composite.glsl", """
                    #ifdef FSH
                    void main() { gl_FragData[0].rgb = color; }
                    #endif
                    """);
            files.put("shaders/programs/composite1.glsl", """
                    #ifdef FSH
                    void main() { gl_FragData[0].rgb = color; }
                    #endif
                    """);
            createZipPack(tmp.resolve("Solas_V3.zip"), files);

            // Simulate an older ABI 1.2 already-patched folder currently active in Iris
            String patchedName = "Solas_V3" + ShaderPackDetector.PATCHED_SUFFIX;
            Path patchedDir = tmp.resolve(patchedName);
            Files.createDirectories(patchedDir);
            PatchManifest oldManifest = new PatchManifest();
            oldManifest.abiVersion = "1.2";
            oldManifest.packFamily = "solas";
            oldManifest.sourcePackName = "Solas_V3.zip";
            oldManifest.writeToDirectory(patchedDir);

            final int[] reloadCount = {0};
            final boolean[] readyFired = {false};

            AutoPatchCoordinator coord = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                @Override public boolean selectAndReloadShaderPack(String packName) { return false; }
                @Override public boolean reloadShaderPack() { reloadCount[0]++; return true; }
                @Override public void invalidatePackCache() {}
                @Override public void onPackReadyForSelfCheck(String pack, PatchManifest m, boolean fresh) {
                    readyFired[0] = m != null && m.isAbiV20OrNewer();
                }
            }, Runnable::run, 0, 1);

            for (int t = 0; t < 5; t++) {
                PatchManifest cur = PatchManifest.readFromDirectory(patchedDir);
                coord.tick(true, false, true, true, patchedName, 200 + reloadCount[0], true, cur,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            }

            assertEquals(1, reloadCount[0], "Upgraded in-place and reloaded once");
            PatchManifest upgraded = PatchManifest.readFromDirectory(patchedDir);
            assertNotNull(upgraded, "Upgraded manifest exists");
            assertEquals("2.0", upgraded.abiVersion, "Manifest auto-upgraded to ABI 2.0");
            assertTrue(readyFired[0], "Post-upgrade self-check verified ABI 2.0");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testAutoRollbackOnShaderCompileFailureAndNoLoop() throws Exception {
        Path tmp = Files.createTempDirectory("alb_rollback_test");
        try {
            Map<String, String> files = new LinkedHashMap<>();
            files.put("shaders/shaders.properties", "a=1\n");
            files.put("shaders/lib/lighting/mainLighting.glsl", """
                    void DoLighting(inout vec4 color, vec3 playerPos, vec3 normalM, float smoothnessG) {
                        color.rgb *= finalDiffuse;
                        color.rgb += lightHighlight;
                    }
                    """);
            files.put("shaders/program/gbuffers_water.glsl", """
                    void main() {
                        color.rgb = mix(color.rgb, reflection.rgb, fresnelM);
                    }
                    """);
            files.put("shaders/program/composite1.glsl", "void main() { gl_FragData[0] = vec4(color, 1.0); }\n");
            createZipPack(tmp.resolve("Comp_BrokenCompile.zip"), files);

            final String[] activePack = {"Comp_BrokenCompile.zip"};
            final int[] switchCalls = {0};
            final boolean[] rolledBack = {false};

            AutoPatchCoordinator coord = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                @Override public boolean selectAndReloadShaderPack(String packName) {
                    activePack[0] = packName;
                    switchCalls[0]++;
                    return true;
                }
                @Override public boolean reloadShaderPack() { return true; }
                @Override public void invalidatePackCache() {}
                @Override public void onAutoRollback(String restored, String failed) {
                    rolledBack[0] = "Comp_BrokenCompile.zip".equals(restored);
                }
            }, Runnable::run, 0, 1);

            // Simulate compile failure (pipelineCompiledHealthy = false whenever patched pack is active)
            for (int t = 0; t < 12; t++) {
                boolean isPatched = activePack[0].endsWith(ShaderPackDetector.PATCHED_SUFFIX);
                PatchManifest m = isPatched ? PatchManifest.readFromDirectory(tmp.resolve(activePack[0])) : null;
                coord.tick(true, false, true, true, activePack[0], 300 + switchCalls[0], !isPatched, m,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            }

            assertTrue(rolledBack[0], "Auto-rollback triggered when patched shader failed to compile");
            assertEquals("Comp_BrokenCompile.zip", activePack[0], "Restored original unmodified pack");
            assertEquals(2, switchCalls[0], "Strictly 2 switches (to patched + rollback to original) — zero retry loop");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testRespectsUserManualRevertToOriginalPack() throws Exception {
        Path tmp = Files.createTempDirectory("alb_optout_test");
        try {
            Map<String, String> files = new LinkedHashMap<>();
            files.put("shaders/shaders.properties", "a=1\n");
            files.put("shaders/lib/lighting/mainLighting.glsl", "void DoLighting(inout vec4 color) { color.rgb *= finalDiffuse; }\n");
            files.put("shaders/program/gbuffers_water.glsl", """
                    void main() {
                        color.rgb = mix(color.rgb, reflection.rgb, fresnelM);
                    }
                    """);
            files.put("shaders/program/composite1.glsl", "void main() { gl_FragData[0] = vec4(color, 1.0); }\n");
            createZipPack(tmp.resolve("Comp_Manual.zip"), files);

            String patchedName = "Comp_Manual" + ShaderPackDetector.PATCHED_SUFFIX;
            PatchManifest m = new PatchManifest();
            m.abiVersion = "1.3";
            m.packFamily = "complementary";
            m.sourcePackName = "Comp_Manual.zip";

            final int[] switchCalls = {0};
            AutoPatchCoordinator coord = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                @Override public boolean selectAndReloadShaderPack(String packName) { switchCalls[0]++; return true; }
                @Override public boolean reloadShaderPack() { return true; }
                @Override public void invalidatePackCache() {}
            }, Runnable::run, 0, 1);

            // Player starts on patched pack...
            coord.tick(true, false, true, true, patchedName, 1, true, m, AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            // ...then manually switches back to original Comp_Manual.zip
            for (int t = 0; t < 6; t++) {
                coord.tick(true, false, true, true, "Comp_Manual.zip", 2, true, null, AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            }
            assertEquals(0, switchCalls[0], "Must NEVER hijack player back after manual revert to original pack");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testLiveSelfCheckAndVirtualTestProbe() {
        PatchManifest m = new PatchManifest();
        m.abiVersion = "1.3";
        m.packFamily = "photon";
        m.supportsTerrain = true;
        m.supportsVolumetric = true;
        m.hookedTerrainPbr = true;
        m.hookedVoxelShadows = true;
        m.hookedWaterReflections = true;
        m.hookedVolumetricFog = true;

        BridgeSelfCheck.Report full = BridgeSelfCheck.evaluate(
                "photon_v1.4 + ArcaneLightBridge", m, true, true, true, false,
                1.0f, 10, 1.0f, 1.0f, 4, true, true, new LightBufferLayout.PackResult(1, 1, 2, 2)
        );
        assertTrue(full.allFourVisualSystemsOk(), "All 4 visual subsystems reported OK");
        assertTrue(full.fullFloatPrecision() && full.macroSkipActive() && full.softShadowsActive(), "ABI 1.3 RGBA32F + Macro + Soft active");

        // Volumetric disabled + RGBA16F fallback should flag accurately
        BridgeSelfCheck.Report degraded = BridgeSelfCheck.evaluate(
                "photon_v1.4 + ArcaneLightBridge", m, true, true, true, true,
                1.0f, 10, 1.0f, 0.0f, 4, true, true, LightBufferLayout.PackResult.EMPTY
        );
        assertFalse(degraded.allFourVisualSystemsOk(), "All-4 check false when volumetric scale is 0");
        assertFalse(degraded.volumetricFogOk(), "Volumetric flagged off");
        assertFalse(degraded.fullFloatPrecision(), "RGBA16F fallback flagged");
        assertTrue(degraded.magicLightOk() && degraded.voxelShadowOk() && degraded.waterReflectionOk(), "Other 3 systems still OK");

        // LiveSceneTestProbe zero-GC emission & completion summary
        LiveSceneTestProbe probe = new LiveSceneTestProbe();
        assertFalse(probe.isActive(), "Probe starts inactive");
        LightStagingBuffer st = new LightStagingBuffer();
        probe.collectLights(0, 64, 0, 0.5f, st);
        assertTrue(st.isEmpty(), "Inactive probe emits 0 lights");

        probe.start(0, 64, 0, 0, 0, -1, 20);
        assertTrue(probe.isActive(), "Probe active after start");
        probe.collectLights(0, 64, 0, 0.5f, st);
        assertEquals(1, st.pointCount(), "Active probe emits 1 hero point light");
        assertEquals(1, st.capsuleCount(), "Active probe emits 1 hero capsule beam");

        LiveSceneTestProbe.ProbeSummary summary = null;
        LightBufferLayout.PackResult okPack = new LightBufferLayout.PackResult(1, 1, 2, 2);
        for (int t = 0; t < 20; t++) {
            summary = probe.tickAndObserve(okPack, true);
        }
        assertNotNull(summary, "Probe completes after durationTicks");
        assertTrue(summary.passed() && summary.sawVoxelReady(), "Probe verified live Point+Beam+Voxel delivery");
        assertFalse(probe.isActive(), "Probe auto-deactivates after completion");
    }

    @UnitTest
    public void testTitleScreenAutoPatchSwitchesImmediatelyAndVerifiesOnWorldJoin() throws Exception {
        Path tmp = Files.createTempDirectory("alb_titlescreen_autopatch");
        try {
            Map<String, String> files = new LinkedHashMap<>();
            files.put("shaders/shaders.properties", "profile.HIGH=1\n");
            files.put("shaders/lib/lighting/gbuffersLighting.glsl", """
                    void gbuffersLighting(in vec4 color, inout vec4 albedo, in vec3 screenPos, in vec3 viewPos, in vec3 worldPos, in vec3 newNormal) {
                        vec3 worldNormal = normalize(ToWorld(newNormal * 100000000.0));
                        vec3 finalColor = diffuseAlbedo;
                        albedo.rgb = pow(max(finalColor, vec3(0.0)), vec3(1.0 / 2.2));
                    }
                    """);
            files.put("shaders/programs/composite.glsl", "#ifdef FSH\nvoid main() { gl_FragData[0].rgb = color; }\n#endif\n");
            files.put("shaders/programs/composite1.glsl", "#ifdef FSH\nvoid main() { gl_FragData[0].rgb = color; }\n#endif\n");
            createZipPack(tmp.resolve("Solas-Shader-V3.10.zip"), files);
            Files.writeString(tmp.resolve("Solas-Shader-V3.10.zip.txt"), "BLOOM=true\n");

            final String[] configuredPack = {"Solas-Shader-V3.10.zip"};
            final int[] switchCount = {0};
            final boolean[] selfCheckFired = {false};
            final boolean[] rollbackFired = {false};

            AutoPatchCoordinator coord = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                @Override public boolean selectAndReloadShaderPack(String packName) {
                    configuredPack[0] = packName;
                    switchCount[0]++;
                    return true;
                }
                @Override public boolean reloadShaderPack() { return true; }
                @Override public void invalidatePackCache() {}
                @Override public void onPackReadyForSelfCheck(String pack, PatchManifest m, boolean fresh) {
                    selfCheckFired[0] = fresh && m != null && m.isAbiV13OrNewer();
                }
                @Override public void onAutoRollback(String restored, String failed) { rollbackFired[0] = true; }
            }, Runnable::run, 1, 1);

            // Phase 1: Title Screen (inWorld=false, canOperateOnMenu=true, shadersInUse=false because Iris pipeline is null on TitleScreen!)
            for (int t = 0; t < 6; t++) {
                coord.tick(false, true, true, true, false, true, "", configuredPack[0], 0, false, null,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            }
            String expected = "Solas-Shader-V3.10" + ShaderPackDetector.PATCHED_SUFFIX;
            assertEquals(expected, configuredPack[0], "Auto-patched & switched already on Title Screen");
            assertEquals(1, switchCount[0], "Switched once on Title Screen");
            assertEquals(AutoPatchCoordinator.State.VERIFYING_RELOAD, coord.getState(), "Holds compile verification until entering a world");
            assertFalse(selfCheckFired[0], "Must NOT fire in-world self-check while still on Title Screen");
            assertFalse(rollbackFired[0], "Must NOT falsely rollback on Title Screen where pipeline is null");
            assertTrue(Files.isRegularFile(tmp.resolve(expected + ".txt")), "User .txt preserved on Title Screen");

            // Phase 2: Player enters a world -> Iris compiles pipeline -> VERIFYING_RELOAD completes & fires Self-Check
            PatchManifest manifest = PatchManifest.readFromDirectory(tmp.resolve(expected));
            assertNotNull(manifest, "Patched manifest exists");
            for (int t = 0; t < 3; t++) {
                coord.tick(true, false, false, true, true, true, configuredPack[0], configuredPack[0], 42, true, manifest,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            }
            assertTrue(selfCheckFired[0], "Post-reload self-check fired cleanly after entering world");
            assertFalse(rollbackFired[0], "No rollback on healthy compile");
            assertEquals(AutoPatchCoordinator.State.IDLE, coord.getState(), "Returned to IDLE after verification");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testAutoRecoversDeletedPatchedPackFromStaleIrisConfig() throws Exception {
        Path tmp = Files.createTempDirectory("alb_recover_deleted_pack");
        try {
            Map<String, String> files = new LinkedHashMap<>();
            files.put("shaders/shaders.properties", "profile.HIGH=1\n");
            files.put("shaders/program/d4_deferred_shading.fsh", """
                    void main() {
                        // Specular reflections
                        fragment_color += sky_reflection;
                    }
                    """);
            files.put("shaders/program/gbuffers_all_translucent.fsh", """
                    void main() {
                        // Specular highlight
                        // Blending
                        fragment_color.rgb += spec;
                    }
                    """);
            files.put("shaders/program/c1_blend_layers.fsh", """
                    void main() {
                        fragment_color += fog;
                    }
                    """);
            createZipPack(tmp.resolve("photon_v1.4.zip"), files);

            // Simulate iris.properties pointing to a deleted "photon_v1.4 + ArcaneLightBridge" folder (Iris fell back to vanilla)
            String stalePatched = "photon_v1.4" + ShaderPackDetector.PATCHED_SUFFIX;
            final String[] configuredPack = {stalePatched};
            final int[] switchCount = {0};

            AutoPatchCoordinator coord = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                @Override public boolean selectAndReloadShaderPack(String packName) {
                    configuredPack[0] = packName;
                    switchCount[0]++;
                    return true;
                }
                @Override public boolean reloadShaderPack() { return true; }
                @Override public void invalidatePackCache() {}
            }, Runnable::run, 1, 1);

            for (int t = 0; t < 5; t++) {
                coord.tick(false, true, true, true, false, true, "", configuredPack[0], 0, false, null,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            }

            assertEquals(stalePatched, configuredPack[0], "Re-selected recovered patched pack");
            assertEquals(1, switchCount[0], "Reloaded Iris once after recovering deleted patched folder");
            PatchManifest recovered = PatchManifest.readFromDirectory(tmp.resolve(stalePatched));
            assertNotNull(recovered, "Deleted patched folder was automatically recreated from photon_v1.4.zip");
            assertEquals("2.0", recovered.abiVersion, "Recreated with ABI 2.0");
            assertEquals("photon", recovered.packFamily, "Recreated with photon recipe");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testShaderPipelineBridgeDecoupling() {
        ShaderPipelineBridge prev = IrisOculusBridge.getBridge();
        try {
            IrisOculusBridge.setBridge(new ShaderPipelineBridge() {
                @Override public String bridgeName() { return "Synthetic Aperture Vulkan Bridge"; }
                @Override public boolean isAvailable() { return true; }
                @Override public boolean isShaderPackInUse() { return true; }
                @Override public boolean isRenderingShadowPass() { return false; }
                @Override public String getActiveShaderPackName() { return "Bliss_Aperture_Test"; }
                @Override public int getPipelineIdentity() { return 777; }
                @Override public boolean reloadShaderPack() { return true; }
            });
            assertEquals("Synthetic Aperture Vulkan Bridge", IrisOculusBridge.getBridgeName(), "Custom bridge name");
            assertTrue(IrisOculusBridge.isShaderPackInUse(), "Custom bridge active");
            assertEquals("Bliss_Aperture_Test", IrisOculusBridge.getActiveShaderPackName(), "Custom bridge pack name");
            assertEquals(777, IrisOculusBridge.getPipelineIdentity(), "Custom bridge pipeline identity");
        } finally {
            IrisOculusBridge.setBridge(prev);
        }
    }

    @UnitTest
    public void testLiveSceneTestProbeEmitsExactCoreRadiusAndVioletRgb() {
        // Audit H-4: Verify LiveSceneTestProbe does not swap coreRadius with (r, g, b)
        LiveSceneTestProbe probe = new LiveSceneTestProbe();
        probe.start(10.0, 64.0, -5.0, 0.0, 0.0, -1.0, 40);
        // Advance 12 ticks so fade-in (10 ticks) is complete (fade == 1.0)
        for (int i = 0; i < 12; i++) {
            probe.tickAndObserve(LightBufferLayout.PackResult.EMPTY, true);
        }
        final float[] captured = new float[5]; // radius, coreRadius, r, g, b
        final boolean[] sawCap = {false};
        probe.collectLights(10.0, 64.0, -5.0, 0.0f, new com.frierenflight.arcanelight.api.LightCollectorSink() {
            @Override
            public void addPoint(com.frierenflight.arcanelight.api.PointLightDesc light) {}

            @Override
            public void addCapsule(com.frierenflight.arcanelight.api.CapsuleLightDesc light) {
                sawCap[0] = true;
                captured[0] = light.radius();
                captured[1] = light.coreRadius();
                captured[2] = light.r();
                captured[3] = light.g();
                captured[4] = light.b();
            }

            @Override
            public void addCapsule(
                    double sx, double sy, double sz, double ex, double ey, double ez,
                    float radius, float coreRadius, float r, float g, float b, float intensity,
                    boolean voidDarkCore, boolean castShadow, float volumetricWeight, double priorityScore
            ) {
                sawCap[0] = true;
                captured[0] = radius;
                captured[1] = coreRadius;
                captured[2] = r;
                captured[3] = g;
                captured[4] = b;
            }
        });
        assertTrue(sawCap[0], "Probe emitted capsule beam");
        assertEquals(18.0, captured[0], 1e-4, "Capsule radius == 18.0");
        assertEquals(0.24, captured[1], 1e-4, "Capsule coreRadius == 0.24 (not swapped with RGB)");
        assertEquals(0.62, captured[2], 1e-4, "Capsule R == 0.62");
        assertEquals(0.34, captured[3], 1e-4, "Capsule G == 0.34");
        assertEquals(1.00, captured[4], 1e-4, "Capsule B == 1.00");
    }

    @UnitTest
    public void testAtomicStagingReplacesOutputAndDeletesStaleFilesOnRepatch() throws Exception {
        // Audits H-8 & M-6: Atomic staging replaces outputDir cleanly and removes stale files from older versions
        Path tmp = Files.createTempDirectory("alb_atomic_staging_test");
        try {
            Path src = tmp.resolve("Comp_Src");
            Files.createDirectories(src.resolve("shaders/lib/lighting"));
            Files.writeString(src.resolve("shaders/shaders.properties"), "profile.HIGH=1\n");
            Files.writeString(src.resolve("shaders/lib/lighting/mainLighting.glsl"), """
                    void DoLighting(inout vec4 color, vec3 playerPos, vec3 normalM, float smoothnessG) {
                        vec3 finalDiffuse = vec3(1.0);
                        vec3 lightHighlight = vec3(0.0);
                        color.rgb *= finalDiffuse;
                        color.rgb += lightHighlight;
                    }
                    """);

            Path outDir = tmp.resolve("Comp_Src" + ShaderPackDetector.PATCHED_SUFFIX);
            PatchRecipe recipe = PatchRecipe.loadBuiltin("complementary");
            AnchorPatchEngine.PatchReport rep1 = AnchorPatchEngine.patch(
                    src, outDir, recipe, AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, false
            );
            assertTrue(rep1.success(), "Initial patch succeeded");
            assertFalse(AnchorPatchEngine.isPatchInProgress(), "isPatchInProgress cleared after patch");

            // Plant stale leftover file from a previous shaderpack version
            Path staleFile = outDir.resolve("shaders/stale_leftover_from_old_version.glsl");
            Files.writeString(staleFile, "// obsolete shader file\n");
            assertTrue(Files.isRegularFile(staleFile), "Stale file planted before re-patch");

            AnchorPatchEngine.PatchReport rep2 = AnchorPatchEngine.patch(
                    src, outDir, recipe, AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, false
            );
            assertTrue(rep2.success(), "Re-patch succeeded");
            assertFalse(AnchorPatchEngine.isPatchInProgress(), "isPatchInProgress cleared after re-patch");
            assertFalse(Files.exists(staleFile), "Atomic staging must delete stale leftover files on re-patch");
            assertTrue(Files.isRegularFile(outDir.resolve("alb_manifest.json")), "Manifest present after atomic swap");
            assertTrue(Files.isRegularFile(outDir.resolve("shaders/lib/lighting/mainLighting.glsl")), "Patched shader intact");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testAutoPatchCoordinatorAbortsVerifyAndAsyncOnManualSwitchOrDisable() throws Exception {
        // Audit H-9: Player disabling shaders (K) or switching packs during VERIFYING_RELOAD or PATCHING_ASYNC
        // must abort cleanly with ZERO false rollback, ZERO hijack, and ZERO false session ban.
        Path tmp = Files.createTempDirectory("alb_h9_abort_test");
        try {
            Map<String, String> files = new LinkedHashMap<>();
            files.put("shaders/shaders.properties", "a=1\n");
            files.put("shaders/lib/lighting/mainLighting.glsl", """
                    void DoLighting(inout vec4 color, vec3 playerPos, vec3 normalM, float smoothnessG) {
                        color.rgb *= finalDiffuse;
                        color.rgb += lightHighlight;
                    }
                    """);
            files.put("shaders/program/gbuffers_water.glsl", """
                    void main() {
                        color.rgb = mix(color.rgb, reflection.rgb, fresnelM);
                    }
                    """);
            files.put("shaders/program/composite1.glsl", "void main() { gl_FragData[0] = vec4(color, 1.0); }\n");
            createZipPack(tmp.resolve("Comp_H9.zip"), files);

            // Subtest A: Disable shaders (K) mid-VERIFYING_RELOAD -> abort cleanly, no rollback
            {
                final String[] configured = {"Comp_H9.zip"};
                final int[] switchCalls = {0};
                final boolean[] rollbackFired = {false};

                AutoPatchCoordinator coord = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                    @Override public boolean selectAndReloadShaderPack(String packName) {
                        configured[0] = packName;
                        switchCalls[0]++;
                        return true;
                    }
                    @Override public boolean reloadShaderPack() { return true; }
                    @Override public void invalidatePackCache() {}
                    @Override public void onAutoRollback(String restored, String failed) { rollbackFired[0] = true; }
                }, Runnable::run, 0, 3);

                // Tick until entering VERIFYING_RELOAD
                for (int t = 0; t < 4 && coord.getState() != AutoPatchCoordinator.State.VERIFYING_RELOAD; t++) {
                    coord.tick(true, false, false, true, true, true, configured[0], configured[0], 10, true, null,
                            AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
                }
                assertEquals(AutoPatchCoordinator.State.VERIFYING_RELOAD, coord.getState(), "Entered VERIFYING_RELOAD");
                assertEquals(1, switchCalls[0], "Switched to patched pack once");

                // Player presses K (disables shaders) during verify countdown
                for (int t = 0; t < 5; t++) {
                    coord.tick(true, false, false, true, false, false, "", configured[0], 0, false, null,
                            AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
                }
                assertEquals(AutoPatchCoordinator.State.IDLE, coord.getState(), "Aborted VERIFYING_RELOAD to IDLE on disable");
                assertFalse(rollbackFired[0], "No false rollback when player disables shaders");
                assertEquals(1, switchCalls[0], "Did not re-enable/hijack shaders after player pressed K");
            }

            // Subtest B: Switch to another pack mid-VERIFYING_RELOAD -> abort cleanly, keep player's choice
            {
                final String[] configured = {"Comp_H9.zip"};
                final int[] switchCalls = {0};
                final boolean[] rollbackFired = {false};

                AutoPatchCoordinator coord = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                    @Override public boolean selectAndReloadShaderPack(String packName) {
                        configured[0] = packName;
                        switchCalls[0]++;
                        return true;
                    }
                    @Override public boolean reloadShaderPack() { return true; }
                    @Override public void invalidatePackCache() {}
                    @Override public void onAutoRollback(String restored, String failed) { rollbackFired[0] = true; }
                }, Runnable::run, 0, 3);

                for (int t = 0; t < 4 && coord.getState() != AutoPatchCoordinator.State.VERIFYING_RELOAD; t++) {
                    coord.tick(true, false, false, true, true, true, configured[0], configured[0], 20, true, null,
                            AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
                }
                assertEquals(AutoPatchCoordinator.State.VERIFYING_RELOAD, coord.getState(), "Entered VERIFYING_RELOAD (B)");

                // Player switches to DifferentPack.zip during verify countdown
                configured[0] = "DifferentPack.zip";
                for (int t = 0; t < 5; t++) {
                    coord.tick(true, false, false, true, true, true, configured[0], configured[0], 21, true, null,
                            AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
                }
                assertEquals(AutoPatchCoordinator.State.IDLE, coord.getState(), "Aborted VERIFYING_RELOAD on manual pack switch");
                assertFalse(rollbackFired[0], "No false rollback on manual switch");
                assertEquals("DifferentPack.zip", configured[0], "Player's manually selected pack preserved");
            }

            // Subtest C: Switch away mid-PATCHING_ASYNC -> do NOT hijack player's new pack when async finishes
            {
                final java.util.ArrayDeque<Runnable> queue = new java.util.ArrayDeque<>();
                final String[] configured = {"Comp_H9.zip"};
                final int[] switchCalls = {0};

                // Remove pre-existing patched dir so it runs async patch instead of fast-cache
                deleteTree(tmp.resolve("Comp_H9" + ShaderPackDetector.PATCHED_SUFFIX));

                AutoPatchCoordinator coord = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                    @Override public boolean selectAndReloadShaderPack(String packName) {
                        configured[0] = packName;
                        switchCalls[0]++;
                        return true;
                    }
                    @Override public boolean reloadShaderPack() { return true; }
                    @Override public void invalidatePackCache() {}
                }, queue::add, 0, 2);

                // Trigger async patch (or async precheck -> patch)
                for (int t = 0; t < 3 && coord.getState() != AutoPatchCoordinator.State.PATCHING_ASYNC; t++) {
                    coord.tick(true, false, false, true, true, true, configured[0], configured[0], 30, true, null,
                            AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
                    // Drain any pre-patch async task if coordinator uses one, stopping once PATCHING_ASYNC starts
                    while (!queue.isEmpty() && coord.getState() != AutoPatchCoordinator.State.PATCHING_ASYNC) {
                        queue.poll().run();
                    }
                }
                assertEquals(AutoPatchCoordinator.State.PATCHING_ASYNC, coord.getState(), "Entered PATCHING_ASYNC");

                // Player switches away to AnotherPack.zip BEFORE async patch finishes
                configured[0] = "AnotherPack.zip";
                while (!queue.isEmpty()) {
                    queue.poll().run();
                }
                coord.tick(true, false, false, true, true, true, configured[0], configured[0], 31, true, null,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);

                assertEquals(0, switchCalls[0], "Must NOT hijack player's new pack when async patch completes");
                assertEquals("AnotherPack.zip", configured[0], "Active pack stays on AnotherPack.zip");
                assertEquals(AutoPatchCoordinator.State.IDLE, coord.getState(), "Returned cleanly to IDLE");
            }
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testOptionalInjectRuleWithRequiresRuleSkippedWhenIncludeFails() throws Exception {
        // Audit H-12: Optional *_inject with requiresRule must be skipped when its *_include rule fails
        Path tmp = Files.createTempDirectory("alb_h12_requires_rule");
        try {
            Path src = tmp.resolve("SynthPack");
            Files.createDirectories(src.resolve("shaders"));
            Files.writeString(src.resolve("shaders/shaders.properties"), "a=1\n");
            Files.writeString(src.resolve("shaders/composite.fsh"), """
                    void main_renamed() {
                        gl_FragData[0] = vec4(1.0);
                    }
                    """);

            PatchRecipe recipe = PatchRecipe.fromJson("""
                    {
                      "packFamily": "synth",
                      "displayName": "Synth",
                      "uploadStage": "AFTER_SKY",
                      "includesToCopy": ["alb_binding_gl.glsl"],
                      "rules": [
                        {
                          "id": "opt_vol_include",
                          "targetFiles": ["shaders/composite.fsh"],
                          "optional": true,
                          "guardMarker": "ALB_OPT_INC",
                          "anchors": [{ "type": "REGEX", "pattern": "void\\\\s+main\\\\s*\\\\(\\\\)", "position": "BEFORE" }],
                          "snippet": "// ALB_OPT_INC\\n#include \\"/lib/arcanelight/alb_binding_gl.glsl\\"\\n"
                        },
                        {
                          "id": "opt_vol_inject",
                          "requiresRule": "opt_vol_include",
                          "targetFiles": ["shaders/composite.fsh"],
                          "optional": true,
                          "guardMarker": "ALB_OPT_INJ",
                          "anchors": [{ "type": "LITERAL", "pattern": "gl_FragData[0] = vec4(1.0);", "position": "BEFORE" }],
                          "snippet": "// ALB_OPT_INJ\\n// calls albEvaluateVolumetricScatter()\\n"
                        }
                      ]
                    }
                    """);

            Path outDir = tmp.resolve("Out");
            AnchorPatchEngine.PatchReport rep = AnchorPatchEngine.patch(
                    src, outDir, recipe, AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, false
            );
            assertTrue(rep.success(), "Optional rules failing cleanly still succeeds");
            String patched = Files.readString(outDir.resolve("shaders/composite.fsh"));
            assertFalse(patched.contains("ALB_OPT_INC"), "Include anchor did not match");
            assertFalse(patched.contains("ALB_OPT_INJ"), "Dependent inject rule must be skipped when requiresRule failed");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testBraceBlockEndHandlesPreprocessorBranchBraces() throws Exception {
        // Audit H-13: findBraceBlockSpan handles unbalanced '{' across mutually exclusive #ifdef / #else / #endif
        Path tmp = Files.createTempDirectory("alb_h13_preproc_braces");
        try {
            Path src = tmp.resolve("PreprocPack");
            Files.createDirectories(src.resolve("shaders"));
            Files.writeString(src.resolve("shaders/shaders.properties"), "a=1\n");
            Files.writeString(src.resolve("shaders/lighting.glsl"), """
                    void DoLighting(inout vec4 color) {
                    #ifdef A
                        if (x) {
                    #else
                        if (y) {
                    #endif
                            color.rgb *= 1.0;
                        }
                    }
                    void NextFunction() {
                        color.rgb = vec3(0.0);
                    }
                    """);

            PatchRecipe recipe = PatchRecipe.fromJson("""
                    {
                      "packFamily": "preproc",
                      "displayName": "Preproc",
                      "uploadStage": "AFTER_SKY",
                      "includesToCopy": [],
                      "rules": [
                        {
                          "id": "brace_end_inject",
                          "targetFiles": ["shaders/lighting.glsl"],
                          "optional": false,
                          "guardMarker": "ALB_PREPROC_OK",
                          "anchors": [{ "type": "BRACE_BLOCK_END", "pattern": "void\\\\s+DoLighting\\\\s*\\\\(", "position": "BEFORE" }],
                          "snippet": "    // ALB_PREPROC_OK\\n"
                        }
                      ]
                    }
                    """);

            Path outDir = tmp.resolve("Out");
            AnchorPatchEngine.PatchReport rep = AnchorPatchEngine.patch(
                    src, outDir, recipe, AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, false
            );
            assertTrue(rep.success(), "BRACE_BLOCK_END must succeed despite #ifdef/#else duplicate open braces: " + rep.summaryError());
            String patched = Files.readString(outDir.resolve("shaders/lighting.glsl"));
            int injIdx = patched.indexOf("ALB_PREPROC_OK");
            int nextFnIdx = patched.indexOf("void NextFunction()");
            assertTrue(injIdx > 0 && injIdx < nextFnIdx,
                    "Snippet must be injected inside DoLighting before NextFunction()");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testZipWithMacOsxBackslashesAndDoubleDotFilenamePatchesCleanly() throws Exception {
        // Audits H-14 & L-7: ZIP with __MACOSX/, backslash separators, normal '..' filename, and real zip-slip '..' segment
        Path tmp = Files.createTempDirectory("alb_h14_macos_zip");
        try {
            Map<String, String> entries = new LinkedHashMap<>();
            // Put __MACOSX first to stress stripPrefix detection
            entries.put("__MACOSX/MyComp/shaders/shaders.properties", "junk=1\n");
            entries.put("__MACOSX/MyComp/shaders/lib/lighting/._mainLighting.glsl", "appledouble-junk\n");
            entries.put("MyComp\\shaders\\shaders.properties", "profile.HIGH=1\n");
            entries.put("MyComp\\shaders\\lib\\lighting\\mainLighting.glsl", """
                    void DoLighting(inout vec4 color, vec3 playerPos, vec3 normalM, float smoothnessG) {
                        vec3 finalDiffuse = vec3(1.0);
                        vec3 lightHighlight = vec3(0.0);
                        color.rgb *= finalDiffuse;
                        color.rgb += lightHighlight;
                    }
                    """);
            entries.put("MyComp/shaders/lib/note..v2.glsl", "// legitimate filename containing double-dot\n");
            entries.put("MyComp/shaders/../../evil_escape.txt", "blocked\n");

            Path zip = createZipPack(tmp.resolve("MyComp_Mac.zip"), entries);
            Path outDir = tmp.resolve("MyComp_Mac" + ShaderPackDetector.PATCHED_SUFFIX);
            PatchRecipe recipe = PatchRecipe.loadBuiltin("complementary");
            AnchorPatchEngine.PatchReport rep = AnchorPatchEngine.patch(
                    zip, outDir, recipe, AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, false
            );
            assertTrue(rep.success(), "macOS + backslash ZIP must patch cleanly: " + rep.summaryError());
            assertFalse(Files.exists(outDir.resolve("__MACOSX")), "No __MACOSX directory copied");
            assertFalse(Files.exists(outDir.resolve("shaders/lib/lighting/._mainLighting.glsl")), "No AppleDouble ._ file copied");
            assertTrue(Files.isRegularFile(outDir.resolve("shaders/lib/note..v2.glsl")),
                    "Legitimate filename containing '..' inside segment must be preserved");
            assertFalse(Files.exists(tmp.resolve("evil_escape.txt")), "Path traversal '..' segment blocked");
            String mainLit = Files.readString(outDir.resolve("shaders/lib/lighting/mainLighting.glsl"));
            assertTrue(mainLit.contains("ALB_COMP_FORWARD_PBR_V1"), "Backslash-separated mainLighting.glsl patched");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testCountActiveFragmentSamplersMultiDeclaratorAndIncludes() throws Exception {
        // Audit M-4: Multi-declarators (sampler2D a, b;), layout qualifiers, and #included samplers
        String multiSrc = """
                uniform sampler2D a, b, c;
                layout(binding = 0) uniform sampler2D d;
                uniform sampler3D e, f;
                """;
        assertEquals(6, AnchorPatchEngine.countActiveFragmentSamplers(multiSrc),
                "Multi-declarator & layout-qualified samplers counted accurately");

        Path tmp = Files.createTempDirectory("alb_m4_include_samplers");
        try {
            Path src = tmp.resolve("Bliss_IncSamplers");
            Files.createDirectories(src.resolve("shaders/dimensions"));
            Files.createDirectories(src.resolve("shaders/lib"));
            Files.writeString(src.resolve("shaders/lib/extra_samplers.glsl"),
                    "uniform sampler2D extA, extB, extC, extD;\n");
            StringBuilder comp1 = new StringBuilder("#version 120\n#include \"/lib/extra_samplers.glsl\"\n");
            for (int i = 0; i < 12; i++) {
                comp1.append("uniform sampler2D local").append(i).append(";\n");
            }
            comp1.append("void main() {\n    gl_FragData[0].rgb = (Indirect_lighting + Direct_lighting) * albedo;\n}\n");
            Files.writeString(src.resolve("shaders/dimensions/composite1.fsh"), comp1.toString());

            PatchRecipe recipe = PatchRecipe.loadBuiltin("bliss");
            AnchorPatchEngine.PatchReport rep = AnchorPatchEngine.patch(
                    src, tmp.resolve("DryOut"), recipe, AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, true
            );
            assertTrue(rep.success(), "Dry-run patch succeeded");
            int audited = rep.samplerAudit().getOrDefault("shaders/dimensions/composite1.fsh", 0);
            assertEquals(18, audited, "12 local + 4 #included + 2 ALB samplers == 18");
            assertTrue(rep.warnings().stream().anyMatch(w -> w.contains("16 GL 3.3/macOS limit")),
                    "Sampler audit warns when local + #included + ALB > 16");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testApplyAnchorsSkipsCommentedOutCode() throws Exception {
        // Audit M-5: Commented-out code matching an anchor regex must be skipped
        Path tmp = Files.createTempDirectory("alb_m5_comments");
        try {
            Path src = tmp.resolve("Comp_Commented");
            Files.createDirectories(src.resolve("shaders/lib/lighting"));
            Files.writeString(src.resolve("shaders/shaders.properties"), "a=1\n");
            Files.writeString(src.resolve("shaders/lib/lighting/mainLighting.glsl"), """
                    void DoLighting(inout vec4 color, vec3 playerPos, vec3 normalM, float smoothnessG) {
                        // color.rgb *= finalDiffuse;
                        /* color.rgb *= finalDiffuse; */
                        vec3 finalDiffuse = vec3(1.0);
                        color.rgb *= finalDiffuse;
                        color.rgb += lightHighlight;
                    }
                    """);

            Path outDir = tmp.resolve("Out");
            PatchRecipe recipe = PatchRecipe.loadBuiltin("complementary");
            AnchorPatchEngine.PatchReport rep = AnchorPatchEngine.patch(
                    src, outDir, recipe, AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, false
            );
            assertTrue(rep.success(), "Patch succeeded");
            String patched = Files.readString(outDir.resolve("shaders/lib/lighting/mainLighting.glsl"));
            int saveIdx = patched.indexOf("ALB_COMP_SAVE_ALBEDO_V1");
            int realDefIdx = patched.indexOf("vec3 finalDiffuse = vec3(1.0);");
            assertTrue(saveIdx > realDefIdx,
                    "Save-albedo anchor must skip commented-out 'color.rgb *= finalDiffuse;' and inject before real line");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testBridgeSelfCheckZeroGlobalStrengthMarksAllFourFalse() {
        // Audit M-7: When globalStrength == 0 (or ENABLED == false), ALL 4 subsystems must report false
        PatchManifest m = new PatchManifest();
        m.abiVersion = "1.3";
        m.packFamily = "photon";
        m.supportsTerrain = true;
        m.supportsVolumetric = true;
        m.hookedTerrainPbr = true;
        m.hookedVoxelShadows = true;
        m.hookedWaterReflections = true;
        m.hookedVolumetricFog = true;

        BridgeSelfCheck.Report off = BridgeSelfCheck.evaluate(
                "photon_v1.4 + ArcaneLightBridge", m, true, true, true, false,
                0.0f, 10, 1.0f, 1.0f, 4, true, true, LightBufferLayout.PackResult.EMPTY
        );
        assertFalse(off.magicLightOk(), "magicLightOk false when globalStrength == 0");
        assertFalse(off.voxelShadowOk(), "voxelShadowOk false when globalStrength == 0");
        assertFalse(off.waterReflectionOk(), "waterReflectionOk false when globalStrength == 0");
        assertFalse(off.volumetricFogOk(), "volumetricFogOk false when globalStrength == 0");
        assertFalse(off.allFourVisualSystemsOk(), "allFourVisualSystemsOk false when globalStrength == 0");
    }

    @UnitTest
    public void testAutoPatchCoordinatorTextureSyntaxCacheInvalidationAndNoUpgradeLoop() throws Exception {
        // Audit M-10: Fast-cache invalidates when textureSyntax changes; auto-upgrade doesn't loop on unknown source
        Path tmp = Files.createTempDirectory("alb_m10_cache_upgrade");
        try {
            // Part A: textureSyntax change invalidates fast-cache
            Map<String, String> bslFiles = new LinkedHashMap<>();
            bslFiles.put("shaders/shaders.properties", "profile.HIGH=1\n");
            bslFiles.put("shaders/lib/lighting/forwardLighting.glsl", """
                    void GetLighting(inout vec3 albedo, out vec3 shadow, vec3 viewPos, vec3 worldPos, vec3 normal) {
                        albedo *= max(sceneLighting, vec3(0.0));
                        albedo *= vanillaDiffuse;
                    }
                    """);
            Path bslZip = createZipPack(tmp.resolve("BSL_Syntax.zip"), bslFiles);
            String patchedName = "BSL_Syntax" + ShaderPackDetector.PATCHED_SUFFIX;
            Path patchedDir = tmp.resolve(patchedName);
            PatchRecipe bslRecipe = PatchRecipe.loadBuiltin("bsl");
            assertTrue(AnchorPatchEngine.patch(bslZip, patchedDir, bslRecipe,
                    AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, false).success(), "Pre-patched with CUSTOM_TEXTURE");
            assertEquals("CUSTOM_TEXTURE", PatchManifest.readFromDirectory(patchedDir).textureSyntax, "Old syntax CUSTOM_TEXTURE");

            final String[] activePack = {"BSL_Syntax.zip"};
            final int[] switchCalls = {0};
            AutoPatchCoordinator coord = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                @Override public boolean selectAndReloadShaderPack(String packName) {
                    activePack[0] = packName;
                    switchCalls[0]++;
                    return true;
                }
                @Override public boolean reloadShaderPack() { return true; }
                @Override public void invalidatePackCache() {}
            }, Runnable::run, 0, 1);

            for (int t = 0; t < 8; t++) {
                PatchManifest m = Files.isDirectory(tmp.resolve(activePack[0]))
                        ? PatchManifest.readFromDirectory(tmp.resolve(activePack[0])) : null;
                coord.tick(true, false, true, true, activePack[0], 100 + switchCalls[0], true, m,
                        AnchorPatchEngine.TextureSyntax.TEXTURE_STAGE, null);
            }
            assertEquals(patchedName, activePack[0], "Switched to re-patched pack");
            PatchManifest refreshed = PatchManifest.readFromDirectory(patchedDir);
            assertNotNull(refreshed, "Refreshed manifest present");
            assertEquals("TEXTURE_STAGE", refreshed.textureSyntax,
                    "Fast-cache must invalidate and re-patch when textureSyntax changes");

            // Part B: Auto-upgrade with unrecognized source ZIP must not loop infinitely
            createZipPack(tmp.resolve("UnknownSrc.zip"), Map.of("shaders/unknown.fsh", "void main(){}\n"));
            String oldPatched = "UnknownSrc" + ShaderPackDetector.PATCHED_SUFFIX;
            Path oldDir = tmp.resolve(oldPatched);
            Files.createDirectories(oldDir);
            PatchManifest oldM = new PatchManifest();
            oldM.abiVersion = "1.2";
            oldM.packFamily = "unknown";
            oldM.sourcePackName = "UnknownSrc.zip";
            oldM.writeToDirectory(oldDir);

            final int[] reloadCalls = {0};
            AutoPatchCoordinator coordB = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                @Override public boolean selectAndReloadShaderPack(String packName) { return false; }
                @Override public boolean reloadShaderPack() { reloadCalls[0]++; return true; }
                @Override public void invalidatePackCache() {}
            }, Runnable::run, 2, 1);

            int settlingCount = 0;
            for (int t = 0; t < 40; t++) {
                coordB.tick(true, false, true, true, oldPatched, 500, true, oldM,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
                if (coordB.getState() == AutoPatchCoordinator.State.SETTLING) {
                    settlingCount++;
                }
            }
            assertEquals(0, reloadCalls[0], "Never reloads unrecognized upgrade pack");
            assertTrue(settlingCount <= 3, "Must stop retrying after first unrecognized detect (settlingCount=" + settlingCount + ")");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testActivePackDetectorSupportsNestedZipManifestAndMiniJsonStrictRfc8259() throws Exception {
        // Audit L-7: ActivePackDetector supports nested */alb_manifest.json inside native .zip shaderpacks
        Path tmp = Files.createTempDirectory("alb_l7_l9_test");
        try {
            PatchManifest nativeManifest = new PatchManifest();
            nativeManifest.packFamily = "custom_native";
            nativeManifest.abiVersion = "1.3";
            nativeManifest.uploadStage = "AFTER_SKY";
            createZipPack(tmp.resolve("NativeNested.zip"), Map.of(
                    "NativeNested-main/alb_manifest.json", nativeManifest.toJson(),
                    "NativeNested-main/shaders/shaders.properties", "a=1\n"
            ));

            ActivePackDetector det = new ActivePackDetector(tmp);
            det.refreshIfChanged(true, "NativeNested.zip", 707);
            assertTrue(det.isPatchedPackActive(), "Nested */alb_manifest.json inside native .zip must be detected");
            assertEquals("custom_native", det.getActiveManifest().packFamily, "Parsed nested manifest family");
        } finally {
            deleteTree(tmp);
        }

        // Audit L-9: MiniJson enforces strict RFC 8259 numbers and recursion depth guard
        String[] badJsonNumbers = {
                "{\"packFamily\":\"x\",\"samplerAudit\":{\"a\":01}}",
                "{\"packFamily\":\"x\",\"samplerAudit\":{\"a\":-}}",
                "{\"packFamily\":\"x\",\"samplerAudit\":{\"a\":1.}}",
                "{\"packFamily\":\"x\",\"samplerAudit\":{\"a\":1e}}",
                "{\"packFamily\":\"x\",\"samplerAudit\":{\"a\":1e+}}"
        };
        for (String bad : badJsonNumbers) {
            boolean threw = false;
            try {
                PatchManifest.fromJson(bad);
            } catch (IllegalArgumentException ex) {
                threw = true;
            }
            assertTrue(threw, "MiniJson must reject malformed RFC 8259 number: " + bad);
        }

        // Valid RFC 8259 numbers must still parse cleanly
        PatchManifest validNum = PatchManifest.fromJson(
                "{\"packFamily\":\"ok\",\"samplerAudit\":{\"z\":0,\"nz\":-0,\"i\":12,\"f\":0.5,\"e\":1e2}}"
        );
        assertNotNull(validNum, "Valid RFC 8259 JSON numbers parse cleanly");
        assertEquals(12, validNum.samplerAudit.get("i").intValue(), "Valid integer parsed");

        // Deeply nested JSON (> 128 levels) must fail cleanly with IllegalArgumentException (no StackOverflowError)
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 160; i++) deep.append("{\"a\":");
        deep.append("1");
        for (int i = 0; i < 160; i++) deep.append('}');
        boolean threwDepth = false;
        try {
            PatchManifest.fromJson(deep.toString());
        } catch (IllegalArgumentException ex) {
            threwDepth = true;
        }
        assertTrue(threwDepth, "MiniJson must reject excessive nesting depth with IllegalArgumentException");
    }

    public static final class FakeIrisConfig {
        public String packName;
        public boolean enabled;
        public String savedPackName;
        public boolean savedEnabled;
        public int saveCount = 0;

        public FakeIrisConfig(String packName, boolean enabled) {
            this.packName = packName;
            this.enabled = enabled;
            this.savedPackName = packName;
            this.savedEnabled = enabled;
        }

        public java.util.Optional<String> getShaderPackName() {
            return java.util.Optional.ofNullable(packName);
        }

        public boolean areShadersEnabled() {
            return enabled;
        }

        public void setShaderPackName(String name) {
            this.packName = name;
        }

        public void setShadersEnabled(boolean en) {
            this.enabled = en;
        }

        public void save() {
            this.savedPackName = this.packName;
            this.savedEnabled = this.enabled;
            this.saveCount++;
        }
    }

    public static final class FakeIrisCore {
        public static FakeIrisConfig activeConfig;

        public static FakeIrisConfig getIrisConfig() {
            return activeConfig;
        }

        public static void reload() {
            throw new IllegalStateException("Simulated Iris reload() failure");
        }
    }

    @UnitTest
    public void testIrisOculusBridgeRollbackOnReloadFailure() throws Exception {
        // Audit M-11: selectAndReloadShaderPack() must restore previous pack name & enabled flag if reload() throws,
        // and onClientTick() must NOT bump fallbackEpoch every 20 ticks when getPipelineManager is unavailable.
        FakeIrisCore.activeConfig = new FakeIrisConfig("OriginalPack.zip", false);

        Class<?> bridgeCls = Class.forName(IrisOculusBridge.class.getName() + "$IrisOculusReflectionBridge");
        var ctor = bridgeCls.getDeclaredConstructor();
        ctor.setAccessible(true);
        ShaderPipelineBridge bridge = (ShaderPipelineBridge) ctor.newInstance();

        var fApiPresent = bridgeCls.getDeclaredField("apiPresent");
        fApiPresent.setAccessible(true);
        fApiPresent.setBoolean(bridge, true);

        var fCoreResolved = bridgeCls.getDeclaredField("coreResolved");
        fCoreResolved.setAccessible(true);
        fCoreResolved.setBoolean(bridge, true);

        var fGetCfg = bridgeCls.getDeclaredField("getIrisConfigMethod");
        fGetCfg.setAccessible(true);
        fGetCfg.set(bridge, FakeIrisCore.class.getMethod("getIrisConfig"));

        var fReload = bridgeCls.getDeclaredField("reloadMethod");
        fReload.setAccessible(true);
        fReload.set(bridge, FakeIrisCore.class.getMethod("reload"));

        var fEpoch = bridgeCls.getDeclaredField("fallbackEpoch");
        fEpoch.setAccessible(true);
        int epochBefore = fEpoch.getInt(bridge);

        boolean ok = bridge.selectAndReloadShaderPack("BrokenPack + ArcaneLightBridge");
        assertFalse(ok, "selectAndReloadShaderPack returns false when reload() throws");
        assertEquals("OriginalPack.zip", FakeIrisCore.activeConfig.savedPackName,
                "Previous shader pack name restored & saved to disk after reload() failure");
        assertFalse(FakeIrisCore.activeConfig.savedEnabled,
                "Previous shadersEnabled flag restored & saved to disk after reload() failure");
        assertEquals(2, FakeIrisCore.activeConfig.saveCount,
                "Config saved once before reload and once during rollback");

        // Verify onClientTick() does not spam fallbackEpoch increments
        for (int t = 0; t < 60; t++) {
            bridge.onClientTick();
        }
        assertEquals(epochBefore, fEpoch.getInt(bridge),
                "onClientTick() must not periodically bump fallbackEpoch when getPipelineManager is null");
    }

    @UnitTest
    public void testAutoPatchCoordinatorUpgradesAbiV13PackToV20AndSelfCheckTracksXzGrid() throws Exception {
        Path tmp = Files.createTempDirectory("alb_v20_upgrade_test");
        try {
            Map<String, String> files = new LinkedHashMap<>();
            files.put("shaders/shaders.properties", "a=1\n");
            files.put("shaders/lib/lighting/mainLighting.glsl", """
                    void DoLighting(inout vec4 color, vec3 playerPos, vec3 normalM, float smoothnessG) {
                        color.rgb *= finalDiffuse;
                        color.rgb += lightHighlight;
                    }
                    """);
            files.put("shaders/program/gbuffers_water.glsl", """
                    void main() {
                        color.rgb = mix(color.rgb, reflection.rgb, fresnelM);
                    }
                    """);
            files.put("shaders/program/composite1.glsl", "void main() { gl_FragData[0] = vec4(color, 1.0); }\n");
            Path srcZip = createZipPack(tmp.resolve("CompV13.zip"), files);
            String patchedName = "CompV13" + ShaderPackDetector.PATCHED_SUFFIX;
            Path patchedDir = tmp.resolve(patchedName);

            // Create a valid patched pack and downgrade its manifest to ABI 1.3
            PatchRecipe recipe = PatchRecipe.loadBuiltin("complementary");
            assertTrue(AnchorPatchEngine.patch(srcZip, patchedDir, recipe,
                    AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, false).success(), "Initial patch ok");
            PatchManifest v13 = PatchManifest.readFromDirectory(patchedDir);
            v13.abiVersion = "1.3";
            v13.bridgeVersion = "1.0.0";
            v13.writeToDirectory(patchedDir);
            assertFalse(v13.isAbiV20OrNewer(), "Downgraded manifest is ABI 1.3 (< 2.0)");

            // Verify BridgeSelfCheck reports xzGridActive=false for ABI 1.3
            BridgeSelfCheck.Report rep13 = BridgeSelfCheck.evaluate(
                    patchedName, v13, true, true, true, false,
                    1.0f, 10, 1.0f, 1.0f, 4, true, true, true,
                    new LightBufferLayout.PackResult(2, 1, 2, 1, 1, 1)
            );
            assertFalse(rep13.xzGridActive(), "ABI 1.3 must NOT report xzGridActive");

            // Auto-upgrade from ABI 1.3 -> ABI 2.0
            final int[] reloads = {0};
            AutoPatchCoordinator coord = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                @Override public boolean selectAndReloadShaderPack(String packName) { return true; }
                @Override public boolean reloadShaderPack() { reloads[0]++; return true; }
                @Override public void invalidatePackCache() {}
            }, Runnable::run, 0, 1);

            for (int t = 0; t < 6; t++) {
                PatchManifest cur = PatchManifest.readFromDirectory(patchedDir);
                coord.tick(true, false, true, true, patchedName, 900 + reloads[0], true, cur,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            }
            assertEquals(1, reloads[0], "ABI 1.3 pack upgraded to ABI 2.0 in-place once");
            PatchManifest v20 = PatchManifest.readFromDirectory(patchedDir);
            assertEquals("2.0", v20.abiVersion, "Upgraded to ABI 2.0");
            assertEquals("1.2.0", v20.bridgeVersion, "Stamped bridgeVersion 1.2.0");
            assertTrue(v20.isAbiV20OrNewer(), "Recognized as ABI v2.0+");

            // BridgeSelfCheck reports xzGridActive=true on ABI 2.0 + FP32, false on FP16 fallback
            LightBufferLayout.PackResult pr = new LightBufferLayout.PackResult(3, 2, 4, 2, 2, 1);
            BridgeSelfCheck.Report rep20 = BridgeSelfCheck.evaluate(
                    patchedName, v20, true, true, true, false,
                    1.0f, 10, 1.0f, 1.0f, 4, true, true, true, pr
            );
            assertTrue(rep20.xzGridActive(), "ABI 2.0 + FP32 reports xzGridActive=true");
            assertEquals(2, rep20.activeSpots(), "Self-check tracks activeSpots");
            assertEquals(1, rep20.activeAreas(), "Self-check tracks activeAreas");

            BridgeSelfCheck.Report repFp16 = BridgeSelfCheck.evaluate(
                    patchedName, v20, true, true, true, true,
                    1.0f, 10, 1.0f, 1.0f, 4, true, true, true, pr
            );
            assertFalse(repFp16.xzGridActive(), "FP16 fallback disables xzGridActive");

            // PoC pack generator stamps ABI 2.0 and checks Header 2 (Slot 247)
            Path pocDir = PocShaderPackGenerator.generate(tmp, AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE);
            PatchManifest pocM = PatchManifest.readFromDirectory(pocDir);
            assertEquals("2.0", pocM.abiVersion, "PoC pack stamped ABI 2.0");
            assertEquals("1.2.0", pocM.bridgeVersion, "PoC pack stamped 1.2.0");
            String pocComp = Files.readString(pocDir.resolve("shaders/composite.fsh"));
            assertTrue(pocComp.contains("albFetchVec4(247)"), "PoC pack reads ABI v2.0 Header 2");

            // Audit L-2: AutoPatchCoordinator must immediately skip legacy PoC pack during Section 4 auto-upgrade (no SETTLING/PATCHING_ASYNC)
            pocM.abiVersion = "1.3";
            pocM.writeToDirectory(pocDir);
            final int[] pocReloads = {0};
            AutoPatchCoordinator pocCoord = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                @Override public boolean selectAndReloadShaderPack(String packName) { pocReloads[0]++; return true; }
                @Override public boolean reloadShaderPack() { pocReloads[0]++; return true; }
                @Override public void invalidatePackCache() {}
            }, Runnable::run, 5, 1);
            for (int t = 0; t < 10; t++) {
                pocCoord.tick(true, false, true, true, PocShaderPackGenerator.POC_PACK_NAME, 950, true, pocM,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
                assertEquals(AutoPatchCoordinator.State.IDLE, pocCoord.getState(),
                        "Legacy PoC pack must stay IDLE and never trigger auto-upgrade settling/patching");
            }
            assertEquals(0, pocReloads[0], "Legacy PoC pack never triggers auto-upgrade reloads");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testAutoPatchUpgradeRollbackInvalidatesSourceShaAndGuardsFailedRollback() throws Exception {
        Path tmp = Files.createTempDirectory("alb_upgrade_rollback_sha_test");
        try {
            Map<String, String> files = new LinkedHashMap<>();
            files.put("shaders/shaders.properties", "a=1\n");
            files.put("shaders/lib/lighting/mainLighting.glsl", """
                    void DoLighting(inout vec4 color, vec3 playerPos, vec3 normalM, float smoothnessG) {
                        color.rgb *= finalDiffuse;
                        color.rgb += lightHighlight;
                    }
                    """);
            files.put("shaders/program/gbuffers_water.glsl", """
                    void main() {
                        color.rgb = mix(color.rgb, reflection.rgb, fresnelM);
                    }
                    """);
            files.put("shaders/program/composite1.glsl", "void main() { gl_FragData[0] = vec4(color, 1.0); }\n");
            Path srcZip = createZipPack(tmp.resolve("CompUpgradeFail.zip"), files);
            String patchedName = "CompUpgradeFail" + ShaderPackDetector.PATCHED_SUFFIX;
            Path patchedDir = tmp.resolve(patchedName);

            // Create a valid v1.3 patched directory to trigger UPGRADE -> v2.0
            PatchRecipe recipe = PatchRecipe.loadBuiltin("complementary");
            assertTrue(AnchorPatchEngine.patch(srcZip, patchedDir, recipe,
                    AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, false).success(), "Initial patch ok");
            PatchManifest v13 = PatchManifest.readFromDirectory(patchedDir);
            v13.abiVersion = "1.3";
            v13.writeToDirectory(patchedDir);

            // Subtest A: Upgrade fires onAutoPatchStarted immediately on launch (before async worker executes),
            // fails compile health check, rolls back to source, and clears sourceSha256 in broken target manifest
            final java.util.ArrayDeque<Runnable> queue = new java.util.ArrayDeque<>();
            final String[] activePack = {patchedName};
            final int[] startedCount = {0};
            final int[] rollbackCount = {0};

            AutoPatchCoordinator coord = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                @Override public boolean selectAndReloadShaderPack(String packName) {
                    activePack[0] = packName;
                    return true;
                }
                @Override public boolean reloadShaderPack() { return true; }
                @Override public void invalidatePackCache() {}
                @Override public void onAutoPatchStarted(String src, String fam, boolean isUpg) {
                    if (isUpg && "CompUpgradeFail.zip".equals(src) && "complementary".equals(fam)) {
                        startedCount[0]++;
                    }
                }
                @Override public void onAutoRollback(String restored, String failed) {
                    if ("CompUpgradeFail.zip".equals(restored) && patchedName.equals(failed)) {
                        rollbackCount[0]++;
                    }
                }
            }, queue::add, 0, 1);

            // First tick launches UPGRADE async job -> onAutoPatchStarted must fire immediately BEFORE worker runs!
            coord.tick(true, false, true, true, activePack[0], 10, true, v13,
                    AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            assertEquals(AutoPatchCoordinator.State.PATCHING_ASYNC, coord.getState(), "Entered PATCHING_ASYNC for upgrade");
            assertEquals(1, startedCount[0], "onAutoPatchStarted fired immediately on UPGRADE launch before worker ran");

            // Drain async upgrade worker, then tick through reload + unhealthy compile health check
            while (!queue.isEmpty()) queue.poll().run();
            for (int t = 0; t < 4; t++) {
                PatchManifest m = Files.isDirectory(tmp.resolve(activePack[0]))
                        ? PatchManifest.readFromDirectory(tmp.resolve(activePack[0])) : null;
                boolean healthy = !activePack[0].equals(patchedName);
                coord.tick(true, false, true, true, activePack[0], 11 + t, healthy, m,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            }

            assertEquals(1, startedCount[0], "onAutoPatchStarted fired strictly once (no duplicate on completion)");
            assertEquals(1, rollbackCount[0], "onAutoRollback fired once after rollback succeeded");
            assertEquals("CompUpgradeFail.zip", activePack[0], "Rolled back to unmodified source pack");

            PatchManifest brokenAfterRollback = PatchManifest.readFromDirectory(patchedDir);
            assertNotNull(brokenAfterRollback, "Target directory manifest remains readable");
            assertEquals("", brokenAfterRollback.sourceSha256,
                    "Failed upgrade rollback must invalidate target sourceSha256 to prevent stale FAST_CACHE_HIT on restart");

            // Simulate client restart (fresh coordinator) on CompUpgradeFail.zip: must NOT take FAST_CACHE_HIT
            // (must re-patch and fire onAutoPatchStarted, NOT silent fast-cache switch)
            final String[] restartPack = {"CompUpgradeFail.zip"};
            final int[] restartStarted = {0};
            AutoPatchCoordinator restarted = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                @Override public boolean selectAndReloadShaderPack(String packName) {
                    restartPack[0] = packName;
                    return true;
                }
                @Override public boolean reloadShaderPack() { return true; }
                @Override public void invalidatePackCache() {}
                @Override public void onAutoPatchStarted(String src, String fam, boolean isUpg) {
                    restartStarted[0]++;
                }
            }, Runnable::run, 0, 1);

            for (int t = 0; t < 4; t++) {
                PatchManifest m = Files.isDirectory(tmp.resolve(restartPack[0]))
                        ? PatchManifest.readFromDirectory(tmp.resolve(restartPack[0])) : null;
                restarted.tick(true, false, true, true, restartPack[0], 50 + t, true, m,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            }
            assertEquals(1, restartStarted[0],
                    "Restart after invalidated manifest must miss FAST_CACHE_HIT and perform a fresh patch");

            // Subtest B: If selectAndReloadShaderPack(rollbackTo) returns false, onAutoRollback must NOT fire
            PatchManifest v13Again = PatchManifest.readFromDirectory(patchedDir);
            v13Again.abiVersion = "1.3";
            v13Again.writeToDirectory(patchedDir);

            final int[] falseRollbackCount = {0};
            final int[] failedNoticeCount = {0};
            AutoPatchCoordinator coordFailRollback = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                @Override public boolean selectAndReloadShaderPack(String packName) { return false; }
                @Override public boolean reloadShaderPack() { return true; }
                @Override public void invalidatePackCache() {}
                @Override public void onAutoRollback(String restored, String failed) { falseRollbackCount[0]++; }
                @Override public void onAutoPatchFailed(String src, String reason) { failedNoticeCount[0]++; }
            }, Runnable::run, 0, 1);

            for (int t = 0; t < 5; t++) {
                PatchManifest m = PatchManifest.readFromDirectory(patchedDir);
                coordFailRollback.tick(true, false, true, true, patchedName, 80 + t, false, m,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            }
            assertEquals(0, falseRollbackCount[0], "onAutoRollback must NOT fire when rollback switch returns false");
            assertEquals(1, failedNoticeCount[0], "onAutoPatchFailed fires when automatic rollback itself fails");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testAutoPatchCoordinatorResetManualOptOutClearsTargetAndUnsupportedSets() throws Exception {
        Path tmp = Files.createTempDirectory("alb_reset_optout_sets_test");
        try {
            // 1. Start with an unsupported pack so it gets added to unsupportedSessionPacks
            Path packZip = createZipPack(tmp.resolve("DynamicPack.zip"), Map.of("shaders/unknown.fsh", "void main(){}\n"));
            String targetName = "DynamicPack" + ShaderPackDetector.PATCHED_SUFFIX;

            final String[] activePack = {"DynamicPack.zip"};
            final int[] switchCalls = {0};
            AutoPatchCoordinator coord = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                @Override public boolean selectAndReloadShaderPack(String packName) {
                    activePack[0] = packName;
                    switchCalls[0]++;
                    return true;
                }
                @Override public boolean reloadShaderPack() { return true; }
                @Override public void invalidatePackCache() {}
            }, Runnable::run, 0, 1);

            for (int t = 0; t < 4; t++) {
                coord.tick(true, false, true, true, activePack[0], 1, true, null,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            }
            assertEquals(0, switchCalls[0], "Unsupported pack recorded in unsupportedSessionPacks");

            // Replace DynamicPack.zip with a valid Complementary pack
            Map<String, String> validFiles = new LinkedHashMap<>();
            validFiles.put("shaders/shaders.properties", "a=1\n");
            validFiles.put("shaders/lib/lighting/mainLighting.glsl", """
                    void DoLighting(inout vec4 color, vec3 playerPos, vec3 normalM, float smoothnessG) {
                        color.rgb *= finalDiffuse;
                        color.rgb += lightHighlight;
                    }
                    """);
            validFiles.put("shaders/program/gbuffers_water.glsl", """
                    void main() {
                        color.rgb = mix(color.rgb, reflection.rgb, fresnelM);
                    }
                    """);
            validFiles.put("shaders/program/composite1.glsl", "void main() { gl_FragData[0] = vec4(color, 1.0); }\n");
            createZipPack(packZip, validFiles);

            // Without resetManualOptOut, unsupportedSessionPacks still blocks patching
            for (int t = 0; t < 4; t++) {
                coord.tick(true, false, true, true, activePack[0], 2, true, null,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            }
            assertEquals(0, switchCalls[0], "Still blocked by unsupportedSessionPacks before resetManualOptOut");

            // Also seed failedSessionPacks with BOTH source and derived target via reflection-free compile failure after reset
            coord.resetManualOptOut("DynamicPack.zip");
            // Simulate compile failure so BOTH DynamicPack.zip and "DynamicPack + ArcaneLightBridge" enter failedSessionPacks
            for (int t = 0; t < 6; t++) {
                boolean isPatched = activePack[0].equals(targetName);
                PatchManifest m = isPatched ? PatchManifest.readFromDirectory(tmp.resolve(targetName)) : null;
                coord.tick(true, false, true, true, activePack[0], 10 + t, !isPatched, m,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            }
            assertEquals("DynamicPack.zip", activePack[0], "Rolled back after simulated failure");
            assertEquals(2, switchCalls[0], "Switched to patched then rolled back");

            // Downgrade target manifest to v1.3 so we can verify targetName is ALSO cleared from failedSessionPacks!
            PatchManifest targetM = PatchManifest.readFromDirectory(tmp.resolve(targetName));
            assertNotNull(targetM, "Target manifest created");
            targetM.abiVersion = "1.3";
            targetM.writeToDirectory(tmp.resolve(targetName));

            // Before resetManualOptOut, targetName in failedSessionPacks blocks upgrade
            final int[] reloadCalls = {0};
            AutoPatchCoordinator coord2 = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                @Override public boolean selectAndReloadShaderPack(String packName) {
                    activePack[0] = packName;
                    return true;
                }
                @Override public boolean reloadShaderPack() {
                    reloadCalls[0]++;
                    return true;
                }
                @Override public void invalidatePackCache() {}
            }, Runnable::run, 0, 1);

            // Force targetName into failedSessionPacks via unhealthy upgrade attempt
            for (int t = 0; t < 5; t++) {
                PatchManifest cur = PatchManifest.readFromDirectory(tmp.resolve(targetName));
                coord2.tick(true, false, true, true, targetName, 20 + t, false, cur,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            }
            assertEquals(1, reloadCalls[0], "First upgrade attempted once before rollback");
            targetM.abiVersion = "1.3";
            targetM.writeToDirectory(tmp.resolve(targetName));

            // Still blocked because targetName is in failedSessionPacks
            for (int t = 0; t < 4; t++) {
                coord2.tick(true, false, true, true, targetName, 30 + t, true, targetM,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            }
            assertEquals(1, reloadCalls[0], "Target blocked by failedSessionPacks before resetManualOptOut");

            // Call resetManualOptOut on the SOURCE pack name -> must ALSO clear derived targetName!
            coord2.resetManualOptOut("DynamicPack.zip");
            for (int t = 0; t < 5; t++) {
                PatchManifest cur = PatchManifest.readFromDirectory(tmp.resolve(targetName));
                coord2.tick(true, false, true, true, targetName, 40 + t, true, cur,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            }
            assertEquals(2, reloadCalls[0],
                    "resetManualOptOut(sourcePack) must clear derived '<Base> + ArcaneLightBridge' from failedSessionPacks");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testArcaneLightConfigSafeSettersWithoutLoadedSpec() {
        // Verify all 20 decoupled Pure-Java ArcaneLightConfig setters + getters + toPackConfig() + saveSafely()
        // apply, clamp, and sanitize cleanly without throwing even when no TOML file path is bound.
        try {
            ArcaneLightConfig.resetForTest();
            ArcaneLightConfig.setEnabled(false);
            ArcaneLightConfig.setEnabled(true);
            ArcaneLightConfig.setMaxActivePoints(32);
            ArcaneLightConfig.setMaxActivePoints(-5); // clamps to 0
            ArcaneLightConfig.setMaxActiveCapsules(12);
            ArcaneLightConfig.setMaxActiveSpots(10);
            ArcaneLightConfig.setMaxActiveAreas(10);
            ArcaneLightConfig.setMaxShadowLights(8);
            ArcaneLightConfig.setShadowSteps(12);
            ArcaneLightConfig.setMaxVolumetricLights(6);
            ArcaneLightConfig.setVolumetricScale(1.25d);
            ArcaneLightConfig.setVolumetricScale(Double.NaN); // sanitizes to 1.0
            ArcaneLightConfig.setSpecularScale(0.75d);
            ArcaneLightConfig.setGlobalStrength(1.5d);
            ArcaneLightConfig.setSoftVoxelShadowsEnabled(false);
            ArcaneLightConfig.setMacroVoxelSkipEnabled(false);
            ArcaneLightConfig.setXzReflectionCullingEnabled(false);
            ArcaneLightConfig.setTextureSyntax(AnchorPatchEngine.TextureSyntax.TEXTURE_STAGE);
            ArcaneLightConfig.setTextureSyntax(null); // defaults to CUSTOM_TEXTURE
            ArcaneLightConfig.setAutoHandoffTerrain(false);
            ArcaneLightConfig.setAutoHandoffVolumetric(false);
            ArcaneLightConfig.setAutoPatchAndSwitchEnabled(false);
            ArcaneLightConfig.setAutoStatusBannerEnabled(false);
            ArcaneLightConfig.setAutoTestProbeOnFirstPatchEnabled(false);
            ArcaneLightConfig.saveSafely(); // safe no-op without bound file path

            assertTrue(ArcaneLightConfig.isEnabled(), "enabled == true");
            assertEquals(0, ArcaneLightConfig.getMaxActivePoints(), "negative maxActivePoints clamped to 0");
            assertEquals(12, ArcaneLightConfig.getMaxActiveCapsules(), "maxActiveCapsules == 12");
            assertEquals(10, ArcaneLightConfig.getMaxActiveSpots(), "maxActiveSpots == 10");
            assertEquals(10, ArcaneLightConfig.getMaxActiveAreas(), "maxActiveAreas == 10");
            assertEquals(8, ArcaneLightConfig.getMaxShadowLights(), "maxShadowLights == 8");
            assertEquals(12, ArcaneLightConfig.getShadowSteps(), "shadowSteps == 12");
            assertEquals(6, ArcaneLightConfig.getMaxVolumetricLights(), "maxVolumetricLights == 6");
            assertEquals(1.0, ArcaneLightConfig.getVolumetricScale(), 1e-5, "NaN volumetricScale sanitized to 1.0");
            assertEquals(0.75, ArcaneLightConfig.getSpecularScale(), 1e-5, "specularScale == 0.75");
            assertEquals(1.5, ArcaneLightConfig.getGlobalStrength(), 1e-5, "globalStrength == 1.5");
            assertFalse(ArcaneLightConfig.isSoftVoxelShadowsEnabled(), "softVoxelShadows == false");
            assertFalse(ArcaneLightConfig.isMacroVoxelSkipEnabled(), "macroVoxelSkip == false");
            assertFalse(ArcaneLightConfig.isXzReflectionCullingEnabled(), "xzReflectionCulling == false");
            assertEquals(AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, ArcaneLightConfig.getTextureSyntax(),
                    "null textureSyntax defaults to CUSTOM_TEXTURE");
            assertFalse(ArcaneLightConfig.isAutoHandoffTerrain(), "autoHandoffTerrain == false");
            assertFalse(ArcaneLightConfig.isAutoHandoffVolumetric(), "autoHandoffVolumetric == false");
            assertFalse(ArcaneLightConfig.isAutoPatchAndSwitchEnabled(), "autoPatchAndSwitch == false");
            assertFalse(ArcaneLightConfig.isAutoStatusBannerEnabled(), "autoStatusBanner == false");
            assertFalse(ArcaneLightConfig.isAutoTestProbeOnFirstPatchEnabled(), "autoTestProbe == false");

            LightBufferLayout.PackConfig cfg = ArcaneLightConfig.toPackConfig();
            assertNotNull(cfg, "toPackConfig succeeds without bound TOML");
            assertEquals(0, cfg.maxActivePoints(), "PackConfig maxActivePoints == 0");
            assertEquals(10, cfg.maxActiveSpots(), "PackConfig maxActiveSpots == 10");
            assertEquals(10, cfg.maxActiveAreas(), "PackConfig maxActiveAreas == 10");

            // Reset restores canonical defaults cleanly
            ArcaneLightConfig.resetForTest();
            assertEquals(16, ArcaneLightConfig.getMaxActivePoints(), "resetForTest restores maxActivePoints == 16");
            assertEquals(8, ArcaneLightConfig.getMaxActiveSpots(), "resetForTest restores maxActiveSpots == 8");
            assertEquals(8, ArcaneLightConfig.getMaxActiveAreas(), "resetForTest restores maxActiveAreas == 8");
        } finally {
            ArcaneLightConfig.resetForTest();
        }
    }

    @UnitTest
    public void testAutoUpgradeStalePatchRevisionOnExistingAbiV20Pack() throws Exception {
        Path tmp = Files.createTempDirectory("alb_patchrev_upgrade_test");
        try {
            Map<String, String> files = new LinkedHashMap<>();
            files.put("shaders/shaders.properties", "profile.HIGH=1\n");
            files.put("shaders/program/d4_deferred_shading.fsh", """
                    void main() {
                        vec3 fragment_color = vec3(0.0);
                    #if defined ENVIRONMENT_REFLECTIONS || defined SKY_REFLECTIONS
                    #endif
                    }
                    """);
            files.put("shaders/program/gbuffers_all_translucent.fsh", """
                    void main() {
                        vec4 fragment_color = vec4(1.0);
                        // Specular highlight
                        // Blending
                    }
                    """);
            files.put("shaders/program/c1_blend_layers.fsh", """
                    void main() {
                        vec3 fragment_color = vec3(0.0);
                    }
                    """);

            Path zip = createZipPack(tmp.resolve("photon_v1.4.zip"), files);
            Path patchedDir = tmp.resolve("photon_v1.4 + ArcaneLightBridge");
            PatchRecipe recipe = PatchRecipe.loadBuiltin("photon");
            AnchorPatchEngine.PatchReport initial = AnchorPatchEngine.patch(
                    zip, patchedDir, recipe, AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, false
            );
            assertTrue(initial.success(), "Initial photon patch succeeded");

            // Simulate a pack patched by earlier ABI 2.0 release (patchRevision == 0)
            PatchManifest stale = PatchManifest.readFromDirectory(patchedDir);
            assertNotNull(stale, "Initial manifest readable");
            assertEquals(PatchManifest.CURRENT_PATCH_REVISION, stale.patchRevision, "Fresh patch stamps CURRENT_PATCH_REVISION");
            stale.patchRevision = 0;
            stale.writeToDirectory(patchedDir);
            assertTrue(PatchManifest.readFromDirectory(patchedDir).needsPatchUpgrade(), "Stale rev 0 ABI 2.0 pack needs upgrade");

            final int[] reloads = {0};
            final String[] readyPack = {""};
            AutoPatchCoordinator coord = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                @Override public boolean selectAndReloadShaderPack(String packName) { return true; }
                @Override public boolean reloadShaderPack() { reloads[0]++; return true; }
                @Override public void invalidatePackCache() {}
                @Override public void onPackReadyForSelfCheck(String activePackName, PatchManifest manifest, boolean freshAutoPatched) {
                    readyPack[0] = activePackName;
                }
            }, Runnable::run, 0, 0);

            String targetName = patchedDir.getFileName().toString();
            for (int t = 0; t < 4; t++) {
                PatchManifest cur = PatchManifest.readFromDirectory(patchedDir);
                coord.tick(true, false, true, true, targetName, 100 + t, true, cur,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            }

            assertEquals(1, reloads[0], "Stale rev 0 ABI 2.0 pack must auto-upgrade exactly once");
            assertEquals(targetName, readyPack[0], "Self-check fires after rev upgrade");
            PatchManifest upgraded = PatchManifest.readFromDirectory(patchedDir);
            assertFalse(upgraded.needsPatchUpgrade(), "Upgraded manifest is now current");
            assertEquals(PatchManifest.CURRENT_PATCH_REVISION, upgraded.patchRevision, "Upgraded patchRevision stamped");

            // Native opt-in shader pack (sourcePackName == "") must NEVER trigger auto-upgrade even if patchRevision == 0
            PatchManifest nativeM = PatchManifest.fromJson("{\"packFamily\":\"native_pack\",\"abiVersion\":\"2.0\",\"sourcePackName\":\"\"}");
            final int[] nativeReloads = {0};
            AutoPatchCoordinator coordNative = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                @Override public boolean selectAndReloadShaderPack(String packName) { nativeReloads[0]++; return true; }
                @Override public boolean reloadShaderPack() { nativeReloads[0]++; return true; }
                @Override public void invalidatePackCache() {}
            }, Runnable::run, 0, 0);
            coordNative.tick(true, false, true, true, "NativePack", 200, true, nativeM,
                    AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            assertEquals(0, nativeReloads[0], "Native opt-in shader pack without sourcePackName must never be re-patched");
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testPreparingReloadYieldsUntilOverlayRenderedAndFiresLifecycleCallbacks() throws Exception {
        Path tmp = Files.createTempDirectory("alb_preparing_reload_test");
        try {
            Map<String, String> files = new LinkedHashMap<>();
            files.put("shaders/shaders.properties", "profile.HIGH=1\n");
            files.put("shaders/lib/lighting/forwardLighting.glsl", """
                    void GetLighting(inout vec3 albedo, vec3 shadow, vec3 viewPos, vec3 lViewPos, vec2 lightmap, float smoothLighting, float NoL, float vanillaDiffuse, float parallaxShadow, float emission, float subsurface, float basicSubsurface) {
                        albedo = pow(albedo, vec3(2.2));
                        albedo *= sceneLighting;
                    }
                    """);
            files.put("shaders/program/gbuffers_water.glsl", """
                    #ifdef FSH
                    void main() {
                        vec4 reflection = GetReflection();
                        albedo.rgb = mix(albedo.rgb, reflection.rgb, fresnel);
                    }
                    #endif
                    """);
            files.put("shaders/program/composite.glsl", """
                    #ifdef FSH
                    void main() {
                        gl_FragData[0].rgb = color;
                    }
                    #endif
                    """);
            createZipPack(tmp.resolve("BSL_Yield.zip"), files);

            final String[] activePack = {"BSL_Yield.zip"};
            final boolean[] overlayRendered = {false};
            final java.util.List<String> events = new java.util.ArrayList<>();

            AutoPatchCoordinator coord = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                @Override
                public boolean selectAndReloadShaderPack(String packName) {
                    events.add("select:" + packName);
                    activePack[0] = packName;
                    return true;
                }

                @Override
                public boolean reloadShaderPack() {
                    events.add("reload");
                    return true;
                }

                @Override
                public void invalidatePackCache() {}

                @Override
                public void onAutoPatchStarted(String sourcePackName, String packFamily, boolean isUpgrade) {
                    events.add("start:" + sourcePackName);
                }

                @Override
                public void onPrepareShaderReload(String targetPackName, String packFamily, boolean isUpgrade, boolean freshPatch) {
                    events.add("prepare:" + targetPackName + ":" + freshPatch);
                }

                @Override
                public boolean isReloadOverlayRendered() {
                    return overlayRendered[0];
                }

                @Override
                public void onShaderReloadFinished(boolean succeeded) {
                    events.add("finish:" + succeeded);
                }

                @Override
                public void onPackReadyForSelfCheck(String pack, PatchManifest m, boolean fresh) {
                    events.add("ready:" + pack + ":" + fresh);
                }
            }, Runnable::run, 0, 1, 2);

            String expectedPatched = "BSL_Yield" + ShaderPackDetector.PATCHED_SUFFIX;

            // Tick 1: launches PATCHING_ASYNC (executes synchronously on test executor)
            coord.tick(true, false, false, false, true, true, true, activePack[0], activePack[0], 1, true, null,
                    AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            assertEquals(AutoPatchCoordinator.State.PATCHING_ASYNC, coord.getState(), "Tick 1 enters PATCHING_ASYNC");

            // Tick 2: PATCHING_ASYNC completes -> enters PREPARING_RELOAD, calls onPrepareShaderReload, does NOT block yet
            coord.tick(true, false, false, false, true, true, true, activePack[0], activePack[0], 1, true, null,
                    AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            assertEquals(AutoPatchCoordinator.State.PREPARING_RELOAD, coord.getState(), "Tick 2 enters PREPARING_RELOAD");
            assertEquals("BSL_Yield.zip", activePack[0], "Must NOT invoke selectAndReloadShaderPack before yielding frames");
            assertTrue(events.contains("prepare:" + expectedPatched + ":true"), "onPrepareShaderReload fired before blocking");

            // Tick 3-4: countdown expires, but overlayRendered is still false -> must wait until overlay paints >= 2 frames
            coord.tick(true, false, false, false, true, true, true, activePack[0], activePack[0], 1, true, null,
                    AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            coord.tick(true, false, false, false, true, true, true, activePack[0], activePack[0], 1, true, null,
                    AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            assertEquals(AutoPatchCoordinator.State.PREPARING_RELOAD, coord.getState(), "Still yielding while isReloadOverlayRendered() is false");
            assertEquals("BSL_Yield.zip", activePack[0], "Still has not blocked render thread while overlay not yet painted");

            // Now overlay reports rendered -> next tick executes selectAndReloadShaderPack and dismisses overlay
            overlayRendered[0] = true;
            coord.tick(true, false, false, false, true, true, true, activePack[0], activePack[0], 1, true, null,
                    AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            assertEquals(expectedPatched, activePack[0], "Switched pack once overlay rendered");
            assertEquals(AutoPatchCoordinator.State.VERIFYING_RELOAD, coord.getState(), "Transitioned to VERIFYING_RELOAD");

            // Complete VERIFYING_RELOAD
            PatchManifest manifest = PatchManifest.readFromDirectory(tmp.resolve(expectedPatched));
            for (int t = 0; t < 3; t++) {
                coord.tick(true, false, false, false, true, true, true, activePack[0], activePack[0], 2, true, manifest,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            }
            assertEquals(AutoPatchCoordinator.State.IDLE, coord.getState(), "Returned to IDLE after verify");

            int prepIdx = events.indexOf("prepare:" + expectedPatched + ":true");
            int selIdx = events.indexOf("select:" + expectedPatched);
            int finIdx = events.indexOf("finish:true");
            int readyIdx = events.indexOf("ready:" + expectedPatched + ":true");
            assertTrue(prepIdx >= 0 && selIdx > prepIdx && finIdx > selIdx && readyIdx > finIdx,
                    "Lifecycle order must be prepare -> select -> finish -> ready; got " + events);
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testPreparingReloadAbortsCleanlyOnDisableOrLevelUnload() throws Exception {
        Path tmp = Files.createTempDirectory("alb_preparing_abort_test");
        try {
            Map<String, String> files = new LinkedHashMap<>();
            files.put("shaders/shaders.properties", "a=1\n");
            files.put("shaders/lib/lighting/mainLighting.glsl", """
                    void DoLighting(inout vec4 color, vec3 playerPos, vec3 normalM, float smoothnessG) {
                        color.rgb *= finalDiffuse;
                        color.rgb += lightHighlight;
                    }
                    """);
            files.put("shaders/program/gbuffers_water.glsl", """
                    void main() {
                        color.rgb = mix(color.rgb, reflection.rgb, fresnelM);
                    }
                    """);
            files.put("shaders/program/composite1.glsl", "void main() { gl_FragData[0] = vec4(color, 1.0); }\n");
            createZipPack(tmp.resolve("Comp_PrepAbort.zip"), files);

            // Subtest A: player disables shaders mid-PREPARING_RELOAD
            {
                final int[] switchCalls = {0};
                final int[] finishFalseCalls = {0};
                AutoPatchCoordinator coord = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                    @Override public boolean selectAndReloadShaderPack(String packName) { switchCalls[0]++; return true; }
                    @Override public boolean reloadShaderPack() { return true; }
                    @Override public void invalidatePackCache() {}
                    @Override public void onShaderReloadFinished(boolean succeeded) {
                        if (!succeeded) finishFalseCalls[0]++;
                    }
                }, Runnable::run, 0, 1, 3);

                // Enter PATCHING_ASYNC then PREPARING_RELOAD
                coord.tick(true, false, false, false, true, true, true, "Comp_PrepAbort.zip", "Comp_PrepAbort.zip", 1, true, null,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
                coord.tick(true, false, false, false, true, true, true, "Comp_PrepAbort.zip", "Comp_PrepAbort.zip", 1, true, null,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
                assertEquals(AutoPatchCoordinator.State.PREPARING_RELOAD, coord.getState(), "In PREPARING_RELOAD (A)");

                // Player disables shaders (K)
                coord.tick(true, false, false, false, true, false, false, "", "Comp_PrepAbort.zip", 0, false, null,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
                assertEquals(AutoPatchCoordinator.State.IDLE, coord.getState(), "Aborted PREPARING_RELOAD to IDLE");
                assertEquals(0, switchCalls[0], "Must NOT switch shader pack after disable");
                assertEquals(1, finishFalseCalls[0], "Must dismiss loading overlay via onShaderReloadFinished(false)");
            }

            // Subtest B: onLevelUnload mid-PREPARING_RELOAD
            {
                final int[] switchCalls = {0};
                final int[] finishFalseCalls = {0};
                AutoPatchCoordinator coord = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                    @Override public boolean selectAndReloadShaderPack(String packName) { switchCalls[0]++; return true; }
                    @Override public boolean reloadShaderPack() { return true; }
                    @Override public void invalidatePackCache() {}
                    @Override public void onShaderReloadFinished(boolean succeeded) {
                        if (!succeeded) finishFalseCalls[0]++;
                    }
                }, Runnable::run, 0, 1, 3);

                coord.tick(true, false, false, false, true, true, true, "Comp_PrepAbort.zip", "Comp_PrepAbort.zip", 1, true, null,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
                coord.tick(true, false, false, false, true, true, true, "Comp_PrepAbort.zip", "Comp_PrepAbort.zip", 1, true, null,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
                assertEquals(AutoPatchCoordinator.State.PREPARING_RELOAD, coord.getState(), "In PREPARING_RELOAD (B)");

                coord.onLevelUnload();
                assertEquals(AutoPatchCoordinator.State.IDLE, coord.getState(), "onLevelUnload resets PREPARING_RELOAD to IDLE");
                assertEquals(0, switchCalls[0], "No shader switch on disconnect");
                assertEquals(1, finishFalseCalls[0], "onLevelUnload dismisses loading overlay");
            }
        } finally {
            deleteTree(tmp);
        }
    }

    @UnitTest
    public void testBackgroundPrePatchWhileMenuOpenSpeedsUpSwitchAndRespectsRevert() throws Exception {
        Path tmp = Files.createTempDirectory("alb_bg_prepatch_test");
        try {
            Map<String, String> files = new LinkedHashMap<>();
            files.put("shaders/shaders.properties", "profile.HIGH=1\n");
            files.put("shaders/lib/lighting/forwardLighting.glsl", """
                    void GetLighting(inout vec3 albedo, vec3 shadow, vec3 viewPos, vec3 lViewPos, vec2 lightmap, float smoothLighting, float NoL, float vanillaDiffuse, float parallaxShadow, float emission, float subsurface, float basicSubsurface) {
                        albedo = pow(albedo, vec3(2.2));
                        albedo *= sceneLighting;
                    }
                    """);
            files.put("shaders/program/gbuffers_water.glsl", """
                    #ifdef FSH
                    void main() {
                        vec4 reflection = GetReflection();
                        albedo.rgb = mix(albedo.rgb, reflection.rgb, fresnel);
                    }
                    #endif
                    """);
            files.put("shaders/program/composite.glsl", """
                    #ifdef FSH
                    void main() {
                        gl_FragData[0].rgb = color;
                    }
                    #endif
                    """);
            createZipPack(tmp.resolve("BSL_PrePatch.zip"), files);
            Files.writeString(tmp.resolve("BSL_PrePatch.zip.txt"), "BLOOM=true\n");

            final String[] activePack = {"BSL_PrePatch.zip"};
            final int[] switchCalls = {0};
            final int[] prepareCalls = {0};
            final int[] startOverlayCalls = {0};
            final boolean[] readyFresh = {false};

            // Use full production settle=15 and reloadYield=2 to prove pre-patch shortens settle to <= 3 ticks!
            AutoPatchCoordinator coord = new AutoPatchCoordinator(tmp, new AutoPatchCoordinator.Callbacks() {
                @Override public boolean selectAndReloadShaderPack(String packName) {
                    activePack[0] = packName;
                    switchCalls[0]++;
                    return true;
                }
                @Override public boolean reloadShaderPack() { return true; }
                @Override public void invalidatePackCache() {}
                @Override public void onAutoPatchStarted(String src, String fam, boolean upg) { startOverlayCalls[0]++; }
                @Override public void onPrepareShaderReload(String tgt, String fam, boolean upg, boolean fresh) { prepareCalls[0]++; }
                @Override public void onPackReadyForSelfCheck(String pack, PatchManifest m, boolean fresh) { readyFresh[0] = fresh; }
            }, Runnable::run, 15, 1, 2);

            String expectedPatched = "BSL_PrePatch" + ShaderPackDetector.PATCHED_SUFFIX;
            Path patchedDir = tmp.resolve(expectedPatched);
            assertFalse(Files.exists(patchedDir), "Patched folder does not exist yet");

            // Player has Options/VideoSettings/ShaderPackScreen open (screenOpen=true, allowBackgroundPrePatch=true)
            for (int t = 0; t < 4; t++) {
                coord.tick(true, false, true, true, true, true, true, activePack[0], activePack[0], 10, true, null,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            }
            assertTrue(Files.isDirectory(patchedDir), "Background pre-patch created patched folder on disk while menu was open");
            assertTrue(Files.isRegularFile(tmp.resolve(expectedPatched + ".txt")), "Background pre-patch preserved .txt settings");
            assertEquals(0, switchCalls[0], "Must NEVER call Iris.reload() while menu is open");
            assertEquals(0, prepareCalls[0], "Must NEVER pop loading overlay while menu is open");
            assertEquals(AutoPatchCoordinator.State.IDLE, coord.getState(), "Coordinator remains IDLE while menu is open");

            // Menu closes (screenOpen=false): fast settle (3 ticks) + 1 tick async cache hit + 3 ticks PREPARING_RELOAD = 8 ticks total (much faster than 15-tick settle!)
            for (int t = 0; t < 9; t++) {
                PatchManifest cur = Files.isDirectory(tmp.resolve(activePack[0]))
                        ? PatchManifest.readFromDirectory(tmp.resolve(activePack[0])) : null;
                coord.tick(true, false, false, true, true, true, true, activePack[0], activePack[0], 10 + switchCalls[0], true, cur,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            }
            assertEquals(expectedPatched, activePack[0], "Fast-switched to pre-patched pack within <= 9 ticks despite settleDelayTicks=15");
            assertEquals(1, switchCalls[0], "Switched strictly once");
            assertEquals(1, prepareCalls[0], "Loading overlay prepared before blocking reload");
            assertEquals(0, startOverlayCalls[0], "Skipped PATCHING stage overlay because disk pre-patch already finished");

            // Complete VERIFYING_RELOAD and confirm freshAutoPatched=true is preserved for first-patch probe
            PatchManifest manifest = PatchManifest.readFromDirectory(patchedDir);
            for (int t = 0; t < 3; t++) {
                coord.tick(true, false, false, true, true, true, true, activePack[0], activePack[0], 11, true, manifest,
                        AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            }
            assertTrue(readyFresh[0], "freshAutoPatched=true preserved when pack was freshly created by background pre-patch");

            // Manual revert respect: delete patched dir and simulate player reverting in ShaderPackScreen -> must NOT pre-patch!
            deleteTree(patchedDir);
            assertFalse(Files.exists(patchedDir), "Patched dir deleted before revert check");
            coord.tick(true, false, true, true, true, true, true, "BSL_PrePatch.zip", "BSL_PrePatch.zip", 12, true, null,
                    AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE, null);
            assertFalse(Files.exists(patchedDir), "Background pre-patch must NOT recreate pack when player manually reverted to original");
        } finally {
            deleteTree(tmp);
        }
    }
}
