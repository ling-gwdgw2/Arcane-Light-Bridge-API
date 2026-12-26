// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.client;

import com.frierenflight.arcanelight.api.LightBufferLayout;
import com.frierenflight.arcanelight.client.gui.PatcherScreen;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.AddClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Matrix4f;

/**
 * NeoForge {@code 1.21.4} client event wiring for Arcane Light Bridge (Iris compatible).
 * Uses {@link AddClientReloadListenersEvent} (NeoForge 21.4 replacement for {@code RegisterClientReloadListenersEvent}).
 */
public final class ArcaneLightClientEvents {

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

    private ArcaneLightClientEvents() {}

    public static void register(IEventBus modEventBus) {
        modEventBus.addListener(ArcaneLightClientEvents::onClientSetup);
        modEventBus.addListener(ArcaneLightClientEvents::onAddClientReloadListeners);
        modEventBus.addListener(ArcaneLightClientEvents::onRegisterKeyMappings);

        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, ArcaneLightClientEvents::onRenderLevelStage);
        NeoForge.EVENT_BUS.addListener(ArcaneLightClientEvents::onClientTick);
        NeoForge.EVENT_BUS.addListener(ArcaneLightClientEvents::onLevelUnload);
    }

    private static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(ArcaneLightClientRuntime::initClient);
    }

    private static void onAddClientReloadListeners(AddClientReloadListenersEvent event) {
        // Earliest render-thread texture registration before Iris loads startup shader packs
        ArcaneLightClientRuntime.initClient();
        event.addListener(RELOAD_LISTENER_ID, (ResourceManagerReloadListener) rm ->
                ArcaneLightClientRuntime.onResourceReload());
    }

    private static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        event.register(KEY_STUDIO);
    }

    private static void onRenderLevelStage(RenderLevelStageEvent event) {
        RenderLevelStageEvent.Stage stage = event.getStage();
        if (stage == RenderLevelStageEvent.Stage.AFTER_SKY
                || stage == RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) {
            float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
            Matrix4f mv = event.getModelViewMatrix();
            Matrix4f proj = event.getProjectionMatrix();
            float[] mvArr = null;
            float[] projArr = null;
            if (mv != null && proj != null) {
                mv.get(REUSABLE_MV);
                proj.get(REUSABLE_PROJ);
                mvArr = REUSABLE_MV;
                projArr = REUSABLE_PROJ;
            }
            LightBufferLayout.UploadStage uploadStage = (stage == RenderLevelStageEvent.Stage.AFTER_SKY)
                    ? LightBufferLayout.UploadStage.AFTER_SKY
                    : LightBufferLayout.UploadStage.AFTER_BLOCK_ENTITIES;
            ArcaneLightClientRuntime.onRenderStage(uploadStage, event.getCamera(), partial, mvArr, projArr);
        }
    }

    private static void onClientTick(ClientTickEvent.Post event) {
        ArcaneLightClientRuntime.onClientTick();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) return;
        while (KEY_STUDIO.consumeClick()) {
            mc.setScreen(new PatcherScreen(mc.screen));
        }
    }

    private static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            ArcaneLightClientRuntime.onLevelUnload();
        }
    }
}
