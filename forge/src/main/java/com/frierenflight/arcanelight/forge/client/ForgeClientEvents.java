// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.forge.client;

import com.frierenflight.arcanelight.api.LightBufferLayout;
import com.frierenflight.arcanelight.client.ArcaneLightClientRuntime;
import com.frierenflight.arcanelight.client.gui.PatcherScreen;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import org.joml.Matrix4f;

/**
 * Forge 1.20.1 client event wiring for Arcane Light Bridge (Oculus compatible).
 */
public final class ForgeClientEvents {

    public static final KeyMapping KEY_STUDIO = new KeyMapping(
            "key.arcanelight_bridge.open_studio",
            InputConstants.Type.KEYSYM,
            InputConstants.KEY_RBRACKET,
            "key.categories.arcanelight_bridge"
    );

    private static final float[] REUSABLE_MV = new float[16];
    private static final float[] REUSABLE_PROJ = new float[16];

    private ForgeClientEvents() {}

    public static void register(IEventBus modEventBus) {
        modEventBus.addListener(ForgeClientEvents::onClientSetup);
        modEventBus.addListener(ForgeClientEvents::onRegisterReloadListeners);
        modEventBus.addListener(ForgeClientEvents::onRegisterKeyMappings);

        MinecraftForge.EVENT_BUS.addListener(EventPriority.HIGH, ForgeClientEvents::onRenderLevelStage);
        MinecraftForge.EVENT_BUS.addListener(ForgeClientEvents::onClientTick);
        MinecraftForge.EVENT_BUS.addListener(ForgeClientEvents::onLevelUnload);
    }

    private static void onClientSetup(FMLClientSetupEvent event) {
        // Idempotent: also retries GL texture registration if TextureManager was unavailable earlier
        event.enqueueWork(ArcaneLightClientRuntime::initClient);
    }

    private static void onRegisterReloadListeners(net.minecraftforge.client.event.RegisterClientReloadListenersEvent event) {
        // Earliest texture registration before Oculus initializes startup shader packs
        ArcaneLightClientRuntime.initClient();
        event.registerReloadListener((net.minecraft.server.packs.resources.ResourceManagerReloadListener) rm ->
                ArcaneLightClientRuntime.invalidatePackCache());
    }

    private static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        event.register(KEY_STUDIO);
    }

    private static void onRenderLevelStage(RenderLevelStageEvent event) {
        RenderLevelStageEvent.Stage stage = event.getStage();
        if (stage == RenderLevelStageEvent.Stage.AFTER_SKY
                || stage == RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) {
            Matrix4f mv = event.getPoseStack() != null ? event.getPoseStack().last().pose() : null;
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
            ArcaneLightClientRuntime.onRenderStage(uploadStage, event.getCamera(), event.getPartialTick(), mvArr, projArr);
        }
    }

    private static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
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
