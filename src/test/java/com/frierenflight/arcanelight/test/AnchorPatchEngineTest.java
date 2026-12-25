// Copyright (c) 2026 Aling7788565. All Rights Reserved.
package com.frierenflight.arcanelight.test;

import com.frierenflight.arcanelight.api.LightBufferLayout;
import com.frierenflight.arcanelight.api.LightStagingBuffer;
import com.frierenflight.arcanelight.client.LiveSceneTestProbe;
import com.frierenflight.arcanelight.compat.ActivePackDetector;
import com.frierenflight.arcanelight.compat.BridgeSelfCheck;
import com.frierenflight.arcanelight.compat.IrisOculusBridge;
import com.frierenflight.arcanelight.compat.ShaderPipelineBridge;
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
            assertEquals("1.3", manifest.abiVersion, "Manifest ABI version stamped 1.3");
            assertTrue(manifest.isAbiV12OrNewer(), "Manifest recognized as ABI v1.2+");
            assertTrue(manifest.isAbiV13OrNewer(), "Manifest recognized as ABI v1.3+");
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
            assertTrue(manifest.supportsContactShadows, "Complementary supports 3D Voxel Block Shadows");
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

            String tr = Files.readString(outDir.resolve("shaders/program/gbuffers_all_translucent.fsh"));
            assertTrue(tr.contains("ALB_PHOTON_TRANS_DIFF_V1") && tr.contains("ALB_PHOTON_TRANS_REFL_V1"), "Photon translucent diffuse + reflection injected");

            String c1 = Files.readString(outDir.resolve("shaders/program/c1_blend_layers.fsh"));
            assertTrue(c1.contains("ALB_PHOTON_VOL_INJECT_V1") && c1.contains("albEvaluateVolumetricScatterUv"), "Photon volumetric injected");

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
            files.put("shaders/programs/composite1.glsl", """
                    #ifdef FSH
                    uniform sampler2D colortex0;
                    #if defined VL || defined LPV_FOG || defined NETHER_SMOKE
                    uniform sampler2D depthtex0;
                    uniform mat4 gbufferProjectionInverse;
                    uniform mat4 gbufferModelViewInverse;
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

            String c1 = Files.readString(outDir.resolve("shaders/programs/composite1.glsl"));
            assertTrue(c1.contains("#if !defined VL && !defined LPV_FOG && !defined NETHER_SMOKE"), "Solas composite1 adds fallback uniform guards");
            assertTrue(c1.contains("ALB_SOLAS_VOL_INJECT_V1"), "Solas volumetric injected");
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
                    readyFired[0] = m != null && m.isAbiV13OrNewer();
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
            assertEquals("1.3", upgraded.abiVersion, "Manifest auto-upgraded to ABI 1.3");
            assertTrue(readyFired[0], "Post-upgrade self-check verified ABI 1.3");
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
            assertEquals("1.3", recovered.abiVersion, "Recreated with ABI 1.3");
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
}
