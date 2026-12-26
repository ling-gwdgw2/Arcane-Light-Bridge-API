// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.compat;

/**
 * Pluggable shader pipeline bridge contract decoupling Arcane Light Bridge from any single
 * Iris, Oculus, or future Aperture/Vulkan shader loader implementation.
 */
public interface ShaderPipelineBridge {

    /** Human-readable identifier (e.g., "IrisApi v0 + Legacy Reflection" or "Iris Aperture Vulkan"). */
    String bridgeName();

    /** Returns {@code true} if the target shader mod/pipeline is present at runtime. */
    boolean isAvailable();

    /** Returns {@code true} if a third-party shader pack is actively enabled. */
    boolean isShaderPackInUse();

    /** Returns {@code true} during shadow-map rendering passes (where light uploads must be skipped). */
    boolean isRenderingShadowPass();

    /** Returns the active shader pack folder/zip name, or {@code ""} when vanilla. */
    String getActiveShaderPackName();

    /**
     * Returns the shader pack name currently configured in Iris/Oculus config ({@code iris.properties}
     * / {@code oculus.properties}) even when no world is loaded yet (Title Screen) or when Iris fell
     * back to vanilla because a configured pack was deleted.
     */
    default String getConfiguredShaderPackName() {
        return getActiveShaderPackName();
    }

    /**
     * Returns {@code true} if shaders are enabled in Iris/Oculus config ({@code enableShaders=true}),
     * including on the Title Screen or after a reload/fallback where {@link #isShaderPackInUse()} may
     * be {@code false} (note: Iris may also pre-initialize an Overworld pipeline on the Title Screen
     * before a reload, so config state is the authoritative enabled toggle).
     */
    default boolean areShadersEnabledInConfig() {
        return isShaderPackInUse();
    }

    /**
     * Returns an integer identity token that changes whenever the active shader pipeline is reloaded
     * ({@code F3+R} or pack switch), enabling zero-disk-I/O caching in {@link ActivePackDetector}.
     */
    int getPipelineIdentity();

    /** Triggers a safe shader pack reload (must be invoked strictly between frames). */
    boolean reloadShaderPack();

    /**
     * Updates the shader loader config to select {@code packName}, enables shaders, saves config,
     * and triggers a reload (must be invoked strictly between frames on the client tick).
     */
    default boolean selectAndReloadShaderPack(String packName) {
        return false;
    }

    /**
     * Returns {@code true} if the currently active shader pack compiled cleanly into a real shader
     * rendering pipeline (i.e. NOT {@code null} and NOT fallen back to {@code VanillaRenderingPipeline}).
     */
    default boolean isPipelineCompiledHealthy() {
        return isShaderPackInUse();
    }

    /** Optional between-frames client tick callback used for fallback reload-epoch tracking. */
    default void onClientTick() {}
}
