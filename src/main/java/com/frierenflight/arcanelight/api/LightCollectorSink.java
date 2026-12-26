// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.api;

/**
 * Reusable collector sink passed to {@link LightProvider} callbacks to minimize per-frame
 * intermediate collection allocations.
 *
 * <p>Zero-allocation primitive overloads support Point Lights, Capsule/Beam Lights (ABI v1.2+),
 * Spot Lights, and Planar Area / Ring / Disc / Rect Lights (ABI v2.0+) while maintaining 100%
 * source- and binary-compatibility with legacy ABI v1.x implementations.
 */
public interface LightCollectorSink {

    void addPoint(PointLightDesc light);

    void addCapsule(CapsuleLightDesc light);

    /**
     * Zero-allocation primitive point light submission (ABI v1.2+).
     * Default implementation delegates to {@link #addPoint(PointLightDesc)} for backward compatibility.
     */
    default void addPoint(
            double x,
            double y,
            double z,
            float radius,
            float r,
            float g,
            float b,
            float intensity,
            float softRadius,
            boolean castShadow,
            float volumetricWeight,
            double priorityScore
    ) {
        addPoint(new PointLightDesc(
                x, y, z, radius, r, g, b, intensity,
                softRadius, castShadow, volumetricWeight, priorityScore
        ));
    }

    /**
     * Zero-allocation primitive 3D capsule / beam segment light submission (ABI v1.2+).
     * Default implementation delegates to {@link #addCapsule(CapsuleLightDesc)} for backward compatibility.
     */
    default void addCapsule(
            double startX,
            double startY,
            double startZ,
            double endX,
            double endY,
            double endZ,
            float radius,
            float coreRadius,
            float r,
            float g,
            float b,
            float intensity,
            boolean voidDarkCore,
            boolean castShadow,
            float volumetricWeight,
            double priorityScore
    ) {
        addCapsule(new CapsuleLightDesc(
                startX, startY, startZ,
                endX, endY, endZ,
                radius, coreRadius, r, g, b, intensity,
                voidDarkCore, castShadow, volumetricWeight, priorityScore
        ));
    }

    /** Submits a directional Spot Light (ABI v2.0+). Default is a no-op for legacy ABI v1.x sinks. */
    default void addSpot(SpotLightDesc light) {
        // Legacy ABI v1.x sink implementations safely ignore v2.0 light types.
    }

    /** Zero-allocation primitive directional Spot Light submission (ABI v2.0+). */
    default void addSpot(
            double x,
            double y,
            double z,
            float dirX,
            float dirY,
            float dirZ,
            float radius,
            float innerConeDeg,
            float outerConeDeg,
            float r,
            float g,
            float b,
            float intensity,
            float softRadius,
            float penumbraExponent,
            boolean castShadow,
            float volumetricWeight,
            double priorityScore
    ) {
        addSpot(new SpotLightDesc(
                x, y, z, dirX, dirY, dirZ, radius, innerConeDeg, outerConeDeg,
                r, g, b, intensity, softRadius, penumbraExponent,
                castShadow, volumetricWeight, priorityScore
        ));
    }

    /** Submits a planar Area / Ring / Disc / Rect Light (ABI v2.0+). Default is a no-op for legacy ABI v1.x sinks. */
    default void addArea(AreaLightDesc light) {
        // Legacy ABI v1.x sink implementations safely ignore v2.0 light types.
    }

    /** Zero-allocation primitive planar Area / Ring / Disc / Rect Light submission (ABI v2.0+). */
    default void addArea(
            double x,
            double y,
            double z,
            float normalX,
            float normalY,
            float normalZ,
            float tangentX,
            float tangentY,
            float tangentZ,
            AreaLightDesc.Shape shape,
            float outerRadiusOrHalfW,
            float innerRadiusOrHalfH,
            boolean doubleSided,
            float maxRadius,
            float r,
            float g,
            float b,
            float intensity,
            boolean castShadow,
            float volumetricWeight,
            double priorityScore
    ) {
        addArea(new AreaLightDesc(
                x, y, z, normalX, normalY, normalZ, tangentX, tangentY, tangentZ,
                shape, outerRadiusOrHalfW, innerRadiusOrHalfH, doubleSided, maxRadius,
                r, g, b, intensity, castShadow, volumetricWeight, priorityScore
        ));
    }

    /** Zero-allocation convenience helper for hollow Ring / Magic Circle lights (ABI v2.0+). */
    default void addRing(
            double x,
            double y,
            double z,
            float normalX,
            float normalY,
            float normalZ,
            float outerRadius,
            float innerRadius,
            boolean doubleSided,
            float maxRadius,
            float r,
            float g,
            float b,
            float intensity,
            boolean castShadow,
            float volumetricWeight,
            double priorityScore
    ) {
        addArea(
                x, y, z, normalX, normalY, normalZ, 1.0f, 0.0f, 0.0f,
                AreaLightDesc.Shape.RING, outerRadius, innerRadius, doubleSided, maxRadius,
                r, g, b, intensity, castShadow, volumetricWeight, priorityScore
        );
    }

    /** Zero-allocation convenience helper for filled Disc area lights (ABI v2.0+). */
    default void addDisc(
            double x,
            double y,
            double z,
            float normalX,
            float normalY,
            float normalZ,
            float radius,
            boolean doubleSided,
            float maxRadius,
            float r,
            float g,
            float b,
            float intensity,
            boolean castShadow,
            float volumetricWeight,
            double priorityScore
    ) {
        addArea(
                x, y, z, normalX, normalY, normalZ, 1.0f, 0.0f, 0.0f,
                AreaLightDesc.Shape.DISC, radius, 0.0f, doubleSided, maxRadius,
                r, g, b, intensity, castShadow, volumetricWeight, priorityScore
        );
    }

    /** Zero-allocation convenience helper for oriented Rectangular area lights / portals (ABI v2.0+). */
    default void addRect(
            double x,
            double y,
            double z,
            float normalX,
            float normalY,
            float normalZ,
            float tangentX,
            float tangentY,
            float tangentZ,
            float halfWidth,
            float halfHeight,
            boolean doubleSided,
            float maxRadius,
            float r,
            float g,
            float b,
            float intensity,
            boolean castShadow,
            float volumetricWeight,
            double priorityScore
    ) {
        addArea(
                x, y, z, normalX, normalY, normalZ, tangentX, tangentY, tangentZ,
                AreaLightDesc.Shape.RECT, halfWidth, halfHeight, doubleSided, maxRadius,
                r, g, b, intensity, castShadow, volumetricWeight, priorityScore
        );
    }

    // ========================================================================
    // Ergonomic Simple Overloads (sRGB 0xRRGGBB + Balanced Defaults, Zero-GC)
    // ========================================================================

    /** Simple Zero-GC Point Light overload accepting sRGB hex color ({@code 0xRRGGBB}) with balanced defaults. */
    default void addPoint(double x, double y, double z, float radius, int srgbHex, float intensity) {
        addPoint(x, y, z, radius, srgbHex, intensity, false);
    }

    /** Simple Zero-GC Point Light overload accepting sRGB hex color ({@code 0xRRGGBB}) and shadow toggle. */
    default void addPoint(double x, double y, double z, float radius, int srgbHex, float intensity, boolean castShadow) {
        addPoint(
                x, y, z, radius,
                LightColor.redFromSrgb(srgbHex), LightColor.greenFromSrgb(srgbHex), LightColor.blueFromSrgb(srgbHex),
                intensity, 0.35f, castShadow, 0.0f, LightPriority.EFFECT
        );
    }

    /** Simple Zero-GC Capsule / Beam overload accepting sRGB hex color ({@code 0xRRGGBB}) with balanced defaults. */
    default void addCapsule(
            double startX, double startY, double startZ,
            double endX, double endY, double endZ,
            float radius, int srgbHex, float intensity
    ) {
        addCapsule(
                startX, startY, startZ, endX, endY, endZ, radius, 0.30f,
                LightColor.redFromSrgb(srgbHex), LightColor.greenFromSrgb(srgbHex), LightColor.blueFromSrgb(srgbHex),
                intensity, false, true, 0.75f, LightPriority.BEAM
        );
    }

    /** Simple Zero-GC Spot Light overload accepting sRGB hex color ({@code 0xRRGGBB}); inner cone defaults to {@code 0.6 * outerConeDeg}. */
    default void addSpot(
            double x, double y, double z,
            float dirX, float dirY, float dirZ,
            float radius, float outerConeDeg, int srgbHex, float intensity
    ) {
        addSpot(
                x, y, z, dirX, dirY, dirZ, radius, outerConeDeg * 0.6f, outerConeDeg,
                LightColor.redFromSrgb(srgbHex), LightColor.greenFromSrgb(srgbHex), LightColor.blueFromSrgb(srgbHex),
                intensity, 0.35f, 1.0f, true, 0.6f, LightPriority.SPELL
        );
    }

    /** Simple Zero-GC horizontal double-sided Ring / Magic Circle overload accepting sRGB hex color ({@code 0xRRGGBB}). */
    default void addRing(
            double x, double y, double z,
            float outerRadius, float innerRadius, float maxRadius,
            int srgbHex, float intensity
    ) {
        addRing(
                x, y, z, 0.0f, 1.0f, 0.0f, outerRadius, innerRadius, true, maxRadius,
                LightColor.redFromSrgb(srgbHex), LightColor.greenFromSrgb(srgbHex), LightColor.blueFromSrgb(srgbHex),
                intensity, false, 0.45f, LightPriority.SPELL
        );
    }

    /** Simple Zero-GC horizontal double-sided Disc overload accepting sRGB hex color ({@code 0xRRGGBB}). */
    default void addDisc(
            double x, double y, double z,
            float radius, float maxRadius,
            int srgbHex, float intensity
    ) {
        addDisc(
                x, y, z, 0.0f, 1.0f, 0.0f, radius, true, maxRadius,
                LightColor.redFromSrgb(srgbHex), LightColor.greenFromSrgb(srgbHex), LightColor.blueFromSrgb(srgbHex),
                intensity, false, 0.35f, LightPriority.SPELL
        );
    }

    /** Simple Zero-GC oriented double-sided Rect overload accepting sRGB hex color ({@code 0xRRGGBB}). */
    default void addRect(
            double x, double y, double z,
            float normalX, float normalY, float normalZ,
            float halfWidth, float halfHeight, float maxRadius,
            int srgbHex, float intensity
    ) {
        addRect(
                x, y, z, normalX, normalY, normalZ, 1.0f, 0.0f, 0.0f,
                halfWidth, halfHeight, true, maxRadius,
                LightColor.redFromSrgb(srgbHex), LightColor.greenFromSrgb(srgbHex), LightColor.blueFromSrgb(srgbHex),
                intensity, false, 0.4f, LightPriority.SPELL
        );
    }

    // ========================================================================
    // Zero-GC Reusable Fluent Builders (Named Parameters, Zero Argument Swaps)
    // ========================================================================

    /** Starts a Zero-GC reusable fluent builder for a Point Light; finish with {@code .emit()}. */
    default LightBuilders.PointBuilder point() {
        return LightBuilders.threadLocalPool().point(this);
    }

    /** Starts a Zero-GC reusable fluent builder for a 3D Capsule / Beam Light; finish with {@code .emit()}. */
    default LightBuilders.CapsuleBuilder capsule() {
        return LightBuilders.threadLocalPool().capsule(this);
    }

    /** Starts a Zero-GC reusable fluent builder for a Directional Spot Light; finish with {@code .emit()}. */
    default LightBuilders.SpotBuilder spot() {
        return LightBuilders.threadLocalPool().spot(this);
    }

    /** Starts a Zero-GC reusable fluent builder for a hollow Ring / Magic Circle Light; finish with {@code .emit()}. */
    default LightBuilders.AreaBuilder ring() {
        return LightBuilders.threadLocalPool().ring(this);
    }

    /** Starts a Zero-GC reusable fluent builder for a filled Disc Area Light; finish with {@code .emit()}. */
    default LightBuilders.AreaBuilder disc() {
        return LightBuilders.threadLocalPool().disc(this);
    }

    /** Starts a Zero-GC reusable fluent builder for an oriented Rect Area Light; finish with {@code .emit()}. */
    default LightBuilders.AreaBuilder rect() {
        return LightBuilders.threadLocalPool().rect(this);
    }
}
