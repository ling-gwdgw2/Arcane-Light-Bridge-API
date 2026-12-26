// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight;

import com.frierenflight.arcanelight.config.ArcaneLightConfig;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.loading.FMLEnvironment;

/**
 * NeoForge 1.21.1 entry point for Arcane Light Bridge (Dedicated-Server safe: all client classes
 * remain strictly isolated inside {@link ClientSetup}).
 */
@Mod(ArcaneLightBridgeMod.MODID)
public final class ArcaneLightBridgeMod {

    public static final String MODID = "arcanelight_bridge";

    public ArcaneLightBridgeMod(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.CLIENT, ArcaneLightConfig.SPEC);
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ClientSetup.init(modEventBus, modContainer);
        }
    }

    private static final class ClientSetup {
        private static void init(IEventBus modEventBus, ModContainer modContainer) {
            com.frierenflight.arcanelight.client.ArcaneLightClientEvents.register(modEventBus);
            modContainer.registerExtensionPoint(
                    net.neoforged.neoforge.client.gui.IConfigScreenFactory.class,
                    (container, parent) -> new com.frierenflight.arcanelight.client.gui.PatcherScreen(parent)
            );
        }
    }
}
