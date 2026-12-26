// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.api;

/**
 * Pure-Java 17+ immutable descriptor for a dynamic directional Spot Light (ABI v2.0).
 *
 * <p>Models flashlights, searchlights, focused magic spell cones, and spotlight beams with
 * smooth inner/outer angular falloff, soft-sphere specular highlights, optional 3D Voxel +
 * Contact Shadows, and volumetric god-ray cone scattering.
 *
 * <p>High-frequency providers can submit spot lights with zero per-frame allocations via
 * {@link LightCollectorSink#addSpot(double, double, double, float, float, float, float, float, float, float, float, float, float, float, float, boolean, float, double)}.
 *
 * @param x                world-space X position of the cone apex
 * @param y                world-space Y position of the cone apex
 * @param z                world-space Z position of the cone apex
 * @param dirX             world-space spotlight direction X (normalized automatically during packing)
 * @param dirY             world-space spotlight direction Y
 * @param dirZ             world-space spotlight direction Z
 * @param radius           maximum light influence range in blocks
 * @param innerConeDeg     full-intensity inner cone half-angle in degrees ({@code 0.0..outerConeDeg})
 * @param outerConeDeg     zero-intensity outer cone half-angle in degrees ({@code 1.0..89.5, >= innerConeDeg})
 * @param r                linear HDR red chromaticity (typically {@code 0..1})
 * @param g                linear HDR green chromaticity
 * @param b                linear HDR blue chromaticity
 * @param intensity        linear HDR intensity multiplier
 * @param softRadius       virtual emitter radius in blocks for specular lobes &amp; soft penumbra shadows
 * @param penumbraExponent angular edge sharpness exponent ({@code 0.25..8.0}, default {@code 1.0})
 * @param castShadow       whether this spot light may claim a 3D Voxel / Contact Shadow slot
 * @param volumetricWeight volumetric cone scattering weight ({@code 0.0} = disabled)
 * @param priorityScore    higher values win active, shadow, and volumetric budget slots first
 */
public record SpotLightDesc(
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
    public boolean isActive() {
        double dirLenSq = (double) dirX * dirX + (double) dirY * dirY + (double) dirZ * dirZ;
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
                && Float.isFinite(dirX) && Float.isFinite(dirY) && Float.isFinite(dirZ)
                && dirLenSq > 1.0e-8
                && Float.isFinite(radius) && radius > 0.05f
                && Float.isFinite(outerConeDeg) && outerConeDeg > 0.1f
                && Float.isFinite(intensity) && intensity > 1.0e-4f
                && LightStagingBuffer.hasVisibleColor(r, g, b);
    }
}
