# Arcane Light Bridge (`arcanelight_bridge`)

**Graphics-API-Agnostic Dynamic Point & Capsule Light Bridge, Real-Time 3D Voxel Soft Penumbra Shadows (`4×4×4` Macro-Skip), Water/Glass Mirror Reflections, Volumetric Fog, and Zero-Setup Local Shader Pack Patcher for Minecraft (NeoForge 1.21.1 + Iris & Forge 1.20.1 + Oculus)**

> **Developer & Architecture Documentation**:
> - System & Rendering Architecture (ABI v1.3, Toroidal `64×64×64` Voxel Occlusion, `4×4×4` Macro-Skip, GLSL/Vulkan Contract): **[ARCHITECTURE.md](ARCHITECTURE.md)**
> - Third-Party Mod & Shader Pack Integration Cookbook: **[DEVELOPER_API_GUIDE.md](DEVELOPER_API_GUIDE.md)**

---

## Overview

**Arcane Light Bridge** is an optional client-side companion mod and open Pure-Java 17+ API that channels real-time colored **Point Lights** and continuous **3D Capsule / Beam Lights** directly into the native **Linear HDR + LabPBR + 3D Soft Voxel Shadows + Water/Glass Reflections + Volumetric Fog** pipelines of major Minecraft shader packs — with **zero shader pack redistribution** and **zero manual setup**.

- **Zero-Setup Plug & Play**: Launch Minecraft with any supported shader pack enabled — Arcane Light Bridge automatically detects it right from the **Title Screen** (or in-world), copies your existing `.txt` shader settings, patches asynchronously into a separate `<PackName> + ArcaneLightBridge` folder, switches Iris/Oculus cleanly between frames, auto-upgrades legacy ABI v1.1/v1.2 packs to ABI v1.3, auto-recovers deleted patched folders if still referenced in `iris.properties`/`oculus.properties`, verifies live shader compilation with **automatic rollback** on failure, and displays a 1-line **4-Subsystem Self-Check** (`Magic ✓ | Voxel ✓ | Water ✓ | Fog ✓`) plus an 8-second client-only live test scene.
- **Zero Impact on Low-End / Vanilla Players**: 100% optional. When absent—or when Vanilla or an unpatched shader pack is active—consumer mods such as **Zoltraak: Cinematic Edition** automatically keep their built-in fallback lighting via a single volatile read.
- **Zero Shader Pack Redistribution (Legal Local Patcher)**: Users download unmodified shader packs directly from their authors. `AnchorPatchEngine` validates every anchor via dry-run and writes a separate `<PackName> + ArcaneLightBridge` directory without mutating original `.zip` archives.
- **ABI v1.3 Toroidal Voxel Shadows + `4×4×4` Macro-Empty Skip + Soft Penumbra (`albVoxelTex`)**:
  - Packs a `64 × 64 × 64` toroidal solid-block occupancy volume (8 vertical Y-layers per byte) plus a `16 × 16 × 16` (`4×4×4`-block) macro-empty skip atlas into a single **`256 × 130 GL_R8` (`33,280 B`)** texture (0 extra samplers; auto-falls back to `256 × 128` for legacy ABI v1.2 packs).
  - Edge-slice toroidal rescanning + 1/8 time-slicing eliminates CPU spikes, Check-Before-Advance 2-Level DDA skips open air `2–3×` faster, and **Adaptive `2→4` Tap Static-IGN Soft Penumbra** softens Tier-1 hero spell shadows with 0% TAA flicker.
- **OpenGL 3.3+ Today, Vulkan 1.3 Tomorrow**:
  - Canonical **4,096-byte (`256 × vec4`, 16-byte aligned)** GPU layout (`ALB ABI v1.3`) featuring Zero-GC SoA light staging, Idle-Skip GL gating (`0 GL calls` when idle), Double-Buffered Async PBO uploads, CPU Frustum Culling + `8×6` Screen-Tile Bitmask binning (inside the same 4 KB buffer, 0 extra samplers), and double-precision camera-relative subtraction (exact at `±29,000,000` blocks).
  - OpenGL backend (`GlLightBackend`) registers `arcanelight_bridge:dynamic/light_data` (`64 × 4 GL_RGBA32F`) and `arcanelight_bridge:dynamic/voxel_data` (`256 × 130 GL_R8`) through Minecraft's `TextureManager` (survives `F3+T`, zero Iris/Oculus internal Mixins, full GLSL 120/130/330+ & macOS GL 3.3 compatibility).
  - Vulkan 1.3 binding (`alb_binding_vk.glsl`) shares strict 13-symbol parity with `alb_binding_gl.glsl` (`std430` storage buffers, Reverse-Z depth linearization, NDC Y-flip) so 100% of the PBR, Voxel Shadow, Mirror Reflection, and Volumetric GLSL math carries straight to Blaze3D Vulkan / Iris Aperture.

---

## Supported Shader Packs (6 Families Built-In)

| Shader Pack Family | Pipeline Mode | Upload Stage | Features |
| :--- | :--- | :---: | :--- |
| **Bliss Shaders (v2.x)** | Deferred (`composite1.fsh`) + Translucent (`all_translucent.fsh`) + Fog (`composite3.fsh`) across Overworld, Nether & End | `AFTER_SKY` | Linear HDR LabPBR, ABI v1.3 Soft Voxel + Contact Shadows, Water/Glass Mirror Reflections, Volumetric Fog |
| **Complementary r5 (Reimagined & Unbound)** | Forward (`mainLighting.glsl`) + Water/Glass (`gbuffers_water.glsl`) + Pre-Bloom Fog (`composite1.glsl`) | `AFTER_SKY` | Forward LabPBR (terrain/mobs/hand), ABI v1.3 Soft Voxel Shadows, Water/Glass Reflections, Volumetric Fog |
| **BSL Shaders (v8.x & v10.x)** | Forward (`forwardLighting.glsl`) + Water (`gbuffers_water.glsl`) + Composite (`composite.glsl`) | `AFTER_SKY` | Forward PBR, ABI v1.3 Soft Voxel Shadows, Water/Glass Reflections, Volumetric Fog |
| **Photon Shader (v1.x)** | Deferred (`d4_deferred_shading.fsh`) + Translucent (`gbuffers_all_translucent.fsh`) + Fog (`c1_blend_layers.fsh`) | `AFTER_SKY` | Linear HDR Deferred PBR, ABI v1.3 Soft Voxel + Contact Shadows, Water/Glass Reflections, Volumetric Fog |
| **Solas Shader (v3.x)** | Forward (`gbuffersLighting.glsl`) + Water + Composite (`composite1.glsl`) | `AFTER_SKY` | Forward PBR, ABI v1.3 Soft Voxel Shadows, Water/Glass Reflections, Volumetric Fog |
| **MakeUp - Ultra Fast (v9.x)** | Forward (`gbuffers_basic/terrain/water`) + Fog (`composite.glsl`) | `AFTER_SKY` | Lightweight Forward PBR, ABI v1.3 Voxel Shadows, Water Reflections, Volumetric Fog |
| **Built-in PoC Pack (`ArcaneLightBridge_PoC_Test`)** | Diagnostic Verification Pack | `AFTER_BLOCK_ENTITIES` | One-click visual verification of live `RGBA32F` (`magic 1001.0`), active Point/Capsule counts & `F3+T` reload survival |

External user/pack-author recipes can also be dropped into `config/arcanelight_bridge/patches/<family>.json` without rebuilding the mod.

---

## Usage

1. Install **Arcane Light Bridge** alongside **Iris** (NeoForge `1.21.1`) or **Oculus** (Forge `1.20.1`) and optionally **Zoltraak: Cinematic Edition (2.0.3+)**.
2. Put any supported unmodified shader pack `.zip`/folder in `.minecraft/shaderpacks/` and select it in Iris/Oculus — **Auto-Patch & Switch** handles patching, `.txt` settings sync, and activation automatically!
3. Press **`]`** in-game (or open **Mods → Arcane Light Bridge → Config**) anytime to open **Arcane Light Bridge Studio**:
   - Inspect live **4-Subsystem Health** (`Magic ✓ | Voxel ✓ | Water ✓ | Fog ✓`) or trigger an 8-second **Test Scene** probe.
   - Manually Patch / Re-Patch / Generate PoC Pack across paginated pack lists.
   - Tune GPU budgets & live toggles under **Lighting & Budget** (`Soft Voxel Shadows`, `Macro Voxel Skip`, `Auto-Patch & Switch`, `Auto-Status Banner`, `Max Active Points/Capsules`, `Shadow Casters`, `Volumetric Scale`, `Specular Scale`).

---

## Open Mod API (Zero-GC Example)

See **[DEVELOPER_API_GUIDE.md](DEVELOPER_API_GUIDE.md)** for full soft-depend isolation, Linear HDR gamma-2.2 helper, dual auto-handoff, and shader pack author instructions.

```java
ArcaneLightApi.registerProvider((camX, camY, camZ, partialTick, sink) -> {
    // Zero-GC primitive overloads (legacy PointLightDesc / CapsuleLightDesc records also supported)
    sink.addPoint(
            x, y, z, 18.0f,
            0.10f, 0.52f, 1.00f, 1.8f,
            0.65f, true, 0.70f, 50.0
    );
    sink.addCapsule(
            startX, startY, startZ, endX, endY, endZ,
            20.0f, 0.35f,
            0.09f, 0.32f, 1.00f, 2.0f,
            false, true, 0.90f, 100.0
    );
});
```

---

## Building & Verification

```bash
python build_multiloader.py --clean --target all --test
```

Builds and verifies both **NeoForge 1.21.1** (Java 21) and **Forge 1.20.1** (Java 17 SRG-remapped) JARs, including ASM bytecode link & dist-safety checks, EN/TH localization parity, GLSL OpenGL/Vulkan contract parity, and all Python + Pure-Java unit/integration tests.
