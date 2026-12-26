// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.api;

/**
 * Backend-agnostic, immutable world-space point light descriptor for Arcane Light Bridge.
 * World coordinates are double precision; linear HDR colors are multiplied by {@code intensity}.
 */
public record PointLightDesc(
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
    public boolean isActive() {
        return Float.isFinite(radius) && radius > 0.05f
                && Float.isFinite(intensity) && intensity > 1.0e-4f
                && Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
                && LightStagingBuffer.hasVisibleColor(r, g, b);
    }
}
