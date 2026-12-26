// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.fabric.compat;

import com.frierenflight.arcanelight.client.gui.PatcherScreen;
import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

/**
 * Optional ModMenu integration for Fabric (ONLY class-loaded by Fabric Loader when ModMenu is present).
 */
public final class AlbModMenuIntegration implements ModMenuApi {

    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return PatcherScreen::new;
    }
}
