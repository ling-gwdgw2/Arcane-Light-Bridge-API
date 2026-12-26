# Arcane Light Bridge — System & Rendering Architecture (`arcanelight_bridge`)

**Version**: `1.2.0` (GPU ABI `v2.0`)  
**Targets**: Public API-Only JAR (Java 17 Maven/JitPack), NeoForge `1.21.1` & `1.21.4` (Java 21 + Iris), Forge `1.20.1` (Java 17 SRG + Oculus), and Fabric `1.20.1` / `1.21.1` / `1.21.4` (Intermediary + Iris + optional ModMenu)  
**Config**: Zero-dependency Pure-Java Flat-TOML (`config/arcanelight_bridge-client.toml`, atomic writes, 100% compatible with v1.0/v1.1 files)  
**License**: Apache License 2.0 (`Copyright 2026 Aling7788565`, attribution retained via `LICENSE` & `NOTICE.txt`) — Clean-Room Implementation (Zero Third-Party Shader Redistribution)

---

## 1. Architectural Vision & Design Invariants

**Arcane Light Bridge** (`arcanelight_bridge`) is an optional client-side lighting bridge and open Java API that delivers real-time colored **Point Lights**, continuous **3D Capsule / Beam Lights**, **Directional Spot Lights**, and **Unified Planar Area / Ring / Disc / Rect Lights** directly into the native **Linear HDR + LabPBR + Water/Glass Reflections + Volumetric Fog** pipelines of third-party Minecraft shader packs (**Bliss v2**, **Complementary r5**, **BSL v8/v10**, **Photon v1**, **Solas v3**, and **MakeUp - Ultra Fast v9**), while enforcing five strict architectural invariants:

1. **Zero Impact on Standalone / Low-End Players**: Mods integrating with `ArcaneLightApi` remain 100% standalone. When `Arcane Light Bridge` is absent—or when Vanilla or an unpatched shader pack is active—`ArcaneLightApi.isTerrainLightingActive()` and `isVolumetricScatterActive()` return `false` in a single volatile read so host mods keep their built-in fallback lighting untouched.
2. **Zero Shader Pack Redistribution**: The mod never ships or mutates any third-party shader code. Instead, `AnchorPatchEngine` reads the user's local unmodified `.zip`/folder and generates a separate `<OriginalPackName> + ArcaneLightBridge` folder containing only clean-room GLSL includes and minimal anchor hooks.
3. **Zero Iris/Oculus Internal Mixins**: GPU data transport uses Minecraft's standard `TextureManager` bound via Iris's official `customTexture.<name>` (with `texture.<stage>.<name>` fallback) plus a decoupled `ShaderPipelineBridge` strategy (`IrisOculusBridge`) ready for Iris Aperture / Vulkan.
4. **Graphics-API-Agnostic Core (OpenGL 3.3+ Today, Vulkan 1.3 Tomorrow)**: The public Java API (`com.frierenflight.arcanelight.api.*`) contains **zero** Minecraft, JOML, OpenGL, Vulkan, or loader imports and ships as a standalone Java 17 Maven/JitPack API JAR (`arcanelight-api`). All light, screen-tile, and `6×6` World-XZ grid data packs into a canonical **8,192-byte (`512 × vec4`, 16-byte aligned)** layout paired with a 16-symbol GLSL backend contract implemented for both **OpenGL 120–330+** (`alb_binding_gl.glsl`) and **Vulkan 1.3 SPIR-V** (`alb_binding_vk.glsl`).
5. **Dedicated-Server & JPMS Split-Package Safety**: All client/OpenGL classes are isolated under `com.frierenflight.arcanelight.client.*` and lazy `ClientSetup` inner classes. `com.frierenflight.arcanelight.*` shares zero packages with consumer mods such as `com.frierenflight.zoltraakcinematic.*`.

---

## 2. End-to-End System Topology (ABI v2.0)

```mermaid
flowchart TD
    subgraph PROVIDERS["Consumer Mods (Optional Soft-Depend)"]
        ZOL["Zoltraak: Cinematic Edition (Zero-GC ZoltraakLightAdapter)"]
        MODS["Third-Party Mods (Primitive & Legacy Record API)"]
    end

    subgraph CORE_API["Pure-Java 17+ Open API (com.frierenflight.arcanelight.api.*)"]
        API["ArcaneLightApi + LightCollectorSink (Zero-GC Primitive Overloads)"]
        SOA["LightStagingBuffer (Reusable SoA Arrays)"]
        LAYOUT["LightBufferLayout (CPU Frustum + 8x6 Screen-Tiles + 6x6 World-XZ Grid -> 8,192 B ABI v2.0)"]
    end

    subgraph RUNTIME["Client Runtime & GPU Backends (com.frierenflight.arcanelight.client.*)"]
        RT["ArcaneLightClientRuntime (Idle-Skip Gate + Dual-Stage Sync + ABI v1.x/v2.0 Compat)"]
        DET["Cached ActivePackDetector + ShaderPipelineBridge (Zero Per-Frame Disk I/O)"]
        VOX["VoxelOcclusionScanner (64x64x64 Toroidal 8-Y-Bit-Packed + 4x4x4 Macro-Skip, Edge-Slice + Time-Slice 1/8)"]
        GL["GlLightBackend: Double-Buffered PBO -> albLightTex (64x8 8,192 B RGBA32F) + albVoxelTex (256x130 33,280 B R8)"]
        VK["Future VkLightBackend: std430 VkBuffer (512xvec4, 8,192 B) + 256x130 R8 Voxel Atlas (Reverse-Z / Y-Flip)"]
    end

    subgraph SHADERS["Locally Patched Shader Packs (Zero Redistribution)"]
        DEFERRED["Deferred PBR Packs: Bliss v2 & Photon v1 (Deferred + Translucent + Pre-Bloom Fog)"]
        FORWARD["Forward PBR Packs: Complementary r5, BSL v8/v10, Solas v3 & MakeUp v9 (Forward + Water + Fog)"]
        MATH["Clean-Room GLSL: alb_binding_{gl,vk} + alb_eval_pbr + alb_volumetric"]
    end

    ZOL --> API
    MODS --> API
    API --> SOA
    SOA --> RT
    DET -->|"PackFamily + ABI + UploadStage"| RT
    RT --> LAYOUT
    RT --> VOX
    LAYOUT -->|"8,192 B Direct ByteBuffer"| GL
    VOX -->|"33,280 B Direct ByteBuffer"| GL
    LAYOUT -.->|"Bit-Identical 8,192 B ABI v2.0"| VK
    GL -->|"TextureManager (2 Samplers): albLightTex + albVoxelTex"| MATH
    MATH --> DEFERRED
    MATH --> FORWARD
```

---

## 3. Canonical GPU Memory Layout (`ALB ABI v2.0` — 8,192 Bytes / `64 × 8` `vec4`)

All light data, screen-tile culling masks, `6×6` World-XZ reflection grid masks, and voxel metadata pack into **one reusable native-order direct `ByteBuffer` (`8,192` bytes = `512 × vec4` = `2,048` IEEE-754 floats)** with **zero extra texture samplers** (while keeping `Slots 0..255` 100% bit-identical to ABI v1.3 and dynamically uploading `64×4` for un-upgraded legacy v1.x packs):

| Texel Index (`idx`) | Region | Stride | Count | `vec4` Field Layout | Encoding & Invariants |
| :---: | :--- | :---: | :---: | :--- | :--- |
| `0` | **Header 0** | `1` | `1` | `(magicVersion, pointCount, capsuleCount, globalStrength)` | `magicVersion = 1001.0`. 1-branch early-out if invalid or `w <= 1e-4`. |
| `1` | **Header 1** | `1` | `1` | `(shadowSteps, volumetricScale, specularScale, frameMod64)` | `frameMod64 = frameIndex & 63`. |
| `2 .. 97` | **Point Lights** | `2` | `48` | `P0 = (relPos.xyz, maxRadius)`<br>`P1 = (linRGB, signedSoftRadius)` | `P1.w > 0` = Tier-1 Shadow; `(-48, 0)` = Tier-2; `<-48` = `castShadow==false` (`-64` offset). |
| `98 .. 193` | **Capsule Lights** | `3` | `32` | `C0 = (relStart.xyz, maxRadius)`<br>`C1 = (relEnd.xyz, signedCoreRadius)`<br>`C2 = (linRGB, signedVolAndShadow)` | `C1.w < 0` = Void Black core; `C2.w` uses identical Tier-1 / Tier-2 / `-64` `castShadow==false` contract. |
| `194` | **Voxel Meta 0** | `1` | `1` | `(camFracX, camFracY, camFracZ, voxelMode)` | `camFrac = camPos - floor(camPos)` in `double`; `w = 2.0` for Toroidal `64×64×64`. |
| `195` | **Voxel & Feature Meta 1** | `1` | `1` | `(originModX, originModY, originModZ, featureFlags)` | `originMod = origin & 63`. Bits: `0`=Screen-Tile, `1`=Sec Voxel, `2`=Global Bounds, `3`=Macro-Skip, `4`=Soft Penumbra, `5` (v2.0)=Spot/Area active, `6` (v2.0)=`6×6` XZ Grid active, `7` (v2.0)=Extended Tiles active. |
| `196 .. 243` | **Screen-Tile Bitmasks (Pt/Cap)** | `1` | `48` | `tileIdx = 196 + ty * 8 + tx`<br>`(ptMaskLo24, ptMaskHi24, capMaskLo16, capMaskHi16)` | CPU-binned `8 × 6` bottom-up UV screen tiles. Auto-disabled on `RGBA16F`. |
| `244` | **Global Active Bounds** | `1` | `1` | `(centerRelX, centerRelY, centerRelZ, radiusSq)` | Single bounding sphere enclosing all 4 active light types for direct lighting early-out. |
| `245` | **Viewport & Shadow Tier Meta** | `1` | `1` | `(invRtWidth, invRtHeight, secVoxelMaxDist, secVoxelCap)` | Inverse render-target size and Tier-2 secondary DDA bounds (`28m`, cap `8`). |
| `246` | **Top-4 Point Vol Weights** | `1` | `1` | `(ptVolW0, ptVolW1, ptVolW2, ptVolW3)` | Granted volumetric weights for top 4 priority point lights. |
| `247` | **ABI v2.0 Header 2** | `1` | `1` | `(abiVersion=2.0, spotCount, areaCount, extFlags)` | `x == 2.0` signals ABI v2.0 `64×8` layout. |
| `248` | **`6×6` World-XZ Grid Meta (v2.0)** | `1` | `1` | `(gridOriginRelX, gridOriginRelZ, invCellSize, 6.0)` | Camera-centered XZ bounds (`±48..±192` blocks, adaptive cell size `16..64` blocks). |
| `249` | **Global Reflection Bounds (v2.0)** | `1` | `1` | `(reflCenterRel.xyz, reflRadiusSq)` | Expanded (`2.2×/2.4×`) sphere giving `albEvaluateMirrorReflection` a 1-fetch early-out even on `RGBA16F`. |
| `250 .. 255` | **Reserved Header Tail** | — | `6` | Zero-filled | Reserved for v2.x metadata. |
| `256 .. 319` | **Spot Lights (v2.0)** | `4` | `16` | `S0=(posRel, maxR)`, `S1=(dir, cosOuter)`<br>`S2=(linRGB, shadowVol)`, `S3=(cosInner, softR, penExp, sinOuter)` | Tight cone bounding sphere for frustum/tile culling; volumetric god-ray cone + soft shadows. |
| `320 .. 383` | **Area/Ring/Disc/Rect (v2.0)** | `4` | `16` | `A0=(centerRel, maxR)`, `A1=(norm, ±outerOrHalfW)`<br>`A2=(linRGB, shadowVol)`, `A3=(tan, shapeParam)` | `A1.w > 0` double-sided, `< 0` single-sided; `A3.w == 0` Disc, `> 0` Ring (`innerR`), `< 0` Rect (`-halfH`). |
| `384 .. 431` | **Extended Screen-Tiles (v2.0)** | `1` | `48` | `tileIdx = 384 + ty * 8 + tx`<br>`(spotMask16, areaMask16, 0, 0)` | CPU-binned `8 × 6` screen tiles for Spot & Area/Ring lights. |
| `432 .. 503` | **`6×6` World-XZ Coarse Grid (v2.0)** | `2` | `36` | `cell0 = (ptLo, ptHi, capLo, capHi)`<br>`cell1 = (spot16, area16, 0, 0)` | Exact 1-bit-per-light for all 112 lights across water (all heights) and vertical glass panes, preserving 100% of off-screen sky reflections. |
| `504 .. 511` | **Reserved Buffer Tail** | — | `8` | Zero-filled | Reserved for v2.x extensions. |

---

## 4. Zero-GC Ingestion, Async PBO Sync & Spatial Culling

- **Zero-GC SoA Pipeline**: `LightCollectorSink` provides backward-compatible `default` primitive overloads feeding directly into `LightStagingBuffer` (reusable primitive arrays), paired with cached `FloatBuffer` views and cached `PackConfig`—eliminating per-frame record/list allocations across `ZoltraakLightAdapter` and third-party mods.
- **Idle-Skip Upload Gate**: When no lights exist across consecutive frames, `ArcaneLightClientRuntime` skips both buffer packing and OpenGL uploads completely (`0 GL calls`, `0.00 ms` CPU).
- **Double-Buffered Async PBO**: Both `AlbFloatDataTexture` (`64×8`, `8,192 B`; `64×4` / `4,096 B` for legacy ABI v1.x packs) and `AlbVoxelOcclusionTexture` (`256×130`, `33,280 B`; `256×128` / `32,768 B` for legacy ABI v1.2 packs) upload through alternating `GL_PIXEL_UNPACK_BUFFER` objects with buffer orphaning (`glBufferData(..., STREAM_DRAW)`), avoiding implicit driver stalls against in-flight fragment shaders while strictly saving/restoring `GL_PIXEL_UNPACK_BUFFER_BINDING` and `GL_UNPACK_*` state.
- **CPU Frustum Culling + `8×6` Screen-Tile Binning + `6×6` World-XZ Grid**: Strictly behind-camera lights beyond mirror-reflection reach (`2.4× radius`) are culled before packing; remaining lights are conservatively projected (with sub-segment splitting for long diagonal beams) onto `8×6` screen tiles inside slots `196..243` (Point/Capsule) and Extended Tiles `384..431` (Spot/Area), while all 112 lights are binned into the `6×6` World-XZ Coarse Grid in slots `432..503` for water/glass mirror reflections.

---

## 5. Toroidal 8-Y-Bit-Packed `64 × 64 × 64` Voxel Occlusion + `4×4×4` Macro-Empty Skip (`albVoxelTex`)

- **8-Y-Bits-Per-Byte Packing + `4×4×4` Macro Atlas (`256 × 130 GL_R8` = 33,280 B)**: Rows `0..127` (`32 KB`) pack 8 vertical Y-layers per byte across `4 × 2` tiles of `64 × 64` X-Z slabs. Rows `128..129` (`+512 B`, **0 extra samplers**) pack a `16 × 16 × 16` (`4×4×4`-block) toroidal macro-occupancy bitmask (`8` macro-Y layers per byte, rebuilt sequentially on CPU in `~0.015 ms` only when dirty). Legacy un-repatched ABI v1.2 packs automatically receive `256 × 128` (`32 KB`) so GLSL 120 UV lookups remain 100% exact.
- **Toroidal Ring-Buffer Scanner (`VoxelOcclusionScanner`)**: Maps world blocks via `(wx & 63, wy & 63, wz & 63)`. Walking across a block boundary rescans **only the newly entered edge slices** (~32–64× less CPU work than full rescan). When stationary, dynamic block edits refresh smoothly via **1/8 time-slicing** (8 Y-layers every 2 frames) with zero frame spikes.
- **Check-Before-Advance 2-Level Hierarchical 3D DDA**: Both `albVoxelShadowV13` and `albVolumetricVoxelVisV13` pair a **Macro Register Cache (`mCacheKey`)** with a **Y-Slab Register Cache (`cacheKey`)**—jumping empty `4×4×4` air cells in 1 iteration (`2–3×` fewer open-air steps) while incurring 0 extra macro fetches inside occupied cells.
- **Adaptive 2→4 Tap Static-IGN Soft Penumbra (Tier-1 Hero Casters)**: Top-3 Point and Top-2 Capsule Tier-1 casters (`softRadius > 0.15`, `1.2m..22m`) probe 2 opposing rotated disk points (`Static IGN`, `frame = 0.0` → 0% 60 Hz TAA flicker), early-outing on ~90% of pixels and refining to 4 taps strictly on penumbra edges (live toggleable in Patcher Studio).

---

## 6. Capability-Tiered GLSL Contract & Shading Policy

All lighting math (`alb_eval_pbr.glsl`, `alb_volumetric.glsl`) remains 100% backend-agnostic and Veil-AST safe. Backend specifics live strictly inside `alb_binding_gl.glsl` (GLSL 120 exact power-of-2 math + GLSL 130+ native bitwise fast-path) and `alb_binding_vk.glsl` (Vulkan 1.3 `std430` + Reverse-Z + Y-flip):

- **Peak-Channel Radiance Cutoff**: Skips invisible grazing/distant lights (`max(rgb) * atten * max(N·L, 0.08) < 0.0015`) *before* launching DDA—uniform across red, green, blue, and violet magic.
- **3-Tier Shadow Policy**:
  - **Tier 1** (Primary budget `maxShadowLights`): `48-step` 2-level `4×4×4` Macro-Skip Voxel DDA + Adaptive Soft Penumbra + `5m` Temporally-Stable Linear View-Z Contact Shadows (Deferred).
  - **Tier 2** (Secondary local lights `< 28m`, top `8` points / `4` capsules / `4` spots / `4` areas): `38-step` Voxel DDA with smooth far fade, no Contact Shadows (`36-step` Voxel DDA is used for Mirror Reflection passes).
  - **Tier 3** (Remaining distant/fill lights): 0 DDA steps (pure BRDF + attenuation).

---

## 7. Resilient Local Patcher, Zero-Setup Automation & Decoupled Pipeline Bridge

- **Zero-Setup Plug & Play (`AutoPatchCoordinator`)**: Automatically detects unmodified supported shader packs (and outdated ABI `1.1`/`1.2`/`1.3` packs) from both the **Title Screen** and **in-world**, copies the player's existing `.txt` shader settings, patches/upgrades asynchronously on a background thread to ABI `"2.0"`, switches Iris/Oculus cleanly between frames, auto-recovers missing patched folders, verifies live shader compilation (`!VanillaRenderingPipeline`) with **automatic rollback** on compile failure, and respects deliberate manual reverts.
- **4-Subsystem Live Self-Check & Virtual Test Probe (`BridgeSelfCheck` + `LiveSceneTestProbe`)**: Automatically audits Magic PBR, 3D Voxel Shadows (+ Macro-Skip / Soft Penumbra), Water/Glass Reflections, Volumetric Fog, and RGBA32F precision on load, paired with a client-only Zero-GC 8-second virtual test light rig (Multiplayer-safe, 0 server entities).
- **Structural Brace-Scope Anchors**: `AnchorPatchEngine` supports `REGEX`, `LITERAL`, `BRACE_BLOCK_START`, and `BRACE_BLOCK_END` (comment- and string-aware GLSL brace matching that skips forward declarations), preventing breakage across minor shader pack refactors.
- **External Recipe Overrides**: `PatchRecipe.loadWithExternalOverride(...)` loads custom recipes from `config/arcanelight_bridge/patches/<family>.json` before falling back to bundled JAR recipes.
- **Accurate 16-Sampler Audit & ABI Compatibility**: Audits both `albLightTex` and `albVoxelTex` (`+2` samplers). Stamped `alb_manifest.json` carries `"abiVersion": "2.0"` and explicit 4-subsystem hook flags; legacy ABI `1.1`/`1.2`/`1.3` packs automatically retain `64×4` light buffer (and `256×128` voxel atlas for v1.2) compatibility mode until re-patched or auto-upgraded to `"2.0"`.
- **Decoupled `ShaderPipelineBridge`**: `IrisOculusBridge` delegates through a pluggable `ShaderPipelineBridge` interface isolating public `IrisApi` v0 from legacy internal reflection (with a 20-tick fallback reload epoch) and ready for future Iris Aperture / Vulkan adapters.

For step-by-step code examples on integrating your own mod or shader pack, see [DEVELOPER_API_GUIDE.md](DEVELOPER_API_GUIDE.md).
