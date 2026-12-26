# Arcane Light Bridge (`arcanelight_bridge`)

**Version `1.2.0` (GPU ABI `v2.0`) · License: Apache-2.0** — **Graphics-API-Agnostic Dynamic Point, Capsule, Spot & Planar Area/Ring/Disc/Rect Light Bridge, Real-Time 3D Voxel Soft Penumbra Shadows (`4×4×4` Macro-Skip), `6×6` World-XZ Accelerated Water/Glass Mirror Reflections, Volumetric Fog, and Zero-Setup Local Shader Pack Patcher for Minecraft (NeoForge `1.21.1` & `1.21.4` + Iris, Forge `1.20.1` + Oculus, and Fabric `1.20.1` / `1.21.1` / `1.21.4` + Iris & ModMenu)**

> **Developer & Architecture Documentation**:
> - System & Rendering Architecture (ABI v2.0 `64×8` 8 KB Buffer, Spot/Area/Ring Analytical MRP, `6×6` World-XZ Reflection Grid, Toroidal `64×64×64` Voxel Occlusion, GLSL/Vulkan Contract): **[ARCHITECTURE.md](ARCHITECTURE.md)**
> - Third-Party Mod & Shader Pack Integration Cookbook (Zero-GC Point/Capsule/Spot/Ring/Rect Examples): **[DEVELOPER_API_GUIDE.md](DEVELOPER_API_GUIDE.md)**

---

## Overview

**Arcane Light Bridge** is an optional client-side companion mod and open Pure-Java 17+ API that channels real-time colored **Point Lights**, continuous **3D Capsule / Beam Lights**, directional **Spot Lights**, and planar **Area / Ring / Disc / Rect Lights** (magic circles, runes, portals, light panels) directly into the native **Linear HDR + LabPBR + 3D Soft Voxel Shadows + Water/Glass Reflections + Volumetric Fog** pipelines of major Minecraft shader packs — with **zero shader pack redistribution** and **zero manual setup**.

- **Zero-Setup Plug & Play**: Launch Minecraft with any supported shader pack enabled — Arcane Light Bridge automatically detects it right from the **Title Screen** (or in-world), copies your existing `.txt` shader settings, patches asynchronously into a separate `<PackName> + ArcaneLightBridge` folder, switches Iris/Oculus cleanly between frames, auto-upgrades legacy ABI v1.1/v1.2/v1.3 packs to **ABI v2.0**, auto-recovers deleted patched folders if still referenced in `iris.properties`/`oculus.properties`, verifies live shader compilation with **automatic rollback** on failure, and displays a 1-line **4-Subsystem Self-Check** (`Magic ✓ | Voxel ✓ | Water ✓ | Fog ✓`) plus an 8-second client-only 4-light live test scene (Point Orb + Capsule Beam + Magic Circle Ring + Sweeping Spot Cone).
- **Zero Impact on Low-End / Vanilla Players**: 100% optional. When absent—or when Vanilla or an unpatched shader pack is active—consumer mods such as **Zoltraak: Cinematic Edition** automatically keep their built-in fallback lighting via a single volatile read.
- **Zero Shader Pack Redistribution (Legal Local Patcher)**: Users download unmodified shader packs directly from their authors. `AnchorPatchEngine` validates every anchor via dry-run and writes a separate `<PackName> + ArcaneLightBridge` directory without mutating original `.zip` archives.
- **ABI v2.0 (`64 × 8` = 8,192 B, 0 Extra Samplers)**:
  - **4 Native Light Primitives (112 max ABI slots)**: up to `48` Point Lights, `32` Capsule/Beam Lights, `16` Directional Spot Lights (inner/outer cone + penumbra exponent + volumetric god-ray cones), and `16` Unified Planar Area / Ring / Disc / Rect Lights (evaluated analytically via Most Representative Point with 0 LUT textures).
  - **`6×6` World-XZ Coarse Grid + Global Reflection Bounds (`Slot 249`)**: Cuts water & glass mirror reflection GPU cost while preserving **100% of off-screen sky reflections, multi-height water (oceans/lakes/waterfalls), and vertical glass panes**.
  - **100% Backward-Compatible Dual-Size Texture**: `AlbFloatDataTexture` dynamically binds `64×8` (8 KB) for ABI v2.0 packs and `64×4` (4 KB) for un-upgraded legacy ABI v1.x packs so existing GLSL 120 packs never break.
- **ABI v1.3+ Toroidal Voxel Shadows + `4×4×4` Macro-Empty Skip + Soft Penumbra (`albVoxelTex`)**:
  - Packs a `64 × 64 × 64` toroidal solid-block occupancy volume (8 vertical Y-layers per byte) plus a `16 × 16 × 16` (`4×4×4`-block) macro-empty skip atlas into a single **`256 × 130 GL_R8` (`33,280 B`)** texture (0 extra samplers).
  - Edge-slice toroidal rescanning + 1/8 time-slicing eliminates CPU spikes, Check-Before-Advance 2-Level DDA skips open air `2–3×` faster, and **Adaptive `2→4` Tap Static-IGN Soft Penumbra** softens Tier-1 hero spell shadows with 0% TAA flicker.
- **OpenGL 3.3+ Today, Vulkan 1.3 Tomorrow**:
  - Canonical **8,192-byte (`512 × vec4`, 16-byte aligned)** GPU layout (`ALB ABI v2.0`) featuring Zero-GC SoA light staging, Idle-Skip GL gating (`0 GL calls` when idle), Double-Buffered Async PBO uploads, CPU Frustum Culling + `8×6` Screen-Tile Bitmask binning, and double-precision camera-relative subtraction (exact at `±29,000,000` blocks).
  - Vulkan 1.3 binding (`alb_binding_vk.glsl`) shares strict **16-symbol parity** with `alb_binding_gl.glsl` (`std430 vec4 albData[512]`, Reverse-Z depth linearization, guarded NDC Y-flip).

---

## Supported Shader Packs (6 Families Built-In)

| Shader Pack Family | Pipeline Mode | Upload Stage | Features |
| :--- | :--- | :---: | :--- |
| **Bliss Shaders (v2.x)** | Deferred (`composite1.fsh`) + Translucent (`all_translucent.fsh`) + Fog (`composite3.fsh`) across Overworld, Nether & End | `AFTER_SKY` | Linear HDR LabPBR (4 light types), Soft Voxel + Contact Shadows, XZ-Grid Water/Glass Reflections, Volumetric Fog |
| **Complementary r5 (Reimagined & Unbound)** | Forward (`mainLighting.glsl`) + Water/Glass (`gbuffers_water.glsl`) + Pre-Bloom Fog (`composite1.glsl`) | `AFTER_SKY` | Forward LabPBR (4 light types), Soft Voxel Shadows, XZ-Grid Water/Glass Reflections, Volumetric Fog |
| **BSL Shaders (v8.x & v10.x)** | Forward (`forwardLighting.glsl`) + Water (`gbuffers_water.glsl`) + Composite (`composite.glsl`) | `AFTER_SKY` | Forward PBR (4 light types), Soft Voxel Shadows, XZ-Grid Water/Glass Reflections, Volumetric Fog |
| **Photon Shader (v1.x)** | Deferred (`d4_deferred_shading.fsh`) + Translucent (`gbuffers_all_translucent.fsh`) + Fog (`c1_blend_layers.fsh`) | `AFTER_SKY` | Linear HDR Deferred PBR (4 light types), Soft Voxel + Contact Shadows, XZ-Grid Water/Glass Reflections, Volumetric Fog |
| **Solas Shader (v3.x)** | Forward (`gbuffersLighting.glsl`) + Water + Composite (`composite.glsl`, all profiles LOW–ULTRA) | `AFTER_SKY` | Forward PBR (4 light types), Soft Voxel Shadows, XZ-Grid Water/Glass Reflections, Volumetric Fog |
| **MakeUp - Ultra Fast (v9.x)** | Forward (`gbuffers_basic/terrain/water`) + Fog (`composite.glsl`) | `AFTER_SKY` | Lightweight Forward PBR (4 light types), Voxel Shadows, XZ-Grid Water Reflections, Volumetric Fog |
| **Built-in PoC Pack (`ArcaneLightBridge_PoC_Test`)** | Diagnostic Verification Pack (ABI v2.0) | `AFTER_BLOCK_ENTITIES` | One-click visual verification of live `64×8 RGBA32F` (`magic 1001.0`, `ABI 2.0`), active Point/Capsule/Spot/Area bars & `F3+T` survival |

External user/pack-author recipes can also be dropped into `config/arcanelight_bridge/patches/<family>.json` without rebuilding the mod.

---

## Usage

1. Install **Arcane Light Bridge** alongside **Iris** (NeoForge `1.21.1` / `1.21.4` or Fabric `1.20.1` / `1.21.1` / `1.21.4` + Fabric API + optional ModMenu) or **Oculus** (Forge `1.20.1`), and optionally **Zoltraak: Cinematic Edition (2.0.3+)**.
2. Put any supported unmodified shader pack `.zip`/folder in `.minecraft/shaderpacks/` and select it in Iris/Oculus — **Auto-Patch & Switch** handles patching, ABI v2.0 upgrades, `.txt` settings sync, and activation automatically!
3. Press **`]`** in-game (or open **Mods → Arcane Light Bridge → Config** / **ModMenu → Arcane Light Bridge**) anytime to open **Arcane Light Bridge Studio**:
   - Inspect live **4-Subsystem Health** (`Magic ✓ | Voxel ✓ | Water ✓ | Fog ✓`) and live active counts (`P / C / S / A`), or trigger an 8-second **Test Scene** showcasing all 4 light types.
   - Manually Patch / Re-Patch / **PoC Pack** across paginated pack lists.
   - Tune GPU budgets & live toggles under **Lighting & Budget** (`Max Points/Capsules/Spots/Areas`, `Shadow Casters`, `Soft Voxel Shadows`, `Macro Voxel Skip`, `XZ Water Reflection Grid`, `Auto-Patch & Switch`, `Auto-Status Banner`, `Auto Test Probe`), persisted atomically to loader-agnostic `config/arcanelight_bridge-client.toml`.

---

## Open Mod API (Apache-2.0, API-Only JAR & Zero-GC Fluent Builders)

See **[DEVELOPER_API_GUIDE.md](DEVELOPER_API_GUIDE.md)** for Maven/JitPack setup, copy-paste soft-depend isolation, `LightColor` sRGB→Linear LUT, fair `LightPriority` tiers, dual auto-handoff, and shader pack author instructions.

**Gradle `compileOnly` (JitPack — Pure Java 17 API-Only JAR, ~63 KB, 0 dependencies)**:
```groovy
repositories { maven { url 'https://jitpack.io' } }
dependencies { compileOnly 'com.github.ling-gwdgw2:Arcane-Light-Bridge-API:v1.2.0' }
```

```java
ArcaneLightApi.registerProvider((camX, camY, camZ, partialTick, sink) -> {
    // 1. Point Light — Zero-GC Fluent Builder with automatic sRGB -> Linear HDR conversion
    sink.point().pos(x, y, z).radius(18.0f).colorSrgb(0x38D4FF).intensity(2.2f)
            .softRadius(0.65f).shadow(true).volumetric(0.70f).priority(LightPriority.SPELL).emit();

    // 2. Capsule / Beam Light — Zero-GC Fluent Builder
    sink.capsule().segment(sx, sy, sz, ex, ey, ez).radius(20.0f).coreRadius(0.35f)
            .colorSrgb(0x6688FF).intensity(2.4f).shadow(true).volumetric(0.90f).priority(LightPriority.BEAM).emit();

    // 3. Directional Spot Light (ABI v2.0, Zero-GC)
    sink.spot().pos(x, y + 2.0, z).dir(0.0f, -1.0f, 0.0f).radius(24.0f).cone(15.0f, 32.0f)
            .colorSrgb(0xFFCC66).intensity(3.0f).penumbra(1.35f).shadow(true).volumetric(1.0f).emit();

    // 4. Magic Circle Ring Light (ABI v2.0, Zero-GC — also supports .disc() and .rect())
    sink.ring().pos(x, y + 0.1, z).ring(1.8f, 1.2f).radius(16.0f)
            .colorSrgb(0x40B8FF).intensity(2.2f).shadow(true).volumetric(0.70f).emit();
});
```

---

## License & Attribution

Licensed under the **[Apache License, Version 2.0](LICENSE)** (`Copyright 2026 Aling7788565`). Free to use, integrate (`compileOnly`), modify, and redistribute in open-source or commercial mods and modpacks while retaining the `LICENSE` and `NOTICE.txt` attribution notices.

---

## Known Limitations & Hardware Notes

- **Supported Loaders & Versions**: NeoForge `1.21.1` & `1.21.4` (+ Iris `1.6+/1.8.x`), Forge `1.20.1` (+ Oculus `1.8.x`), and Fabric `1.20.1` / `1.21.1` / `1.21.4` (+ Fabric API + Iris + optional ModMenu). Client-side only (Dedicated-Server safe); **OptiFine** is not supported. Minecraft `1.21.5+` (Blaze3D `GpuTexture`) is planned for a future release.
- **API-Driven Lights Only**: Renders dynamic lights submitted through `ArcaneLightApi` (e.g., Zoltraak or third-party mods) and the built-in Test Probe—does not replace vanilla block/torch lighting.
- **Voxel Shadow Volume (`±32` blocks, 1×1×1 solid blocks)**: 3D Voxel Shadows cover a `64×64×64` volume around the camera at full-block resolution (entities and partial blocks rely on Screen-Space Contact Shadows in Deferred packs like Bliss/Photon; Forward packs disable Contact Shadows). Stationary block edits refresh smoothly via 1/8 time-slicing.
- **Point Volumetric Top-4 Cap**: Point light volumetric weights live in `Slot 246` (top `4` priority points); Capsule, Spot, and Area/Ring lights store their volumetric weights per-light without this 4-light cap.
- **`GL_RGBA16F` Driver Fallback**: On GPUs/drivers that cannot allocate `GL_RGBA32F`, the mod falls back cleanly to `GL_RGBA16F` and automatically disables bitmask-based `8×6` Screen-Tile and `6×6` World-XZ culling (retaining Global Active & Reflection Bounding Spheres in Slots `244` & `249`).
- **macOS 16-Sampler Limit**: Adds 2 samplers (`albLightTex`, `albVoxelTex`); AnchorPatchEngine audits active samplers (including `#include`d files) and warns if any fragment pass exceeds 16.

---

## Building & Verification

```bash
python tools/fetch_deps.py
python build_multiloader.py --clean --target all --test
```

Builds and verifies all **7 release JARs (`1.2.0`)**:
- **API-Only JAR** (`arcanelight_bridge-api-1.2.0.jar` + `-sources.jar`, Pure Java 17)
- **NeoForge `1.21.1`** (Java 21) & **NeoForge `1.21.4`** (Java 21)
- **Forge `1.20.1`** (Java 17 SRG-remapped)
- **Fabric `1.20.1`** (Java 17 Intermediary), **Fabric `1.21.1`** (Java 21 Intermediary), & **Fabric `1.21.4`** (Java 21 Intermediary)

Every runtime JAR is verified offline by `AlbBytecodeVerifier` (ASM 9.7.1 link + Dedicated-Server dist-safety checks against real Mojmap, SRG, and Intermediary runtime JARs), Apache-2.0 legal metadata checks, EN/TH localization parity, 16-symbol GLSL OpenGL/Vulkan contract parity, and all Python + Pure-Java unit/integration tests.
