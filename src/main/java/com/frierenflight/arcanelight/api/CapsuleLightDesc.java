// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.api;

/**
 * Backend-agnostic, immutable world-space 3D capsule / beam segment light descriptor.
 * One capsule light illuminates an entire continuous beam, lance, or sky pillar without
 * decomposing it into dozens of point lights.
 */
public record CapsuleLightDesc(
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
    public boolean isActive() {
        return Float.isFinite(radius) && radius > 0.05f
                && Float.isFinite(intensity) && intensity > 1.0e-4f
                && Double.isFinite(startX) && Double.isFinite(startY) && Double.isFinite(startZ)
                && Double.isFinite(endX) && Double.isFinite(endY) && Double.isFinite(endZ)
                && LightStagingBuffer.hasVisibleColor(r, g, b);
    }
}
