// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.api;

/**
 * Pure-Java 17+ immutable descriptor for a unified planar Area / Ring / Disc / Rect Light (ABI v2.0).
 *
 * <p>Evaluated analytically on the GPU via Most Representative Point (MRP) with zero extra LUT
 * textures (0 extra samplers, 100% compatible with GLSL 120, GLSL 130+, macOS GL 3.3, and Vulkan SPIR-V).
 * Ideal for magic circles ({@link Shape#RING}), glowing runes/portals ({@link Shape#DISC}),
 * and rectangular barriers or light panels ({@link Shape#RECT}).
 *
 * @param x                  world-space X center of the planar emitter
 * @param y                  world-space Y center of the planar emitter
 * @param z                  world-space Z center of the planar emitter
 * @param normalX            plane normal X (normalized automatically during packing)
 * @param normalY            plane normal Y
 * @param normalZ            plane normal Z
 * @param tangentX           plane tangent X (used for {@link Shape#RECT} width axis; orthogonalized on CPU)
 * @param tangentY           plane tangent Y
 * @param tangentZ           plane tangent Z
 * @param shape              emitter geometry: {@link Shape#DISC}, {@link Shape#RING}, or {@link Shape#RECT}
 * @param outerRadiusOrHalfW outer radius (for {@code DISC}/{@code RING}) or half-width along tangent (for {@code RECT})
 * @param innerRadiusOrHalfH inner hollow radius (for {@code RING}), ignored ({@code 0}) for {@code DISC}, or half-height along bitangent (for {@code RECT})
 * @param doubleSided        {@code true} to emit from both front and back faces (magic circles/portals); {@code false} for {@code +normal} hemisphere only
 * @param maxRadius          maximum illumination distance from the emitter surface in blocks
 * @param r                  linear HDR red chromaticity
 * @param g                  linear HDR green chromaticity
 * @param b                  linear HDR blue chromaticity
 * @param intensity          linear HDR intensity multiplier
 * @param castShadow         whether this light may claim a 3D Voxel / Contact Shadow slot
 * @param volumetricWeight   volumetric fog scattering weight ({@code 0.0} = disabled)
 * @param priorityScore      higher values win active, shadow, and volumetric budget slots first
 */
public record AreaLightDesc(
        double x,
        double y,
        double z,
        float normalX,
        float normalY,
        float normalZ,
        float tangentX,
        float tangentY,
        float tangentZ,
        Shape shape,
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
    public enum Shape {
        DISC,
        RING,
        RECT
    }

    public static AreaLightDesc ring(
            double x, double y, double z,
            float normalX, float normalY, float normalZ,
            float outerRadius, float innerRadius,
            boolean doubleSided, float maxRadius,
            float r, float g, float b, float intensity,
            boolean castShadow, float volumetricWeight, double priorityScore
    ) {
        return new AreaLightDesc(
                x, y, z, normalX, normalY, normalZ, 1.0f, 0.0f, 0.0f,
                Shape.RING, outerRadius, innerRadius, doubleSided, maxRadius,
                r, g, b, intensity, castShadow, volumetricWeight, priorityScore
        );
    }

    public static AreaLightDesc disc(
            double x, double y, double z,
            float normalX, float normalY, float normalZ,
            float radius, boolean doubleSided, float maxRadius,
            float r, float g, float b, float intensity,
            boolean castShadow, float volumetricWeight, double priorityScore
    ) {
        return new AreaLightDesc(
                x, y, z, normalX, normalY, normalZ, 1.0f, 0.0f, 0.0f,
                Shape.DISC, radius, 0.0f, doubleSided, maxRadius,
                r, g, b, intensity, castShadow, volumetricWeight, priorityScore
        );
    }

    public static AreaLightDesc rect(
            double x, double y, double z,
            float normalX, float normalY, float normalZ,
            float tangentX, float tangentY, float tangentZ,
            float halfWidth, float halfHeight,
            boolean doubleSided, float maxRadius,
            float r, float g, float b, float intensity,
            boolean castShadow, float volumetricWeight, double priorityScore
    ) {
        return new AreaLightDesc(
                x, y, z, normalX, normalY, normalZ, tangentX, tangentY, tangentZ,
                Shape.RECT, halfWidth, halfHeight, doubleSided, maxRadius,
                r, g, b, intensity, castShadow, volumetricWeight, priorityScore
        );
    }

    public boolean isActive() {
        double nLenSq = (double) normalX * normalX + (double) normalY * normalY + (double) normalZ * normalZ;
        return shape != null
                && Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
                && Float.isFinite(normalX) && Float.isFinite(normalY) && Float.isFinite(normalZ)
                && nLenSq > 1.0e-8
                && Float.isFinite(outerRadiusOrHalfW) && outerRadiusOrHalfW > 0.02f
                && (shape != Shape.RECT || (Float.isFinite(innerRadiusOrHalfH) && innerRadiusOrHalfH > 0.02f))
                && Float.isFinite(maxRadius) && maxRadius > 0.05f
                && Float.isFinite(intensity) && intensity > 1.0e-4f
                && LightStagingBuffer.hasVisibleColor(r, g, b);
    }
}
