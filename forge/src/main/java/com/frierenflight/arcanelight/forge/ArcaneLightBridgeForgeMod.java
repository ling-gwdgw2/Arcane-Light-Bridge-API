// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.forge;

import com.frierenflight.arcanelight.config.ArcaneLightConfig;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;

/**
 * Forge 1.20.1 entry point for Arcane Light Bridge (Dedicated-Server safe: client hooks isolated).
 */
@Mod(ArcaneLightBridgeForgeMod.MODID)
public final class ArcaneLightBridgeForgeMod {

    public static final String MODID = "arcanelight_bridge";

    public ArcaneLightBridgeForgeMod() {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        ModLoadingContext.get().registerConfig(ModConfig.Type.CLIENT, ArcaneLightConfig.SPEC);
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ClientSetup.init(modBus);
        }
    }

    private static final class ClientSetup {
        private static void init(IEventBus modBus) {
            com.frierenflight.arcanelight.forge.client.ForgeClientEvents.register(modBus);
            ModLoadingContext.get().registerExtensionPoint(
                    net.minecraftforge.client.ConfigScreenHandler.ConfigScreenFactory.class,
                    () -> new net.minecraftforge.client.ConfigScreenHandler.ConfigScreenFactory(
                            (mc, parent) -> new com.frierenflight.arcanelight.client.gui.PatcherScreen(parent)
                    )
            );
        }
    }
}
