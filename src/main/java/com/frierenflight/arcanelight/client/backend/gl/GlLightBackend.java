// Copyright (c) 2026 Aling7788565. All Rights Reserved.
package com.frierenflight.arcanelight.client.backend.gl;

import com.frierenflight.arcanelight.api.LightBufferLayout;
import com.frierenflight.arcanelight.backend.LightGpuBackend;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;

import java.nio.ByteBuffer;

/**
 * OpenGL 3.3+ GPU backend for Iris (NeoForge 1.21.1), Oculus (Forge 1.20.1), and macOS.
 * Registers BOTH {@link AlbFloatDataTexture} ({@code arcanelight_bridge:dynamic/light_data})
 * and {@link AlbVoxelOcclusionTexture} ({@code arcanelight_bridge:dynamic/voxel_data}) into
 * Minecraft's {@code TextureManager} with double-buffered PBO uploads.
 */
public final class GlLightBackend implements LightGpuBackend {

    public static final String MODID = "arcanelight_bridge";
    public static final String DYNAMIC_TEX_PATH = "dynamic/light_data";
    public static final String VOXEL_TEX_PATH = "dynamic/voxel_data";
    public static final ResourceLocation LIGHT_TEXTURE_ID =
            ResourceLocation.fromNamespaceAndPath(MODID, DYNAMIC_TEX_PATH);
    public static final ResourceLocation VOXEL_TEXTURE_ID =
            ResourceLocation.fromNamespaceAndPath(MODID, VOXEL_TEX_PATH);

    private volatile AlbFloatDataTexture texture;
    private volatile AlbVoxelOcclusionTexture voxelTexture;
    private final ByteBuffer empty4Kb;
    private volatile boolean registered = false;

    public GlLightBackend() {
        this.empty4Kb = LightBufferLayout.allocateReusableDirectBuffer();
        LightBufferLayout.pack(
                this.empty4Kb, null, null, 0.0, 0.0, 0.0, 0, LightBufferLayout.PackConfig.DEFAULT, false
        );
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
        Runnable doReg = () -> {
            if (!registered && mc.getTextureManager() != null) {
                if (texture == null) {
                    texture = new AlbFloatDataTexture();
                }
                if (voxelTexture == null) {
                    voxelTexture = new AlbVoxelOcclusionTexture();
                }
                // TextureManager.register() already invokes loadTexture() -> tex.load()
                mc.getTextureManager().register(LIGHT_TEXTURE_ID, texture);
                mc.getTextureManager().register(VOXEL_TEXTURE_ID, voxelTexture);
                registered = true;
            }
        };
        if (RenderSystem.isOnRenderThreadOrInit()) {
            doReg.run();
        } else {
            RenderSystem.recordRenderCall(doReg::run);
        }
    }

    @Override
    public void upload(ByteBuffer direct4KbBuffer) {
        if (!registered) {
            registerEarly();
        }
        AlbFloatDataTexture tex = texture;
        if (tex != null && direct4KbBuffer != null) {
            tex.upload(direct4KbBuffer);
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
            tex.upload(empty4Kb);
        }
    }
}
