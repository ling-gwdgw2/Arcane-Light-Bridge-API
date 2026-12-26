// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.fabric;

import com.frierenflight.arcanelight.config.ArcaneLightConfig;
import com.frierenflight.arcanelight.fabric.client.FabricClientEvents;
import net.fabricmc.api.ClientModInitializer;

/**
 * Fabric client entry point for Arcane Light Bridge ({@code 1.20.1}, {@code 1.21.1}, {@code 1.21.4}).
 * Declared strictly as {@code "environment": "client"} in {@code fabric.mod.json} so dedicated servers
 * never load client classes or create client config files.
 */
public final class ArcaneLightBridgeFabricMod implements ClientModInitializer {

    public static final String MODID = "arcanelight_bridge";

    @Override
    public void onInitializeClient() {
        ArcaneLightConfig.load();
        FabricClientEvents.register();
    }
}
