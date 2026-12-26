// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.client.backend.gl;

import com.frierenflight.arcanelight.api.LightBufferLayout;
import com.frierenflight.arcanelight.backend.LightGpuBackend;
import com.frierenflight.arcanelight.client.McClientCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;

import java.nio.ByteBuffer;

/**
 * OpenGL 3.3+ GPU backend for Iris (NeoForge &amp; Fabric 1.20.1 / 1.21.1 / 1.21.4), Oculus (Forge 1.20.1), and macOS.
 * Registers BOTH {@link AlbFloatDataTexture} ({@code arcanelight_bridge:dynamic/light_data}, 64x8 ABI v2.0 / 64x4 legacy)
 * and {@link AlbVoxelOcclusionTexture} ({@code arcanelight_bridge:dynamic/voxel_data}, 256x130 R8) into
 * Minecraft's {@code TextureManager} with double-buffered PBO uploads.
 */
public final class GlLightBackend implements LightGpuBackend {

    public static final String MODID = "arcanelight_bridge";
    public static final String DYNAMIC_TEX_PATH = "dynamic/light_data";
    public static final String VOXEL_TEX_PATH = "dynamic/voxel_data";
    public static final ResourceLocation LIGHT_TEXTURE_ID =
            McClientCompat.resourceLocation(MODID, DYNAMIC_TEX_PATH);
    public static final ResourceLocation VOXEL_TEXTURE_ID =
            McClientCompat.resourceLocation(MODID, VOXEL_TEX_PATH);

    private volatile AlbFloatDataTexture texture;
    private volatile AlbVoxelOcclusionTexture voxelTexture;
    private volatile boolean registered = false;

    public GlLightBackend() {
    }

    @Override
    public String backendName() {
        AlbFloatDataTexture tex = texture;
        if (tex != null && tex.isUsingHalfFloatFallback()) {
            return "OpenGL 3.3 RGBA16F + PBO + Voxel64Y8";
        }
        return "OpenGL 3.3 RGBA32F + PBO + Voxel64Y8";
    }

    @Override
    public void registerEarly() {
        if (registered) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getTextureManager() == null) {
            return;
        }
        McClientCompat.enqueueRenderCall(() -> {
            if (!registered && mc.getTextureManager() != null) {
                if (texture == null) {
                    texture = new AlbFloatDataTexture();
                }
                if (voxelTexture == null) {
                    voxelTexture = new AlbVoxelOcclusionTexture();
                }
                // On MC 1.20.1/1.21.1 TextureManager.register() invokes load(ResourceManager);
                // on MC 1.21.4 register() no longer calls load(), so we explicitly allocate if needed.
                mc.getTextureManager().register(LIGHT_TEXTURE_ID, texture);
                mc.getTextureManager().register(VOXEL_TEXTURE_ID, voxelTexture);
                if (!texture.isAllocated()) {
                    texture.reloadTexture();
                }
                if (!voxelTexture.isAllocated()) {
                    voxelTexture.reloadTexture();
                }
                registered = true;
            }
        });
    }

    @Override
    public void onResourceReload() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getTextureManager() == null) {
            return;
        }
        McClientCompat.enqueueRenderCall(() -> {
            if (mc.getTextureManager() == null) {
                return;
            }
            if (texture == null) {
                texture = new AlbFloatDataTexture();
            }
            if (voxelTexture == null) {
                voxelTexture = new AlbVoxelOcclusionTexture();
            }
            if (!registered) {
                mc.getTextureManager().register(LIGHT_TEXTURE_ID, texture);
                mc.getTextureManager().register(VOXEL_TEXTURE_ID, voxelTexture);
                registered = true;
            }
            // Ensure both textures have valid GPU storage after F3+T across MC 1.20.1..1.21.4
            texture.reloadTexture();
            voxelTexture.reloadTexture();
        });
    }

    @Override
    public void upload(ByteBuffer directBuffer) {
        boolean isV20 = directBuffer != null && directBuffer.capacity() >= LightBufferLayout.TOTAL_BYTE_SIZE;
        upload(directBuffer, isV20);
    }

    @Override
    public void upload(ByteBuffer directBuffer, boolean abiV20) {
        if (!registered) {
            registerEarly();
        }
        AlbFloatDataTexture tex = texture;
        if (tex != null && directBuffer != null) {
            tex.upload(directBuffer, abiV20);
        }
    }

    @Override
    public void uploadVoxelGrid(ByteBuffer directVoxelBuffer, boolean includeMacroRows) {
        if (!registered) {
            registerEarly();
        }
        AlbVoxelOcclusionTexture vtex = voxelTexture;
        if (vtex != null && directVoxelBuffer != null) {
            vtex.upload(directVoxelBuffer, includeMacroRows);
        }
    }

    @Override
    public boolean isReady() {
        AlbFloatDataTexture tex = texture;
        return registered && tex != null && tex.isAllocated();
    }

    @Override
    public boolean isVoxelReady() {
        AlbVoxelOcclusionTexture vtex = voxelTexture;
        return registered && vtex != null && vtex.isAllocated();
    }

    @Override
    public boolean isHalfFloatFallback() {
        AlbFloatDataTexture tex = texture;
        return tex != null && tex.isUsingHalfFloatFallback();
    }

    @Override
    public void release() {
        AlbFloatDataTexture tex = texture;
        if (tex != null) {
            tex.clearToEmpty();
        }
        AlbVoxelOcclusionTexture vtex = voxelTexture;
        if (vtex != null) {
            vtex.clearToEmpty();
        }
    }
}
