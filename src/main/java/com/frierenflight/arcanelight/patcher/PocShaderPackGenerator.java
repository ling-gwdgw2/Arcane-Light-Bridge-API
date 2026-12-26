// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.patcher;

import com.frierenflight.arcanelight.api.LightBufferLayout;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Milestone 0 Proof-of-Concept Diagnostic Shader Pack Generator (100% clean-room, ABI v2.0).
 *
 * <p>Generates a tiny standalone shader pack ({@code ArcaneLightBridge_PoC_Test}) inside
 * {@code .minecraft/shaderpacks/} to visually verify on both Iris 1.21.1 and Oculus 1.20.1:
 * <ul>
 *   <li>Live {@code 64x8 GL_RGBA32F} {@code albLightTex} resolution via {@code TextureManager}</li>
 *   <li>Header magic &amp; ABI v2.0 verification ({@code h0.x == 1001.0 && h2.x >= 1.5}: GREEN = ABI v2.0 PASS, YELLOW = v1.x, RED = MISMATCH)</li>
 *   <li>Live active Point (CYAN), Spot (GOLD), Capsule (MAGENTA), &amp; Area/Ring (BLUE-VIOLET) counts</li>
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
                vec4 h2 = albFetchVec4(247);

                // Top-left compact HUD badge (20% width x 8% height)
                if (texcoord.x < 0.20 && texcoord.y > 0.92) {
                    vec2 local = vec2(texcoord.x / 0.20, (texcoord.y - 0.92) / 0.08);
                    bool magicOk = abs(h0.x - 1001.0) < 0.5;
                    bool abiV2Ok = magicOk && (h2.x >= 1.5) && (textureSize(albLightTex, 0).y >= 8);
                    vec3 badge = vec3(0.05, 0.06, 0.09);

                    // Top stripe: GREEN = ABI v2.0 (64x8) verified, YELLOW = legacy v1.x, RED = binding mismatch
                    if (local.y > 0.68) {
                        if (abiV2Ok) {
                            badge = vec3(0.10, 0.92, 0.32);
                        } else if (magicOk) {
                            badge = vec3(0.95, 0.80, 0.14);
                        } else {
                            badge = vec3(0.96, 0.12, 0.12);
                        }
                    } else if (local.y > 0.36) {
                        // Middle stripe: left half = CYAN Point Lights (/16), right half = GOLD Spot Lights (/8)
                        if (local.x < 0.50) {
                            float ptFrac = clamp(h0.y / 16.0, 0.0, 1.0);
                            if (ptFrac > 0.001 && (local.x * 2.0) < ptFrac) {
                                badge = vec3(0.18, 0.85, 1.0);
                            } else {
                                badge = vec3(0.08, 0.12, 0.16);
                            }
                        } else {
                            float spFrac = clamp(h2.y / 8.0, 0.0, 1.0);
                            if (spFrac > 0.001 && ((local.x - 0.50) * 2.0) < spFrac) {
                                badge = vec3(1.0, 0.78, 0.24);
                            } else {
                                badge = vec3(0.16, 0.13, 0.08);
                            }
                        }
                    } else {
                        // Bottom stripe: left = MAGENTA Capsules (/8), mid = VIOLET Area/Rings (/8), right = heartbeat
                        if (local.x > 0.90) {
                            float pulse = 0.25 + 0.75 * fract(h1.w / 64.0);
                            badge = vec3(pulse);
                        } else if (local.x < 0.45) {
                            float capFrac = clamp(h0.z / 8.0, 0.0, 1.0);
                            if (capFrac > 0.001 && (local.x / 0.45) < capFrac) {
                                badge = vec3(0.92, 0.24, 1.0);
                            } else {
                                badge = vec3(0.12, 0.08, 0.14);
                            }
                        } else {
                            float arFrac = clamp(h2.z / 8.0, 0.0, 1.0);
                            if (arFrac > 0.001 && ((local.x - 0.45) / 0.45) < arFrac) {
                                badge = vec3(0.45, 0.58, 1.0);
                            } else {
                                badge = vec3(0.08, 0.10, 0.16);
                            }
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
