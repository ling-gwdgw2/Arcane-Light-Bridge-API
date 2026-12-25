// Copyright (c) 2026 Aling7788565. All Rights Reserved.
package com.frierenflight.arcanelight.patcher;

import com.frierenflight.arcanelight.api.LightBufferLayout;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Milestone 0 Proof-of-Concept Diagnostic Shader Pack Generator (100% clean-room).
 *
 * <p>Generates a tiny standalone shader pack ({@code ArcaneLightBridge_PoC_Test}) inside
 * {@code .minecraft/shaderpacks/} to visually verify on both Iris 1.21.1 and Oculus 1.20.1:
 * <ul>
 *   <li>Live {@code GL_RGBA32F} {@code albLightTex} resolution via {@code TextureManager}</li>
 *   <li>Header magic verification ({@code h0.x == 1001.0}: GREEN bar = PASS, RED bar = MISMATCH)</li>
 *   <li>Live active Point Light (CYAN bar) &amp; Capsule Light (MAGENTA bar) counts</li>
 *   <li>Per-frame {@code frameMod64} heartbeat pulse + {@code F3+T} Resource Reload survival</li>
 * </ul>
 */
public final class PocShaderPackGenerator {

    public static final String POC_PACK_NAME = "ArcaneLightBridge_PoC_Test";

    private static final String BASIC_VSH = """
            #version 330 compatibility
            out vec2 texcoord;
            void main() {
                gl_Position = ftransform();
                texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
            }
            """;

    private static final String COMPOSITE_FSH = """
            #version 330 compatibility
            uniform sampler2D colortex0;
            #include "/lib/arcanelight/alb_binding_gl.glsl"
            in vec2 texcoord;
            /* DRAWBUFFERS:0 */
            void main() {
                vec3 color = texture(colortex0, texcoord).rgb;
                vec4 h0 = albFetchVec4(0);
                vec4 h1 = albFetchVec4(1);

                // Top-left compact HUD badge (18% width x 7% height)
                if (texcoord.x < 0.18 && texcoord.y > 0.93) {
                    vec2 local = vec2(texcoord.x / 0.18, (texcoord.y - 0.93) / 0.07);
                    bool magicOk = abs(h0.x - 1001.0) < 0.5;
                    vec3 badge = vec3(0.05, 0.06, 0.09);

                    // Top stripe: GREEN = RGBA32F magic 1001.0 verified, RED = TextureManager binding mismatch
                    if (local.y > 0.68) {
                        badge = magicOk ? vec3(0.10, 0.92, 0.32) : vec3(0.96, 0.12, 0.12);
                    } else if (local.y > 0.36) {
                        // Middle stripe: CYAN bar = active Point Lights / 16
                        float ptFrac = clamp(h0.y / 16.0, 0.0, 1.0);
                        badge = local.x <= ptFrac ? vec3(0.18, 0.85, 1.0) : vec3(0.08, 0.12, 0.16);
                    } else {
                        // Bottom stripe: MAGENTA bar = active Capsule Lights / 8 + right heartbeat pulse
                        float capFrac = clamp(h0.z / 8.0, 0.0, 1.0);
                        badge = local.x <= capFrac ? vec3(0.92, 0.24, 1.0) : vec3(0.12, 0.08, 0.14);
                        if (local.x > 0.90) {
                            float pulse = 0.25 + 0.75 * fract(h1.w / 64.0);
                            badge = vec3(pulse);
                        }
                    }
                    color = mix(color, badge, 0.86);
                }
                gl_FragData[0] = vec4(color, 1.0);
            }
            """;

    private static final String FINAL_FSH = """
            #version 330 compatibility
            uniform sampler2D colortex0;
            in vec2 texcoord;
            void main() {
                gl_FragColor = vec4(texture(colortex0, texcoord).rgb, 1.0);
            }
            """;

    private PocShaderPackGenerator() {}

    public static Path generate(Path shaderpacksDir, AnchorPatchEngine.TextureSyntax syntax) throws IOException {
        Path packDir = shaderpacksDir.resolve(POC_PACK_NAME);
        Path shadersDir = packDir.resolve("shaders");
        Path libDir = shadersDir.resolve("lib").resolve("arcanelight");
        Files.createDirectories(libDir);

        String bindingGlsl = AnchorPatchEngine.loadBuiltinGlsl("alb_binding_gl.glsl");
        if (bindingGlsl == null) {
            throw new IOException("Missing bundled alb_binding_gl.glsl resource");
        }
        Files.writeString(libDir.resolve("alb_binding_gl.glsl"), bindingGlsl, StandardCharsets.UTF_8);

        AnchorPatchEngine.TextureSyntax resolved =
                (syntax != null) ? syntax : AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE;
        String props = AnchorPatchEngine.mergeShadersProperties("", List.of("composite"), resolved);
        Files.writeString(shadersDir.resolve("shaders.properties"), props, StandardCharsets.UTF_8);
        Files.writeString(shadersDir.resolve("composite.vsh"), BASIC_VSH, StandardCharsets.UTF_8);
        Files.writeString(shadersDir.resolve("composite.fsh"), COMPOSITE_FSH, StandardCharsets.UTF_8);
        Files.writeString(shadersDir.resolve("final.vsh"), BASIC_VSH, StandardCharsets.UTF_8);
        Files.writeString(shadersDir.resolve("final.fsh"), FINAL_FSH, StandardCharsets.UTF_8);

        PatchManifest manifest = new PatchManifest();
        manifest.bridgeVersion = PatchManifest.CURRENT_BRIDGE_VERSION;
        manifest.abiVersion = PatchManifest.CURRENT_ABI_VERSION;
        manifest.packFamily = "poc_diagnostic";
        manifest.sourcePackName = POC_PACK_NAME;
        manifest.uploadStage = LightBufferLayout.UploadStage.AFTER_BLOCK_ENTITIES.name();
        manifest.textureSyntax = resolved.name();
        // Diagnostic PoC pack renders only a HUD verification badge (no terrain PBR or volumetric lighting).
        manifest.supportsTerrain = false;
        manifest.supportsVolumetric = false;
        manifest.supportsContactShadows = false;
        manifest.hookedTerrainPbr = false;
        manifest.hookedVoxelShadows = false;
        manifest.hookedWaterReflections = false;
        manifest.hookedVolumetricFog = false;
        manifest.patchedFiles = List.of("shaders/shaders.properties", "shaders/composite.fsh", "shaders/final.fsh");
        manifest.samplerAudit = Map.of("shaders/composite.fsh", 3);
        manifest.writeToDirectory(packDir);

        return packDir;
    }
}
