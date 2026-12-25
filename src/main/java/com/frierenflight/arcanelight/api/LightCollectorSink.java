// Copyright (c) 2026 Aling7788565. All Rights Reserved.
package com.frierenflight.arcanelight.api;

/**
 * Reusable collector sink passed to {@link LightProvider} callbacks to minimize per-frame
 * intermediate collection allocations.
 *
 * <p>Since ABI v1.2, primitive push overloads ({@link #addPoint(double, double, double, float, float, float, float, float, float, boolean, float, double)}
 * and {@link #addCapsule(double, double, double, double, double, double, float, float, float, float, float, float, boolean, boolean, float, double)})
 * allow high-frequency mod providers to emit lights with <b>zero per-frame heap allocations</b>,
 * while remaining 100% source- and binary-compatible with legacy record-based implementations.
 */
public interface LightCollectorSink {

    void addPoint(PointLightDesc light);

    void addCapsule(CapsuleLightDesc light);

    /**
     * Zero-allocation primitive point light submission (ABI v1.2).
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
     * Zero-allocation primitive 3D capsule / beam segment light submission (ABI v1.2).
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
}
