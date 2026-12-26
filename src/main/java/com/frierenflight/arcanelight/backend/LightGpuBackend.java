// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.backend;

import java.nio.ByteBuffer;

/**
 * Pluggable GPU upload backend contract for Arcane Light Bridge.
 * Implemented by {@code GlLightBackend} (OpenGL 3.3+ Iris/Oculus) today, and designed to accept a
 * {@code VkLightBackend} (MC 26.x+ Blaze3D Vulkan / Iris Aperture std430 VkBuffer) without changing
 * any public API or lighting provider.
 */
public interface LightGpuBackend {

    /** Human-readable backend identifier (e.g., "OpenGL 3.3 RGBA32F + PBO + Voxel64Y8"). */
    String backendName();

    /** Registers GPU resources at earliest client init (before Iris/Oculus loads startup shader packs). */
    void registerEarly();

    /** Uploads the canonical direct native-order light buffer to the GPU (defaults to ABI v2.0 8 KB when capacity >= 8192). */
    void upload(ByteBuffer directBuffer);

    /**
     * Uploads the canonical direct native-order light buffer to the GPU:
     * <ul>
     *   <li>{@code abiV20 == true}: 8,192-byte ({@code 64 x 8}) ABI v2.0 layout (Points + Capsules + Spots + Area/Rings + Extended Tiles + 6x6 XZ Grid)</li>
     *   <li>{@code abiV20 == false}: 4,096-byte ({@code 64 x 4}) legacy ABI v1.x compatibility layout</li>
     * </ul>
     */
    default void upload(ByteBuffer directBuffer, boolean abiV20) {
        upload(directBuffer);
    }

    /** Uploads the 32 KB (256 x 128 R8) or 32.5 KB (256 x 130 R8 ABI v1.3+) 3D voxel occupancy atlas. */
    default void uploadVoxelGrid(ByteBuffer directVoxelBuffer) {
        uploadVoxelGrid(directVoxelBuffer, true);
    }

    /** Uploads the toroidal 3D voxel occupancy atlas, optionally including ABI v1.3+ 4x4x4 macro rows (128..129). */
    default void uploadVoxelGrid(ByteBuffer directVoxelBuffer, boolean includeMacroRows) {}

    /** Returns {@code true} if the light GPU resource is allocated and bound cleanly. */
    boolean isReady();

    /** Returns {@code true} if the 3D voxel occlusion texture is allocated and bound cleanly. */
    default boolean isVoxelReady() {
        return false;
    }

    /**
     * Returns {@code true} if the backend fell back to 16-bit half-float storage ({@code GL_RGBA16F}),
     * which lacks the 24-bit integer precision required for Screen-Tile and 6x6 World-XZ bitmasks.
     */
    default boolean isHalfFloatFallback() {
        return false;
    }

    /** Re-verifies / re-allocates GPU resources across Minecraft {@code F3+T} resource reloads (required on MC 1.21.4+). */
    default void onResourceReload() {}

    /** Releases GPU resources on shutdown / disconnect. */
    void release();
}
