# Arcane Light Bridge — Developer Integration Guide

This guide explains how **third-party Minecraft mod developers** (NeoForge `1.21.1` / `1.21.4`, Forge `1.20.1`, Fabric `1.20.1` / `1.21.1` / `1.21.4`, and Multi-Loader `common` modules) and **shader pack authors** can integrate cleanly with **Arcane Light Bridge** (`arcanelight_bridge` `1.2.0`, GPU **ABI v2.0**) to emit real-time Linear HDR **Point Lights**, **3D Capsule / Beam Lights**, **Directional Spot Lights**, and **Planar Area / Ring / Disc / Rect Lights** (magic circles, runes, portals, panels) with real **3D Soft Voxel Shadows**, **`6×6` World-XZ Accelerated Water & Glass Mirror Reflections**, and **Volumetric Fog**—while keeping their mod **100% optional and Dedicated-Server safe**.

---

## 1. Quick Start for Mod Developers

### 1.1 Declare Optional Soft-Dependency

Never declare `arcanelight_bridge` as a mandatory dependency unless your mod strictly requires it. Your mod should run identically for Vanilla / low-end users when `arcanelight_bridge` is not installed.

**NeoForge 1.21.1 / 1.21.4 (`META-INF/neoforge.mods.toml`)**:
```toml
[[dependencies.your_mod_id]]
modId = "arcanelight_bridge"
type = "optional"
versionRange = "[1.1.0,)"
ordering = "NONE"
side = "CLIENT"
```

**Forge 1.20.1 (`META-INF/mods.toml`)**:
```toml
[[dependencies.your_mod_id]]
modId = "arcanelight_bridge"
mandatory = false
versionRange = "[1.1.0,)"
ordering = "NONE"
side = "CLIENT"
```

> **Important (`ordering = "NONE"`)**: `ArcaneLightApi.registerProvider(...)` is 100% initialization-order independent. Always use `ordering = "NONE"` on optional dependencies so two soft-dependent mods can never trigger a NeoForge `ModSorter` `CyclePresentException` if both declare mutual `ordering = "AFTER"`.

**Fabric (`fabric.mod.json`)**:
```json
"suggests": {
  "arcanelight_bridge": ">=1.1.0"
}
```

> **Note**: `versionRange = "[1.0.0,)"` is valid only for v1.0 Point/Capsule-only callers; mods using v1.1.0+ / ABI v2.0 APIs (`LightBuilders`, `LightColor`, `LightPriority`, Spot/Area/Ring/Disc/Rect lights, or version introspection) must require `"[1.1.0,)"` (compatible with both `1.1.0` and `1.2.0+`).

**Compile-Time Dependency (Apache-2.0, API-Only JAR)**:

1. **Gradle via JitPack (Recommended — 2 lines, zero manual JARs, works on NeoForge/Forge/Fabric/Common/CI)**:
   ```groovy
   repositories {
       maven { url 'https://jitpack.io' }
   }
   dependencies {
       compileOnly 'com.github.ling-gwdgw2:Arcane-Light-Bridge-API:v1.2.0'
   }
   ```
2. **Or local API-only JAR**: add `arcanelight_bridge-api-1.2.0.jar` (built via `python build_multiloader.py --target api`) as `compileOnly`.
- Licensed under **Apache License 2.0** (free for MIT/LGPL/GPL/Apache/commercial mods; retain `LICENSE`/`NOTICE.txt` attribution).
- Contains strictly `com.frierenflight.arcanelight.api.*` (Java 17 bytecode, ~63 KB, **zero** Minecraft, NeoForge, Forge, Fabric, OpenGL, or Vulkan imports).
- All ABI v2.0 & DX additions (`LightBuilders`, `LightColor`, `LightPriority`, `addSpot`, `addArea`, `addRing`, `addDisc`, `addRect`, and simple sRGB overloads) are `default` methods or additive pure-Java classes, preserving 100% compatibility with mods compiled against `1.0.0`.

**Runtime Capability Introspection**:
```java
String apiVer = ArcaneLightApi.getApiVersion();          // "1.2.0"
String abiVer = ArcaneLightApi.getAbiVersion();          // "2.0"
boolean hasV2 = ArcaneLightApi.isAbiV20Supported();      // true (API/mod supports Spot + Area/Ring/Disc/Rect + 6x6 XZ Grid)
boolean packV2 = ArcaneLightApi.isActivePackAbiV20();    // true when active shader pack is running ABI v2.0+ (64x8)
```

---

### 1.1b Copy-Paste Soft-Depend Isolation Template (~15 Lines)

Drop this single helper into your client package so your mod runs identically whether or not Arcane Light Bridge is installed (zero `ClassNotFoundException`, 100% Dedicated-Server safe):

```java
public final class ArcaneLightHook {
    private static boolean loaded;

    public static void init(boolean isModLoaded) {
        loaded = isModLoaded;
        if (loaded) {
            Impl.register();
        }
    }

    public static boolean isTerrainActive() {
        return loaded && Impl.isTerrainActive();
    }

    // Inner class is ONLY class-loaded when loaded == true!
    private static final class Impl {
        static void register() {
            com.frierenflight.arcanelight.api.ArcaneLightApi.registerProvider((camX, camY, camZ, pt, sink) -> {
                // Zero-GC Fluent Builder with automatic sRGB -> Linear HDR conversion & Fair Priority!
                // sink.point().pos(x, y, z).radius(16f).colorSrgb(0x38D4FF).intensity(2.0f).shadow(true).emit();
            });
        }
        static boolean isTerrainActive() {
            return com.frierenflight.arcanelight.api.ArcaneLightApi.isTerrainLightingActive();
        }
    }
}
```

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
import com.frierenflight.arcanelight.api.LightCollectorSink;
import com.frierenflight.arcanelight.api.LightPriority;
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
                // Use standardized LightPriority tiers (LightBufferLayout applies distance fairness automatically!)
                double priority = LightPriority.SPELL;

                // Zero-GC primitive overload (ABI v1.2+ — zero per-frame record allocation; fluent sink.point()...emit() also available)
                sink.addPoint(
                        pos.x, pos.y + 0.5, pos.z,
                        22.0f,                                        // maxRadius (blocks)
                        SCRATCH_LIN_RGB[0], SCRATCH_LIN_RGB[1], SCRATCH_LIN_RGB[2],
                        intensity,                                    // linear HDR intensity
                        0.85f,                                        // softRadius (sphere radius)
                        true,                                         // castShadow
                        0.80f * fade,                                 // volumetricWeight
                        priority                                      // LightPriority tier (higher wins; distance-weighted by packer)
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
                        LightPriority.BEAM                            // LightPriority tier (BEAM = 220)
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
| `getApiVersion()` | Returns the semantic version of the installed public API artifact (e.g., `"1.1.0"`). |
| `getAbiVersion()` | Returns the supported GPU ABI version string (e.g., `"2.0"`). |
| `isAbiV20Supported()` | Returns `true` when this API/mod build supports ABI v2.0+ (Spot Lights, Area/Ring/Disc/Rect Lights, `6×6` World-XZ Grid). |
| `isActivePackAbiV20()` | Returns `true` when the currently active shader pack is running ABI v2.0+ (`64×8` layout), or `false` when Vanilla, unpatched, or running a legacy ABI v1.x pack. |
| `supportsSpotAndAreaLights()` | Convenience capability check (equivalent to `isAbiV20Supported()`) for Spot and Area/Ring/Disc/Rect lights. |
| `registerProvider(LightProvider provider)` | Registers a per-frame light emitter (thread-safe `CopyOnWriteArrayList`, idempotent). Exceptions thrown by one provider are isolated and will never break other providers. |
| `unregisterProvider(LightProvider provider)` | Removes a previously registered provider. |
| `setErrorHandler(BiConsumer<LightProvider, Throwable> handler)` | Installs an optional callback invoked once per faulting provider class/exception pair during `collectAll(...)`; pass `null` to restore default `System.err` diagnostic logging. |
| `clearReportedProviderErrors()` | Clears the per-provider fault suppression cache so subsequent exceptions from previously faulting providers are reported again. |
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

### `SpotLightDesc` (ABI v2.0)
```java
public record SpotLightDesc(
        double x, double y, double z,        // World-space cone apex
        float dirX, float dirY, float dirZ,  // Spotlight direction (normalized on CPU)
        float radius,                        // Maximum range in blocks (0.1 .. 512.0)
        float innerConeDeg,                  // Full-intensity inner half-angle in degrees (0 .. outerConeDeg)
        float outerConeDeg,                  // Zero-intensity outer half-angle in degrees (1.0 .. 89.5)
        float r, float g, float b,           // Linear HDR chromaticity
        float intensity,                     // Linear HDR intensity scalar (0.0 .. 32.0)
        float softRadius,                    // Emitter radius for specular & soft penumbra shadows
        float penumbraExponent,              // Cone edge falloff exponent (0.25 .. 8.0; default 1.0)
        boolean castShadow,                  // Request 3D Voxel + Contact Shadow slot
        float volumetricWeight,              // Volumetric god-ray cone weight (0.0 = off)
        double priorityScore                 // Descending sort key
)
```
Zero-GC submission: `sink.addSpot(x, y, z, dirX, dirY, dirZ, radius, innerDeg, outerDeg, r, g, b, intensity, softR, penExp, castShadow, volW, priority)`.

### `AreaLightDesc` — Unified Ring / Disc / Rect Planar Emitter (ABI v2.0)
```java
public record AreaLightDesc(
        double x, double y, double z,                 // World-space plane center
        float normalX, float normalY, float normalZ,  // Plane normal (normalized on CPU)
        float tangentX, float tangentY, float tangentZ, // Width axis for RECT (auto-orthogonalized on CPU)
        Shape shape,                                  // DISC, RING (magic circle), or RECT (portal/panel)
        float outerRadiusOrHalfW,                     // Outer radius (DISC/RING) or half-width (RECT)
        float innerRadiusOrHalfH,                     // Inner hollow radius (RING), 0 (DISC), or half-height (RECT)
        boolean doubleSided,                          // true = both sides (magic circle/portal), false = +normal only
        float maxRadius,                              // Maximum illumination distance from emitter surface
        float r, float g, float b,                    // Linear HDR chromaticity
        float intensity,                              // Linear HDR intensity scalar
        boolean castShadow,                           // Request 3D Voxel + Contact Shadow slot
        float volumetricWeight,                       // Volumetric halo weight (0.0 = off)
        double priorityScore                          // Descending sort key
)
```
Zero-GC Fluent Builders (recommended — zero positional float mixups, automatic sRGB→Linear LUT):
- `sink.point().pos(x, y, z).radius(18f).colorSrgb(0x38D4FF).intensity(2.2f).shadow(true).priority(LightPriority.SPELL).emit()`
- `sink.capsule().segment(sx, sy, sz, ex, ey, ez).radius(20f).colorSrgb(0x8855FF).intensity(2.4f).priority(LightPriority.BEAM).emit()`
- `sink.spot().pos(x, y, z).dir(dx, dy, dz).radius(24f).cone(15f, 32f).colorSrgb(0xFFCC66).intensity(3.0f).emit()`
- `sink.ring().pos(x, y, z).ring(1.8f, 1.2f).radius(16f).colorSrgb(0x40B8FF).intensity(2.2f).emit()` (also `.disc(r)` and `.rect(halfW, halfH)`)

Built-in helpers:
- **`LightColor`**: 256-entry exact IEC 61966-2-1 sRGB→Linear LUT (`LightColor.redFromSrgb(0xRRGGBB)`, `srgbByteToLinear(0..255)`, `linearToSrgbHex(...)`).
- **`LightPriority`**: Standardized tiers (`AMBIENT=10`, `TORCH=25`, `EFFECT=60`, `SPELL=120`, `BEAM=220`, `HERO=400`). `LightBufferLayout.computeFairPriority(...)` logarithmically soft-caps values above `1000` and applies smooth distance fairness beyond `max(radius, 24)` blocks so distant mods cannot starve nearby lights.
- **Fault Diagnostics**: Exceptions thrown inside a `LightProvider` are isolated and logged **once per provider/exception type** to `System.err` (zero per-frame log spam; customizable via `ArcaneLightApi.setErrorHandler(...)`).

Simple Zero-GC sRGB overloads also exist on `LightCollectorSink` (`addPoint(x, y, z, radius, srgbHex, intensity)`, `addSpot(...)`, `addRing(...)`, `addDisc(...)`, `addRect(...)`, `addCapsule(...)`), alongside the full explicit primitive helpers (`addRing`, `addDisc`, `addRect`).

---

## 3. Best Practices for Visual Quality & Performance

1. **Always Use Linear HDR Chromaticity (Gamma 2.2)**:
   - Shader packs like **Bliss** and **Complementary** operate in HDR before tonemapping. Feeding raw sRGB tints directly makes blues look pastel cyan and purples look washed-out pink. Apply `linearizeHuePreserving(r, g, b, out)` so hues stay rich and deep while triggering native shader Bloom naturally.
2. **Use Physical World-Space Fade (Not Camera-Distance Dimming)**:
   - Do **not** dim your light's `intensity` inversely with camera distance (`1 / camDist`)—otherwise walking backward from a beam will visibly dim its reflection on a lake or nearby cliff! Use `priorityScore` for camera-distance ranking, and keep `intensity` constant within `0..78%` of your cull distance (`worldDistanceFade`).
3. **Respect `castShadow` & `priorityScore` Budgets (3-Tier Shadow Policy)**:
   - Set `castShadow = true` for major lights (bosses, primary beams, large explosions, sky pillars) and `castShadow = false` for minor spam projectiles (rapid barrage bolts, small sparks).
   - Under ABI v2.0, Tier-1 primary shadow casters receive full 48-step `64×64×64` 2-level 4×4×4 Macro-Skip Voxel DDA + adaptive soft penumbra + 5m temporally-stable Contact Shadows, Tier-2 nearby secondary lights (`< 28m`, top `8` points / `4` capsules / `4` spots / `4` areas) receive 38-step Voxel DDA with smooth far fade, and Tier-3 distant/fill lights cost 0 DDA steps.
   - **Always use `LightPriority` tiers** (`AMBIENT = 10`, `TORCH = 25`, `EFFECT = 60`, `SPELL = 120`, `BEAM = 220`, `HERO = 400`, optionally scaled `0.5×–1.5×` by spell strength). Do **not** divide `priorityScore` by `distToCamera` yourself — `LightBufferLayout.computeFairPriority(...)` already applies smooth camera-distance attenuation beyond `max(radius, 24)` blocks and soft-caps values above `1000` so multi-mod scenes stay balanced.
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
     "bridgeVersion": "1.1.0",
     "abiVersion": "2.0",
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

3. **Include or Implement the 8,192-byte ABI (`ALB v2.0`, `64 × 8` `GL_RGBA32F`)**:
   - **Rows 0–3 (`Slots 0..246`)** remain 100% bit-identical to ABI v1.3: Header 0 (`0`), Header 1 (`1`), Points (`2..97`, stride 2), Capsules (`98..193`, stride 3), Voxel Meta (`194..195`), `8×6` Pt/Cap Screen-Tiles (`196..243`), Global Active Bounds (`244`), Viewport Meta (`245`), Top-4 Point Volumetric Weights (`246`).
   - **ABI v2.0 Extensions**: Header 2 (`247`: `2.0, spotCount, areaCount, extFlags`), `6×6` World-XZ Grid Meta (`248`), Global Reflection Bounds (`249`), 16 Spot Lights (`256..319`, stride 4), 16 Unified Area/Ring/Disc/Rect Lights (`320..383`, stride 4), `8×6` Extended Screen-Tiles (`384..431`), and `6×6` World-XZ Coarse Grid (`432..503`, `36 × 2 vec4`).
   - Legacy shader packs declaring `"abiVersion": "1.1"`, `"1.2"`, or `"1.3"` automatically receive a `64 × 4` (4 KB) texture so older GLSL 120 packs continue working cleanly until upgraded.
   - `albVoxelTex` is a `256 × 130` `GL_R8` atlas packing 8 vertical Y-layers per byte across `4 × 2` tiles (`64 × 64 × 64` Toroidal grid) in rows `0..127` plus `4×4×4` macro-occupancy rows `128..129`.
   - Watch out for **Double-Fresnel** on water/glass passes: if your water shader already blends `mix(color.rgb, reflection.rgb, fresnel)`, pass `fresnelStrength = 1.0` when adding mirror specular into `reflection.rgb`.
   - For **GLSL `#version 120`** packs, avoid bitwise `&`/`>>`, `texelFetch`, `texture()`, `textureSize()`, and integer `clamp`/`min` (see `alb_binding_gl.glsl` for the exact `#if __VERSION__ >= 130` pattern and `/ 8.0` UV height).

---

## 5. Adding New Local Patcher Recipes

To add local patching support for another shader pack family (e.g., `photon.json` or `solas.json`) inside `Arcane Light Bridge`:

1. Create `src/main/resources/assets/arcanelight_bridge/patches/<family>.json` (or drop a hot-override JSON into `.minecraft/config/arcanelight_bridge/patches/<family>.json` without rebuilding the JAR!) following the `PatchRecipe` schema (`packFamily`, `uploadStage`, `propertiesStages`, `includesToCopy`, `rules[]` with `id`, `targetFiles`, `guardMarker`, `anchors[]` supporting `REGEX`, `LITERAL`, `BRACE_BLOCK_START`, `BRACE_BLOCK_END`, and `snippet`).
2. Register detection markers in `ShaderPackDetector.detectPackFamily(...)` (single-pass ZIP central-directory check).
3. Add `<family>` to `PATCH_RECIPES` in `build_multiloader.py` and add a synthetic round-trip test in `AnchorPatchEngineTest.java`.
4. Ensure every injected GLSL snippet obeys **Veil AST safety** (never nest a parenthesized ternary inside an arithmetic/comparison expression) and uses strict `edge0 < edge1` bounds in `smoothstep(...)`.

---

## 6. Verification & Debugging Tips

- **Milestone 0 PoC Pack**: Press **`]`** in-game → click **PoC Pack** → load `ArcaneLightBridge_PoC_Test` in Iris/Oculus. The top-left HUD badge displays a status stripe (**GREEN** = live `64×8 GL_RGBA32F` ABI v2.0 verified with `magic == 1001.0` & `h2.x >= 1.5`, **YELLOW** = legacy ABI v1.x, **RED** = binding mismatch), four live active-light count bars (**CYAN** = Point Lights, **GOLD** = Spot Lights, **MAGENTA** = Capsule Lights, **BLUE-VIOLET** = Area/Ring Lights), and a right-hand heartbeat pulse bar confirming per-frame uploads + `F3+T` reload survival.
- **Logs**: Search `logs/latest.log` for `[ArcaneLightBridge]` to verify client init, detected shader pack family/stage, and patch outcomes.
- **Automated Verification**: Run `python build_multiloader.py --clean --target all --verify` to verify NeoForge 1.21.1, Forge 1.20.1 (SRG), ASM Bytecode Link & Dedicated-Server Dist-Safety, GLSL Veil/SPIR-V/preprocessor parity, and all Java + Python unit tests.
