// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.fabric.client;

import com.frierenflight.arcanelight.api.LightBufferLayout;
import com.frierenflight.arcanelight.client.ArcaneLightClientRuntime;
import com.frierenflight.arcanelight.client.McClientCompat;
import com.frierenflight.arcanelight.client.gui.PatcherScreen;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;
import org.joml.Matrix4f;

/**
 * Fabric {@code 1.21.1} &amp; {@code 1.21.4} client event wiring for Arcane Light Bridge (Iris + Sodium compatible).
 *
 * <p>Uses {@link WorldRenderEvents#AFTER_SETUP} for {@code AFTER_SKY} uploads (immediately after
 * {@code Camera.setup()} &amp; frustum build, before terrain/sky/deferred passes) and
 * {@link WorldRenderEvents#AFTER_ENTITIES} for {@code AFTER_BLOCK_ENTITIES} (PoC / legacy ABI packs).
 */
public final class FabricClientEvents {

    public static final KeyMapping KEY_STUDIO = new KeyMapping(
            "key.arcanelight_bridge.open_studio",
            InputConstants.Type.KEYSYM,
            InputConstants.KEY_RBRACKET,
            "key.categories.arcanelight_bridge"
    );

    private static final ResourceLocation RELOAD_LISTENER_ID =
            McClientCompat.resourceLocation("arcanelight_bridge", "pack_cache_reload");

    private static final float[] REUSABLE_MV = new float[16];
    private static final float[] REUSABLE_PROJ = new float[16];
    private static ClientLevel lastObservedLevel;

    private FabricClientEvents() {}

    public static void register() {
        KeyBindingHelper.registerKeyBinding(KEY_STUDIO);

        // Earliest render-thread texture registration & F3+T survival before Iris loads shader packs
        ResourceManagerHelper.get(PackType.CLIENT_RESOURCES).registerReloadListener(
                new SimpleSynchronousResourceReloadListener() {
                    @Override
                    public ResourceLocation getFabricId() {
                        return RELOAD_LISTENER_ID;
                    }

                    @Override
                    public void onResourceManagerReload(ResourceManager resourceManager) {
                        ArcaneLightClientRuntime.onResourceReload();
                    }
                }
        );

        ClientLifecycleEvents.CLIENT_STARTED.register(mc -> ArcaneLightClientRuntime.initClient());
        ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> ArcaneLightClientRuntime.onLevelUnload());

        WorldRenderEvents.AFTER_SETUP.register(ctx ->
                dispatchRenderStage(LightBufferLayout.UploadStage.AFTER_SKY, ctx));
        WorldRenderEvents.AFTER_ENTITIES.register(ctx ->
                dispatchRenderStage(LightBufferLayout.UploadStage.AFTER_BLOCK_ENTITIES, ctx));

        ClientTickEvents.END_CLIENT_TICK.register(FabricClientEvents::onEndClientTick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            if (client != null) {
                client.execute(() -> {
                    lastObservedLevel = null;
                    ArcaneLightClientRuntime.onLevelUnload();
                });
            }
        });
    }

    private static void dispatchRenderStage(LightBufferLayout.UploadStage stage, WorldRenderContext ctx) {
        if (ctx == null) {
            return;
        }
        float partial = ctx.tickCounter() != null
                ? ctx.tickCounter().getGameTimeDeltaPartialTick(false)
                : 0.0f;
        Matrix4f mv = ctx.positionMatrix();
        if (mv == null && ctx.matrixStack() != null) {
            mv = ctx.matrixStack().last().pose();
        }
        Matrix4f proj = ctx.projectionMatrix();
        float[] mvArr = null;
        float[] projArr = null;
        if (mv != null && proj != null) {
            mv.get(REUSABLE_MV);
            proj.get(REUSABLE_PROJ);
            mvArr = REUSABLE_MV;
            projArr = REUSABLE_PROJ;
        }
        ArcaneLightClientRuntime.onRenderStage(stage, ctx.camera(), partial, mvArr, projArr);
    }

    private static void onEndClientTick(Minecraft mc) {
        ClientLevel currentLevel = mc != null ? mc.level : null;
        if (lastObservedLevel != null && currentLevel != lastObservedLevel) {
            ArcaneLightClientRuntime.onLevelUnload();
        }
        lastObservedLevel = currentLevel;

        ArcaneLightClientRuntime.onClientTick();
        if (mc == null || mc.player == null) {
            return;
        }
        while (KEY_STUDIO.consumeClick()) {
            mc.setScreen(new PatcherScreen(mc.screen));
        }
    }
}
