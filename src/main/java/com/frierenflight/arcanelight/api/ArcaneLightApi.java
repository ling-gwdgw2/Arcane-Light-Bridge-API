// Copyright (c) 2026 Aling7788565. All Rights Reserved.
package com.frierenflight.arcanelight.api;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Public Open API entry point for {@code Arcane Light Bridge} ({@code arcanelight_bridge}).
 *
 * <p>Third-party mods can register {@link LightProvider} instances here to emit colored Point and
 * Capsule lights directly into patched Iris/Oculus (and future Vulkan 1.3) shader packs without
 * depending on any graphics API or shader pack internals.
 */
public final class ArcaneLightApi {

    public interface StatusSource {
        boolean isTerrainLightingActive();
        boolean isVolumetricScatterActive();
        LightBufferLayout.UploadStage getActiveUploadStage();
    }

    private static final List<LightProvider> PROVIDERS = new CopyOnWriteArrayList<>();
    private static volatile StatusSource statusSource;

    private ArcaneLightApi() {}

    public static void registerProvider(LightProvider provider) {
        if (provider != null && !PROVIDERS.contains(provider)) {
            PROVIDERS.add(provider);
        }
    }

    public static void unregisterProvider(LightProvider provider) {
        if (provider != null) {
            PROVIDERS.remove(provider);
        }
    }

    public static void clearProviders() {
        PROVIDERS.clear();
    }

    public static int providerCount() {
        return PROVIDERS.size();
    }

    public static void collectAll(double camX, double camY, double camZ, float partialTick, LightCollectorSink sink) {
        if (sink == null || PROVIDERS.isEmpty()) {
            return;
        }
        for (LightProvider provider : PROVIDERS) {
            try {
                provider.collectLights(camX, camY, camZ, partialTick, sink);
            } catch (Throwable ignored) {
            }
        }
    }

    public static void bindStatusSource(StatusSource source) {
        statusSource = source;
    }

    public static boolean isTerrainLightingActive() {
        StatusSource src = statusSource;
        return src != null && src.isTerrainLightingActive();
    }

    public static boolean isVolumetricScatterActive() {
        StatusSource src = statusSource;
        return src != null && src.isVolumetricScatterActive();
    }

    public static LightBufferLayout.UploadStage getActiveUploadStage() {
        StatusSource src = statusSource;
        return src != null ? src.getActiveUploadStage() : LightBufferLayout.UploadStage.AFTER_BLOCK_ENTITIES;
    }
}
