// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;

/**
 * Per-Minecraft-version client compatibility shim for Minecraft {@code 1.20.1} (Forge &amp; Fabric).
 */
public final class McClientCompat {

    private McClientCompat() {}

    @SuppressWarnings("removal")
    public static ResourceLocation resourceLocation(String namespace, String path) {
        return new ResourceLocation(namespace, path);
    }

    public static int getMinY(ClientLevel level) {
        return level.getMinBuildHeight();
    }

    /** Returns the exclusive upper build Y bound (e.g., 320 for vanilla Overworld). */
    public static int getMaxYExclusive(ClientLevel level) {
        return level.getMaxBuildHeight();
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
        graphics.blit(texture, x, y, width, height, uOffset, vOffset, uWidth, vHeight, textureWidth, textureHeight);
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
