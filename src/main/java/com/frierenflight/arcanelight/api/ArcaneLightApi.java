// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.api;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;

/**
 * Public Open API entry point for {@code Arcane Light Bridge} ({@code arcanelight_bridge}).
 *
 * <p>Third-party mods register {@link LightProvider} instances here to emit colored Point,
 * 3D Capsule/Beam, Directional Spot, and Planar Area/Ring/Disc/Rect lights directly into patched
 * Iris/Oculus (and future Vulkan 1.3) shader packs without depending on any Minecraft, loader,
 * or graphics API internals.
 */
public final class ArcaneLightApi {

    /** Semantic version of the public Java API artifact. */
    public static final String API_VERSION = "1.2.0";
    /** Active GPU ABI version supported by this API. */
    public static final String ABI_VERSION = LightBufferLayout.ABI_VERSION; // "2.0"
    /** Active GPU ABI major version number. */
    public static final int ABI_MAJOR = 2;
    /** Active GPU ABI minor version number. */
    public static final int ABI_MINOR = 0;

    private static final int MAX_TRACKED_FAULT_CLASSES = 64;

    public interface StatusSource {
        boolean isTerrainLightingActive();
        boolean isVolumetricScatterActive();
        LightBufferLayout.UploadStage getActiveUploadStage();

        /**
         * Returns {@code true} when the currently active shader pack supports ABI v2.0
         * (Spot &amp; Area/Ring/Disc/Rect lights, Extended Tiles, and 6x6 World-XZ Coarse Grid).
         * Defaults to {@code true} for backward compatibility with 1.0.0 implementations.
         */
        default boolean isAbiV20Active() {
            return true;
        }
    }

    private static final CopyOnWriteArrayList<LightProvider> PROVIDERS = new CopyOnWriteArrayList<>();
    private static final Object FAULT_CACHE_LOCK = new Object();
    private static final Set<String> REPORTED_FAULT_KEYS = ConcurrentHashMap.newKeySet();
    private static final AtomicBoolean FAULT_CAP_NOTICE_EMITTED = new AtomicBoolean(false);
    private static volatile StatusSource statusSource;
    private static volatile BiConsumer<LightProvider, Throwable> errorHandler;

    private ArcaneLightApi() {}

    /** Returns the semantic version of the installed Arcane Light Bridge public API (e.g. {@code "1.2.0"}). */
    public static String getApiVersion() {
        return API_VERSION;
    }

    /** Returns the supported GPU ABI version string (e.g. {@code "2.0"}). */
    public static String getAbiVersion() {
        return ABI_VERSION;
    }

    /**
     * Returns {@code true} when this installed API library supports ABI v2.0+ (Spot Lights,
     * Area/Ring/Disc/Rect Lights, 6x6 XZ Grid).
     *
     * <p>Note: this reports static API library capability. To query whether the currently loaded
     * shader pack actively supports ABI v2.0 at runtime, call {@link #isActivePackAbiV20()}.
     */
    public static boolean isAbiV20Supported() {
        return ABI_MAJOR > 2 || (ABI_MAJOR == 2 && ABI_MINOR >= 0);
    }

    /**
     * Convenience static capability check for Spot and Area/Ring/Disc/Rect lights (ABI v2.0+).
     * Call {@link #isActivePackAbiV20()} to verify whether the active shader pack consumes them.
     */
    public static boolean supportsSpotAndAreaLights() {
        return isAbiV20Supported();
    }

    public static void registerProvider(LightProvider provider) {
        if (provider != null) {
            PROVIDERS.addIfAbsent(provider);
        }
    }

    public static void unregisterProvider(LightProvider provider) {
        if (provider != null) {
            PROVIDERS.remove(provider);
        }
    }

    public static void clearProviders() {
        PROVIDERS.clear();
        clearReportedProviderErrors();
    }

    public static int providerCount() {
        return PROVIDERS.size();
    }

    /**
     * Installs an optional custom callback invoked once per faulting provider class/exception pair
     * when a {@link LightProvider} throws during {@link #collectAll}. Pass {@code null} to restore
     * default {@code System.err} diagnostic logging.
     */
    public static void setErrorHandler(BiConsumer<LightProvider, Throwable> handler) {
        errorHandler = handler;
    }

    /** Clears the per-provider fault suppression cache so subsequent exceptions are logged again. */
    public static void clearReportedProviderErrors() {
        synchronized (FAULT_CACHE_LOCK) {
            REPORTED_FAULT_KEYS.clear();
            FAULT_CAP_NOTICE_EMITTED.set(false);
        }
    }

    public static void collectAll(double camX, double camY, double camZ, float partialTick, LightCollectorSink sink) {
        if (sink == null || PROVIDERS.isEmpty()) {
            return;
        }
        for (LightProvider provider : PROVIDERS) {
            try {
                provider.collectLights(camX, camY, camZ, partialTick, sink);
            } catch (Throwable t) {
                reportProviderFaultOnce(provider, t);
            }
        }
    }

    private static void reportProviderFaultOnce(LightProvider provider, Throwable t) {
        String providerName = provider != null ? provider.getClass().getName() : "unknown";
        String faultKey = providerName + "#" + t.getClass().getName();
        if (REPORTED_FAULT_KEYS.contains(faultKey)) {
            return;
        }
        boolean shouldReport = false;
        boolean emitCapNotice = false;
        synchronized (FAULT_CACHE_LOCK) {
            if (REPORTED_FAULT_KEYS.contains(faultKey)) {
                return;
            }
            if (REPORTED_FAULT_KEYS.size() < MAX_TRACKED_FAULT_CLASSES) {
                shouldReport = REPORTED_FAULT_KEYS.add(faultKey);
            } else {
                emitCapNotice = FAULT_CAP_NOTICE_EMITTED.compareAndSet(false, true);
            }
        }
        if (emitCapNotice) {
            System.err.println("[ArcaneLightBridge] Reached maximum tracked provider fault limit ("
                    + MAX_TRACKED_FAULT_CLASSES
                    + "); additional distinct LightProvider faults will be suppressed until cleared.");
            return;
        }
        if (!shouldReport) {
            return;
        }
        BiConsumer<LightProvider, Throwable> custom = errorHandler;
        if (custom != null) {
            try {
                custom.accept(provider, t);
            } catch (Throwable ignored) {
            }
            return;
        }
        System.err.println("[ArcaneLightBridge] LightProvider '" + providerName + "' threw "
                + t.getClass().getSimpleName() + ": " + t.getMessage()
                + " (further identical faults from this provider are suppressed)");
        t.printStackTrace(System.err);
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

    /**
     * Returns {@code true} when a runtime {@link StatusSource} is bound and the currently active
     * shader pack supports ABI v2.0 (Spot &amp; Area/Ring/Disc/Rect lights). Returns {@code false}
     * when no runtime is bound or when a legacy ABI v1.x pack is active.
     */
    public static boolean isActivePackAbiV20() {
        StatusSource src = statusSource;
        return src != null && src.isAbiV20Active();
    }

    public static LightBufferLayout.UploadStage getActiveUploadStage() {
        StatusSource src = statusSource;
        return src != null ? src.getActiveUploadStage() : LightBufferLayout.UploadStage.AFTER_BLOCK_ENTITIES;
    }
}
