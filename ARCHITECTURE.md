# Arcane Light Bridge — System & Rendering Architecture (`arcanelight_bridge`)

**Version**: `1.0.0` (GPU ABI `v1.3`)  
**Targets**: Minecraft NeoForge `1.21.1` (Java 21 + Iris) & Minecraft Forge `1.20.1` (Java 17 SRG + Oculus)  
**License**: All Rights Reserved — Clean-Room Implementation (Zero Third-Party Shader Redistribution)

---

## 1. Architectural Vision & Design Invariants

**Arcane Light Bridge** (`arcanelight_bridge`) is an optional client-side lighting bridge and open Java API that delivers real-time colored **Point Lights** and continuous **3D Capsule / Beam Lights** directly into the native **Linear HDR + LabPBR + Water/Glass Reflections + Volumetric Fog** pipelines of third-party Minecraft shader packs (**Bliss v2**, **Complementary r5**, **BSL v8/v10**, **Photon v1**, **Solas v3**, and **MakeUp - Ultra Fast v9**), while enforcing five strict architectural invariants:

1. **Zero Impact on Standalone / Low-End Players**: Mods integrating with `ArcaneLightApi` remain 100% standalone. When `Arcane Light Bridge` is absent—or when Vanilla or an unpatched shader pack is active—`ArcaneLightApi.isTerrainLightingActive()` and `isVolumetricScatterActive()` return `false` in a single volatile read so host mods keep their built-in fallback lighting untouched.
2. **Zero Shader Pack Redistribution**: The mod never ships or mutates any third-party shader code. Instead, `AnchorPatchEngine` reads the user's local unmodified `.zip`/folder and generates a separate `<OriginalPackName> + ArcaneLightBridge` folder containing only clean-room GLSL includes and minimal anchor hooks.
3. **Zero Iris/Oculus Internal Mixins**: GPU data transport uses Minecraft's standard `TextureManager` bound via Iris's official `customTexture.<name>` (with `texture.<stage>.<name>` fallback) plus a decoupled `ShaderPipelineBridge` strategy (`IrisOculusBridge`) ready for Iris Aperture / Vulkan.
4. **Graphics-API-Agnostic Core (OpenGL 3.3+ Today, Vulkan 1.3 Tomorrow)**: The public Java API (`com.frierenflight.arcanelight.api.*`) contains **zero** Minecraft, JOML, OpenGL, Vulkan, or loader imports. All light and screen-tile data packs into a canonical **4,096-byte (`256 × vec4`, 16-byte aligned)** layout paired with a capability-tiered GLSL backend contract implemented for both **OpenGL 120–330+** (`alb_binding_gl.glsl`) and **Vulkan 1.3 SPIR-V** (`alb_binding_vk.glsl`).
5. **Dedicated-Server & JPMS Split-Package Safety**: All client/OpenGL classes are isolated under `com.frierenflight.arcanelight.client.*` and lazy `ClientSetup` inner classes. `com.frierenflight.arcanelight.*` shares zero packages with consumer mods such as `com.frierenflight.zoltraakcinematic.*`.

---

## 2. End-to-End System Topology (ABI v1.2)

```mermaid
flowchart TD
    subgraph PROVIDERS["Consumer Mods (Optional Soft-Depend)"]
        ZOL["Zoltraak: Cinematic Edition (Zero-GC ZoltraakLightAdapter)"]
        MODS["Third-Party Mods (Primitive & Legacy Record API)"]
    end

    subgraph CORE_API["Pure-Java 17+ Open API (com.frierenflight.arcanelight.api.*)"]
        API["ArcaneLightApi + LightCollectorSink (Zero-GC Primitive Overloads)"]
        SOA["LightStagingBuffer (Reusable SoA Arrays)"]
        LAYOUT["LightBufferLayout (CPU Frustum + 8x6 Screen-Tile Binning -> 4,096 B ABI v1.2)"]
    end

    subgraph RUNTIME["Client Runtime & GPU Backends (com.frierenflight.arcanelight.client.*)"]
        RT["ArcaneLightClientRuntime (Idle-Skip Gate + Dual-Stage Sync + ABI v1.1/v1.2 Compat)"]
        DET["Cached ActivePackDetector + ShaderPipelineBridge (Zero Per-Frame Disk I/O)"]
        VOX["VoxelOcclusionScanner (64x64x64 Toroidal 8-Y-Bit-Packed, Edge-Slice + Time-Slice 1/8)"]
        GL["GlLightBackend: Double-Buffered PBO -> albLightTex (4 KB RGBA32F) + albVoxelTex (32 KB R8)"]
        VK["Future VkLightBackend: std430 VkBuffer + 256x128 R8 Voxel Atlas (Reverse-Z / Y-Flip)"]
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
    LAYOUT -->|"4 KB Direct ByteBuffer"| GL
    VOX -->|"32 KB Direct ByteBuffer"| GL
    LAYOUT -.->|"Bit-Identical 4 KB ABI v1.2"| VK
    GL -->|"TextureManager (2 Samplers): albLightTex + albVoxelTex"| MATH
    MATH --> DEFERRED
    MATH --> FORWARD
```

---

## 3. Canonical GPU Memory Layout (`ALB ABI v1.2` — 4,096 Bytes)

All light data, spatial culling tiles, and voxel metadata pack into **one reusable native-order direct `ByteBuffer` (`4,096` bytes = `256 × vec4` = `1,024` IEEE-754 floats)** with **zero extra texture samplers**:

| Texel Index (`idx`) | Region | Stride | Count | `vec4` Field Layout | Encoding & Invariants |
| :---: | :--- | :---: | :---: | :--- | :--- |
| `0` | **Header 0** | `1` | `1` | `(magicVersion, pointCount, capsuleCount, globalStrength)` | `magicVersion = 1001.0`. 1-branch early-out if invalid or `w <= 1e-4`. |
| `1` | **Header 1** | `1` | `1` | `(shadowSteps, volumetricScale, specularScale, frameMod64)` | `frameMod64 = frameIndex & 63` seeds temporal IGN dithering. |
| `2 .. 97` | **Point Lights** | `2` | `48` | `P0 = (relPos.xyz, maxRadius)`<br>`P1 = (linRGB, signedSoftRadius)` | `P1.w > 0` = Tier-1 Primary Shadow Caster; `P1.w < 0` = Tier-2/Tier-3. |
| `98 .. 193` | **Capsule Lights** | `3` | `32` | `C0 = (relStart.xyz, maxRadius)`<br>`C1 = (relEnd.xyz, signedCoreRadius)`<br>`C2 = (linRGB, signedVolAndShadow)` | `C1.w < 0` = Void Black core; `C2.w > 0` = Tier-1 Primary Shadow; `volWeight = max(0, abs(C2.w) - 0.001)`. |
| `194` | **Voxel Meta 0** | `1` | `1` | `(camFracX, camFracY, camFracZ, voxelMode)` | `camFrac = camPos - floor(camPos)` in `double`; `w = 2.0` for ABI v1.2 Toroidal 8-Y-Bit-Packed `64×64×64`. |
| `195` | **Voxel & Feature Meta 1 (v1.2/v1.3)** | `1` | `1` | `(originModX, originModY, originModZ, featureFlags)` | `originMod = origin & 63` (`0..63`). `featureFlags`: bit 0 = `8×6` Screen-Tile Culling (auto-disabled on `RGBA16F`), bit 1 = Secondary Voxel Shadow Tier, bit 2 = Global Bounding Sphere, bit 3 (v1.3) = `4×4×4` Macro-Empty Skip, bit 4 (v1.3) = Tier-1 Adaptive Soft Penumbra Voxel Shadows. |
| `196 .. 243` | **Screen-Space Tile Bitmasks (v1.2)** | `1` | `48` | `tileIdx = 196 + ty * 8 + tx`<br>`(ptMaskLo24, ptMaskHi24, capMaskLo16, capMaskHi16)` | CPU-binned `8 × 6` bottom-up UV screen tiles. Exact 24-bit integer floats in `GL_RGBA32F` (0 extra samplers). Empty tile (`vec4(0)`) exits in 1 fetch. Bypassed by `albEvaluateMirrorReflection` so off-screen sky lights still reflect on water. |
| `244` | **Global Active Bounds (v1.2)** | `1` | `1` | `(centerRelX, centerRelY, centerRelZ, radiusSq)` | Single bounding sphere enclosing all active packed lights for instant fragment early-out even without tile culling. |
| `245` | **Viewport & Shadow Tier Meta (v1.2)** | `1` | `1` | `(invRtWidth, invRtHeight, secVoxelMaxDist, secVoxelCap)` | Supplies inverse render-target size (avoiding duplicate `viewWidth` declarations) and Tier-2 secondary DDA bounds (`28m`, cap `8`). |
| `246` | **Top-4 Point Vol Weights (v1.2)** | `1` | `1` | `(ptVolW0, ptVolW1, ptVolW2, ptVolW3)` | Granted volumetric weights for the top 4 priority point lights. |
| `247 .. 255` | **Reserved (v1.x)** | — | `9` | Zero-filled | Reserved for future Spot/Area/Ring metadata without breaking ABI. |

---

## 4. Zero-GC Ingestion, Async PBO Sync & Spatial Culling

- **Zero-GC SoA Pipeline**: `LightCollectorSink` provides backward-compatible `default` primitive overloads feeding directly into `LightStagingBuffer` (reusable primitive arrays), paired with cached `FloatBuffer` views and cached `PackConfig`—eliminating per-frame record/list allocations across `ZoltraakLightAdapter` and third-party mods.
- **Idle-Skip Upload Gate**: When no lights exist across consecutive frames, `ArcaneLightClientRuntime` skips both buffer packing and OpenGL uploads completely (`0 GL calls`, `0.00 ms` CPU).
- **Double-Buffered Async PBO**: Both `AlbFloatDataTexture` (`4 KB`) and `AlbVoxelOcclusionTexture` (`32 KB`) upload through alternating `GL_PIXEL_UNPACK_BUFFER` objects with buffer orphaning (`glBufferData(..., STREAM_DRAW)`), avoiding implicit driver stalls against in-flight fragment shaders while strictly saving/restoring `GL_PIXEL_UNPACK_BUFFER_BINDING` and `GL_UNPACK_*` state.
- **CPU Frustum Culling + `8×6` Screen-Tile Binning**: Strictly behind-camera lights beyond mirror-reflection reach (`2.4× radius`) are culled before packing; remaining lights are conservatively projected (with sub-segment splitting for long diagonal beams) onto `8×6` screen tiles inside slots `196..243`.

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
  - **Tier 1** (Primary budget `maxShadowLights`): 36-step Voxel DDA + 5m Temporally-Stable Linear View-Z Contact Shadows (Deferred).
  - **Tier 2** (Secondary local lights `< 28m`, top `8` points / `4` capsules): 26-step Voxel DDA with smooth far fade, no Contact Shadows.
  - **Tier 3** (Remaining distant/fill lights): 0 DDA steps (pure BRDF + attenuation).

---

## 7. Resilient Local Patcher, Zero-Setup Automation & Decoupled Pipeline Bridge

- **Zero-Setup Plug & Play (`AutoPatchCoordinator`)**: Automatically detects unmodified supported shader packs (and outdated ABI 1.1/1.2 packs) in-world, copies the player's existing `.txt` shader settings, patches asynchronously on a background thread, switches Iris/Oculus cleanly between frames, verifies live shader compilation (`!VanillaRenderingPipeline`) with **automatic rollback** on compile failure, and respects deliberate manual reverts.
- **4-Subsystem Live Self-Check & Virtual Test Probe (`BridgeSelfCheck` + `LiveSceneTestProbe`)**: Automatically audits Magic PBR, 3D Voxel Shadows (+ Macro-Skip / Soft Penumbra), Water/Glass Reflections, Volumetric Fog, and RGBA32F precision on load, paired with a client-only Zero-GC 8-second virtual test light rig (Multiplayer-safe, 0 server entities).
- **Structural Brace-Scope Anchors**: `AnchorPatchEngine` supports `REGEX`, `LITERAL`, `BRACE_BLOCK_START`, and `BRACE_BLOCK_END` (comment- and string-aware GLSL brace matching that skips forward declarations), preventing breakage across minor shader pack refactors.
- **External Recipe Overrides**: `PatchRecipe.loadWithExternalOverride(...)` loads custom recipes from `config/arcanelight_bridge/patches/<family>.json` before falling back to bundled JAR recipes.
- **Accurate 16-Sampler Audit & ABI Compatibility**: Audits both `albLightTex` and `albVoxelTex` (`+2` samplers). Stamped `alb_manifest.json` carries `"abiVersion": "1.3"` and explicit 4-subsystem hook flags; legacy v1.2 packs automatically keep `256×128` compatibility mode until re-patched or auto-upgraded.
- **Decoupled `ShaderPipelineBridge`**: `IrisOculusBridge` delegates through a pluggable `ShaderPipelineBridge` interface isolating public `IrisApi` v0 from legacy internal reflection (with a 20-tick fallback reload epoch) and ready for future Iris Aperture / Vulkan adapters.

For step-by-step code examples on integrating your own mod or shader pack, see [DEVELOPER_API_GUIDE.md](DEVELOPER_API_GUIDE.md).
