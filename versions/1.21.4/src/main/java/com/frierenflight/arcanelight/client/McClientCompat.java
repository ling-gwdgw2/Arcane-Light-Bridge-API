// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;

/**
 * Per-Minecraft-version client compatibility shim for Minecraft {@code 1.21.4} (NeoForge &amp; Fabric).
 *
 * <p>Note: in Minecraft 1.21.2+, {@code LevelHeightAccessor.getMaxY()} is <b>inclusive</b>
 * (e.g. {@code 319} for the Overworld), so {@link #getMaxYExclusive(ClientLevel)} returns
 * {@code level.getMaxY() + 1} to preserve exact exclusive loop bounds in {@link VoxelOcclusionScanner}.
 */
public final class McClientCompat {

    private McClientCompat() {}

    public static ResourceLocation resourceLocation(String namespace, String path) {
        return ResourceLocation.fromNamespaceAndPath(namespace, path);
    }

    public static int getMinY(ClientLevel level) {
        return level.getMinY();
    }

    /** Returns the exclusive upper build Y bound (e.g., 320 for vanilla Overworld). */
    public static int getMaxYExclusive(ClientLevel level) {
        return level.getMaxY() + 1;
    }

    public static void blitTexture(
            GuiGraphics graphics,
            ResourceLocation texture,
            int x, int y,
            int width, int height,
            float uOffset, float vOffset,
            int uWidth, int vHeight,
            int textureWidth, int textureHeight
    ) {
        graphics.blit(
                RenderType::guiTextured,
                texture,
                x, y,
                uOffset, vOffset,
                width, height,
                uWidth, vHeight,
                textureWidth, textureHeight
        );
    }

    public static void enqueueRenderCall(Runnable task) {
        if (task == null) {
            return;
        }
        if (RenderSystem.isOnRenderThread()) {
            task.run();
        } else {
            RenderSystem.recordRenderCall(task::run);
        }
    }
}
