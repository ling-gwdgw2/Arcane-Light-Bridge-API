# Arcane Light Bridge — Developer Integration Guide

This guide explains how **third-party Minecraft mod developers** (NeoForge `1.21.1` and Forge `1.20.1`) and **shader pack authors** can integrate cleanly with **Arcane Light Bridge** (`arcanelight_bridge`) to emit real-time Linear HDR Point Lights and 3D Capsule / Beam Lights with real **3D Voxel Block Shadows**, **Water & Glass Mirror Reflections**, and **Volumetric Fog**—while keeping their mod **100% optional and Dedicated-Server safe**.

---

## 1. Quick Start for Mod Developers

### 1.1 Declare Optional Soft-Dependency

Never declare `arcanelight_bridge` as a mandatory dependency unless your mod strictly requires it. Your mod should run identically for Vanilla / low-end users when `arcanelight_bridge` is not installed.

**NeoForge 1.21.1 (`META-INF/neoforge.mods.toml`)**:
```toml
[[dependencies.your_mod_id]]
modId = "arcanelight_bridge"
type = "optional"
versionRange = "[1.0.0,)"
ordering = "AFTER"
side = "CLIENT"
```

**Forge 1.20.1 (`META-INF/mods.toml`)**:
```toml
[[dependencies.your_mod_id]]
modId = "arcanelight_bridge"
mandatory = false
versionRange = "[1.0.0,)"
ordering = "AFTER"
side = "CLIENT"
```

**Compile-Time Dependency**:
Add `arcanelight_bridge-neoforge-1.21.1-1.0.0.jar` (or `arcanelight_bridge-forge-1.20.1-1.0.0.jar`) as `compileOnly` in Gradle, or include it on your `-cp` compilation classpath.
- All public API classes live in `com.frierenflight.arcanelight.api.*` and have **zero** Minecraft, NeoForge, Forge, OpenGL, or Vulkan imports (pure Java 17+).

---

### 1.2 Safe Optional Isolation Pattern (Prevent `ClassNotFoundException` & Server Dist Leaks)

**CRITICAL**: Never import `com.frierenflight.arcanelight.api.*` directly inside your main `@Mod` class or shared client event class! Isolate all `ArcaneLightApi` calls inside a dedicated compat helper class that is ONLY loaded after checking `ModList.get().isLoaded("arcanelight_bridge")`.

```java
// 1. Inside your client setup (e.g., FMLClientSetupEvent)
public static void initOptionalCompat() {
    if (ModList.get().isLoaded("arcanelight_bridge")) {
        YourModArcaneLightCompat.register();
    }
}

// 2. Helper query your fallback renderer can call anywhere safely
public static boolean isExternalTerrainLightActive() {
    return ModList.get().isLoaded("arcanelight_bridge")
            && YourModArcaneLightCompat.isTerrainActive();
}
```

```java
// 3. Dedicated compat class (ONLY class-loaded when arcanelight_bridge is present!)
package com.example.yourmod.client.compat;

import com.frierenflight.arcanelight.api.ArcaneLightApi;
import com.frierenflight.arcanelight.api.CapsuleLightDesc;
import com.frierenflight.arcanelight.api.LightCollectorSink;
import com.frierenflight.arcanelight.api.PointLightDesc;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

public final class YourModArcaneLightCompat {

    private static final float[] SCRATCH_LIN_RGB = new float[3];

    private YourModArcaneLightCompat() {}

    public static void register() {
        ArcaneLightApi.registerProvider(YourModArcaneLightCompat::collectLights);
    }

    public static boolean isTerrainActive() {
        return ArcaneLightApi.isTerrainLightingActive();
    }

    public static boolean isVolumetricActive() {
        return ArcaneLightApi.isVolumetricScatterActive();
    }

    private static void collectLights(
            double camX, double camY, double camZ, float partialTick, LightCollectorSink sink
    ) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) {
            return;
        }

        // Fast idle check: return immediately with 0 allocations if none of your effects exist!
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof YourFireballEntity fireball && !fireball.isRemoved()) {
                Vec3 pos = fireball.getPosition(partialTick);
                double dist = pos.distanceTo(new Vec3(camX, camY, camZ));
                float fade = worldDistanceFade(dist, 120.0);
                if (fade <= 0.001f) continue;

                // Convert SDR-authored tint to hue-preserving Linear HDR (gamma 2.2)
                float peak = linearizeHuePreserving(1.0f, 0.52f, 0.14f, SCRATCH_LIN_RGB);
                float intensity = 2.4f * fade * peak;
                double priority = (intensity * 1.8) / Math.max(4.0, dist);

                // Zero-GC primitive overload (ABI v1.2 — zero per-frame record allocation; legacy new PointLightDesc(...) also supported)
                sink.addPoint(
                        pos.x, pos.y + 0.5, pos.z,
                        22.0f,                                        // maxRadius (blocks)
                        SCRATCH_LIN_RGB[0], SCRATCH_LIN_RGB[1], SCRATCH_LIN_RGB[2],
                        intensity,                                    // linear HDR intensity
                        0.85f,                                        // softRadius (sphere radius)
                        true,                                         // castShadow
                        0.80f * fade,                                 // volumetricWeight
                        priority                                      // priorityScore (higher wins)
                );
            } else if (e instanceof YourLaserBeamEntity beam && !beam.isRemoved()) {
                Vec3 start = beam.getStartPos(partialTick);
                Vec3 end = beam.getEndPos(partialTick);
                double dist = segmentDistance(camX, camY, camZ, start, end);
                float fade = worldDistanceFade(dist, 160.0);
                if (fade <= 0.001f) continue;

                float peak = linearizeHuePreserving(0.28f, 0.78f, 1.25f, SCRATCH_LIN_RGB);
                float intensity = 1.6f * fade * peak;

                sink.addCapsule(
                        start.x, start.y, start.z,
                        end.x, end.y, end.z,
                        20.0f,                                        // maxRadius (blocks)
                        0.45f,                                        // coreRadius (beam thickness)
                        SCRATCH_LIN_RGB[0], SCRATCH_LIN_RGB[1], SCRATCH_LIN_RGB[2],
                        intensity,                                    // linear HDR intensity
                        false,                                        // voidDarkCore (true = dark hollow center)
                        true,                                         // castShadow
                        0.90f * fade,                                 // volumetricWeight
                        (intensity * 2.2) / Math.max(4.0, dist)       // priorityScore
                );
            }
        }
    }

    /** Maintains 100% constant world radiance inside 0..78% of maxDist, smooth fade 78..100%. */
    private static float worldDistanceFade(double dist, double maxDist) {
        if (dist >= maxDist) return 0.0f;
        double start = maxDist * 0.78;
        if (dist <= start) return 1.0f;
        double t = (dist - start) / (maxDist - start);
        return (float) (1.0 - t * t * (3.0 - 2.0 * t));
    }

    /** Gamma-2.2 linear chromaticity preserving peak energy (prevents washed-out colors in HDR packs). */
    private static float linearizeHuePreserving(float r, float g, float b, float[] outRgb) {
        float peak = Math.max(r, Math.max(g, b));
        if (peak <= 1.0e-5f) {
            outRgb[0] = outRgb[1] = outRgb[2] = 0.0f;
            return 0.0f;
        }
        float inv = 1.0f / peak;
        outRgb[0] = (float) Math.pow(r * inv, 2.2);
        outRgb[1] = (float) Math.pow(g * inv, 2.2);
        outRgb[2] = (float) Math.pow(b * inv, 2.2);
        return peak;
    }

    private static double segmentDistance(double px, double py, double pz, Vec3 a, Vec3 b) {
        double abx = b.x - a.x, aby = b.y - a.y, abz = b.z - a.z;
        double lenSq = abx * abx + aby * aby + abz * abz;
        double t = lenSq > 1e-6 ? Math.max(0.0, Math.min(1.0, ((px - a.x) * abx + (py - a.y) * aby + (pz - a.z) * abz) / lenSq)) : 0.0;
        double dx = (a.x + abx * t) - px, dy = (a.y + aby * t) - py, dz = (a.z + abz * t) - pz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
```

---

## 2. Public API Reference (`com.frierenflight.arcanelight.api`)

### `ArcaneLightApi`
| Method | Description |
| :--- | :--- |
| `registerProvider(LightProvider provider)` | Registers a per-frame light emitter (thread-safe `CopyOnWriteArrayList`, idempotent). Exceptions thrown by one provider are isolated and will never break other providers. |
| `unregisterProvider(LightProvider provider)` | Removes a previously registered provider. |
| `isTerrainLightingActive()` | Returns `true` **only** when Arcane Light Bridge is enabled, Iris/Oculus is running a patched shader pack with terrain lighting, and `autoHandoffTerrain = true`. |
| `isVolumetricScatterActive()` | Returns `true` **only** when volumetric fog scattering is actively running inside the patched shader pack (`volumetricScale > 0`, `maxVolumetricLights > 0`, `autoHandoffVolumetric = true`). |
| `getActiveUploadStage()` | Returns `LightBufferLayout.UploadStage` (`AFTER_SKY` or `AFTER_BLOCK_ENTITIES`) declared by the currently loaded shader pack. |

### `PointLightDesc`
```java
public record PointLightDesc(
        double x, double y, double z,        // World-space position (double precision, far-world safe)
        float radius,                        // Maximum attenuation cutoff radius in blocks (0.1 .. 512.0)
        float r, float g, float b,           // Linear HDR chromaticity [0..1+] (multiplied by intensity)
        float intensity,                     // Linear HDR radiance scalar (0.0 .. 32.0; clamped r*i <= 64.0)
        float softRadius,                    // Physical emitter sphere radius in blocks (0.05 .. 32.0)
        boolean castShadow,                  // Request primary 3D Voxel + Contact Shadow slot
        float volumetricWeight,              // Atmospheric fog scatter strength (0.0 = off, 0.3..1.5 typical)
        double priorityScore                 // Descending sort key when scene exceeds active/shadow caps
)
```

### `CapsuleLightDesc`
```java
public record CapsuleLightDesc(
        double startX, double startY, double startZ, // Beam/pillar start in world space
        double endX, double endY, double endZ,       // Beam/pillar end in world space
        float radius,                                // Lateral reach radius in blocks (0.1 .. 512.0)
        float coreRadius,                            // Beam cylinder radius in blocks (0.05 .. 32.0)
        float r, float g, float b,                   // Linear HDR chromaticity
        float intensity,                             // Linear HDR radiance scalar (0.0 .. 32.0)
        boolean voidDarkCore,                        // true = preserve dark hollow core (e.g. dark/void beams)
        boolean castShadow,                          // Request primary 3D Voxel + Contact Shadow slot
        float volumetricWeight,                      // Atmospheric beam scatter weight (0.0 .. 8.0)
        double priorityScore                         // Descending sort key
)
```

---

## 3. Best Practices for Visual Quality & Performance

1. **Always Use Linear HDR Chromaticity (Gamma 2.2)**:
   - Shader packs like **Bliss** and **Complementary** operate in HDR before tonemapping. Feeding raw sRGB tints directly makes blues look pastel cyan and purples look washed-out pink. Apply `linearizeHuePreserving(r, g, b, out)` so hues stay rich and deep while triggering native shader Bloom naturally.
2. **Use Physical World-Space Fade (Not Camera-Distance Dimming)**:
   - Do **not** dim your light's `intensity` inversely with camera distance (`1 / camDist`)—otherwise walking backward from a beam will visibly dim its reflection on a lake or nearby cliff! Use `priorityScore` for camera-distance ranking, and keep `intensity` constant within `0..78%` of your cull distance (`worldDistanceFade`).
3. **Respect `castShadow` & `priorityScore` Budgets (3-Tier Shadow Policy)**:
   - Set `castShadow = true` for major lights (bosses, primary beams, large explosions, sky pillars) and `castShadow = false` for minor spam projectiles (rapid barrage bolts, small sparks).
   - Under ABI v1.3, Tier-1 primary shadow casters receive full 48-step `64×64×64` 2-level 4×4×4 Macro-Skip Voxel DDA + adaptive soft penumbra + 5m temporally-stable Contact Shadows, Tier-2 nearby secondary lights (`< 28m`, top `8` points / `4` capsules) receive 38-step Voxel DDA with smooth far fade, and Tier-3 distant/fill lights cost 0 DDA steps.
   - Typical `priorityScore` heuristic: `(intensity * importanceWeight) / Math.max(4.0, distToCamera)`.
4. **Pre-Sync Non-Entity Lights Before `AFTER_SKY`**:
   - Both Bliss v2 and Complementary r5 upload at `RenderLevelStageEvent.Stage.AFTER_SKY` (before `gbuffers_terrain`, `gbuffers_water`, and `BlockEntityRenderer` run).
   - If your mod emits lights from a `BlockEntity` or client-side casting preview, update their active tracking registry in `clientTick()` (guarded by `!mc.isPaused()` and holding `WeakReference`s) rather than waiting for `BlockEntityRenderer.render()`—this eliminates both 1-frame delay and frustum-cull flickering when the player looks away from the block!
5. **Dual Auto-Handoff for Custom Post-Processors**:
   - If your mod has its own built-in screen-space glow or beam bloom fallback:
     - Suppress **terrain glow** when `ArcaneLightApi.isTerrainLightingActive()` is `true`.
     - Suppress **beam volumetric bloom** *separately* only when `ArcaneLightApi.isVolumetricScatterActive()` is `true`—that way, if a player disables Volumetric Fog in Arcane Light Bridge for extra FPS, your beam bloom stays alive without double-lighting the terrain!
6. **Zero Allocation When Idle**:
   - `collectLights(...)` runs every frame when a patched shader pack is active. Check fast boolean/empty guards first and reuse scratch arrays so idle gameplay allocates `0 bytes/frame`.

---

## 4. Native Support Guide for Shader Pack Authors

Shader pack authors (Photon, Solas, Rethinking Voxels, Kappa, BSL, custom packs) can natively support **Arcane Light Bridge** directly inside their shader pack **without requiring the user to run the local patcher**:

1. **Bind the two live textures in `shaders/shaders.properties`** (Iris 1.5+ / Oculus 1.6+):
   ```properties
   customTexture.albLightTex = arcanelight_bridge:dynamic/light_data
   customTexture.albVoxelTex = arcanelight_bridge:dynamic/voxel_data
   ```
   *(If targeting legacy OptiFine-style stage bindings, use `texture.gbuffers.albLightTex` / `texture.composite.albLightTex` and the matching `albVoxelTex` entries.)*

2. **Ship `alb_manifest.json` at the root of your shader pack** so `ActivePackDetector` enables GPU uploads and auto-handoff automatically with zero disk rescans:
   ```json
   {
     "bridgeVersion": "1.0.0",
     "abiVersion": "1.3",
     "packFamily": "your_pack_name",
     "uploadStage": "AFTER_SKY",
     "textureSyntax": "CUSTOM_TEXTURE",
     "supportsTerrain": true,
     "supportsVolumetric": true,
     "supportsContactShadows": true
   }
   ```
   - Use `"uploadStage": "AFTER_SKY"` if any `gbuffers_*` pass (Forward terrain, water, glass, entities, or hand) reads `albLightTex` or `albVoxelTex`.
   - Use `"uploadStage": "AFTER_BLOCK_ENTITIES"` only if **all** consumers run in `deferred*` / `composite*` passes.

3. **Include or Implement the 4,096-byte ABI (`ALB v1.3`)**:
   - Read Header 0 at texel `0` (`magic == 1001.0`, `ptCount = h0.y`, `capCount = h0.z`, `globalStrength = h0.w`), Header 1 at texel `1`, Points at `2..97` (stride 2), Capsules at `98..193` (stride 3), Voxel Meta 0 at `194`, Toroidal Origin & Feature Flags at `195`, `8×6` Screen-Tile Bitmasks at `196..243`, Global Bounding Sphere at `244`, Viewport & Shadow Tier Meta at `245`, and Top-4 Point Volumetric Weights at `246`.
   - `albVoxelTex` is a `256 × 130` `GL_R8` atlas packing 8 vertical Y-layers per byte across `4 × 2` tiles (`64 × 64 × 64` Toroidal grid) in rows `0..127` plus `4×4×4` macro-occupancy rows `128..129`.
   - Watch out for **Double-Fresnel** on water/glass passes: if your water shader already blends `mix(color.rgb, reflection.rgb, fresnel)`, pass `fresnelStrength = 1.0` when adding mirror specular into `reflection.rgb`.
   - For **GLSL `#version 120`** packs, avoid bitwise `&`/`>>`, `texelFetch`, `texture()`, `textureSize()`, and integer `clamp`/`min` (see `alb_binding_gl.glsl` for the exact `#if __VERSION__ >= 130` pattern).

---

## 5. Adding New Local Patcher Recipes

To add local patching support for another shader pack family (e.g., `photon.json` or `solas.json`) inside `Arcane Light Bridge`:

1. Create `src/main/resources/assets/arcanelight_bridge/patches/<family>.json` (or drop a hot-override JSON into `.minecraft/config/arcanelight_bridge/patches/<family>.json` without rebuilding the JAR!) following the `PatchRecipe` schema (`packFamily`, `uploadStage`, `propertiesStages`, `includesToCopy`, `rules[]` with `id`, `targetFiles`, `guardMarker`, `anchors[]` supporting `REGEX`, `LITERAL`, `BRACE_BLOCK_START`, `BRACE_BLOCK_END`, and `snippet`).
2. Register detection markers in `ShaderPackDetector.detectPackFamily(...)` (single-pass ZIP central-directory check).
3. Add `<family>` to `PATCH_RECIPES` in `build_multiloader.py` and add a synthetic round-trip test in `AnchorPatchEngineTest.java`.
4. Ensure every injected GLSL snippet obeys **Veil AST safety** (never nest a parenthesized ternary inside an arithmetic/comparison expression) and uses strict `edge0 < edge1` bounds in `smoothstep(...)`.

---

## 6. Verification & Debugging Tips

- **Milestone 0 PoC Pack**: Press **`]`** in-game → click **Generate PoC Pack** → load `ArcaneLightBridge_PoC_Test` in Iris/Oculus. A **GREEN** top-left bar verifies live `GL_RGBA32F` `magic == 1001.0`, CYAN shows active Point Light count, MAGENTA shows active Capsule Light count, and the pulse bar confirms per-frame uploads + `F3+T` reload survival.
- **Logs**: Search `logs/latest.log` for `[ArcaneLightBridge]` to verify client init, detected shader pack family/stage, and patch outcomes.
- **Automated Verification**: Run `python build_multiloader.py --clean --target all --verify` to verify NeoForge 1.21.1, Forge 1.20.1 (SRG), ASM Bytecode Link & Dedicated-Server Dist-Safety, GLSL Veil/SPIR-V/preprocessor parity, and all Java + Python unit tests.
