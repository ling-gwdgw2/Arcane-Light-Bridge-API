// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.compat;

import com.frierenflight.arcanelight.api.ArcaneLightApi;
import com.frierenflight.arcanelight.api.LightCollectorSink;
import com.frierenflight.arcanelight.api.LightProvider;
import com.frierenflight.zoltraakcinematic.api.light.ZoltraakCapsuleLight;
import com.frierenflight.zoltraakcinematic.api.light.ZoltraakLightBridge;
import com.frierenflight.zoltraakcinematic.api.light.ZoltraakLightSnapshot;
import com.frierenflight.zoltraakcinematic.api.light.ZoltraakPointLight;

import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Optional soft-depend adapter connecting {@code Zoltraak: Cinematic Edition} (Phase 1 API)
 * to {@code Arcane Light Bridge} (ABI v1.2 Open API) with zero JPMS split-package overlap
 * and zero per-frame intermediate record allocations.
 *
 * <p>ONLY class-loaded when {@code Services.PLATFORM.isModLoaded("zoltraak_cinematic")} is {@code true}
 * (or directly during integration tests).
 */
public final class ZoltraakLightAdapter {

    private static ZoltraakLightBridge.ExternalLightHandler registeredHandler;
    private static LightProvider registeredProvider;

    private ZoltraakLightAdapter() {}

    public static void attach(BooleanSupplier terrainActive, BooleanSupplier volumetricActive) {
        detach();

        registeredHandler = new ZoltraakLightBridge.ExternalLightHandler() {
            @Override
            public boolean isNativeTerrainLightingActive() {
                return terrainActive.getAsBoolean();
            }

            @Override
            public boolean isNativeVolumetricBloomActive() {
                return volumetricActive.getAsBoolean();
            }
        };
        ZoltraakLightBridge.registerHandler(registeredHandler);

        registeredProvider = ZoltraakLightAdapter::forwardZoltraakLights;
        ArcaneLightApi.registerProvider(registeredProvider);
    }

    public static void detach() {
        if (registeredHandler != null) {
            ZoltraakLightBridge.unregisterHandler(registeredHandler);
            registeredHandler = null;
        }
        if (registeredProvider != null) {
            ArcaneLightApi.unregisterProvider(registeredProvider);
            registeredProvider = null;
        }
    }

    private static void forwardZoltraakLights(
            double camX, double camY, double camZ, float partialTick, LightCollectorSink sink
    ) {
        ZoltraakLightSnapshot snap = ZoltraakLightBridge.collectCurrentFrame(camX, camY, camZ, partialTick);
        if (snap == null || snap.isEmpty()) {
            return;
        }
        List<ZoltraakPointLight> pts = snap.pointLights();
        for (int i = 0; i < pts.size(); i++) {
            ZoltraakPointLight p = pts.get(i);
            sink.addPoint(
                    p.x(), p.y(), p.z(),
                    p.radius(), p.r(), p.g(), p.b(), p.intensity(),
                    p.softRadius(), p.castShadow(), p.volumetricWeight(), p.priorityScore()
            );
        }
        List<ZoltraakCapsuleLight> caps = snap.capsuleLights();
        for (int i = 0; i < caps.size(); i++) {
            ZoltraakCapsuleLight c = caps.get(i);
            sink.addCapsule(
                    c.startX(), c.startY(), c.startZ(),
                    c.endX(), c.endY(), c.endZ(),
                    c.radius(), c.coreRadius(), c.r(), c.g(), c.b(), c.intensity(),
                    c.voidDarkCore(), c.castShadow(), c.volumetricWeight(), c.priorityScore()
            );
        }
    }
}
