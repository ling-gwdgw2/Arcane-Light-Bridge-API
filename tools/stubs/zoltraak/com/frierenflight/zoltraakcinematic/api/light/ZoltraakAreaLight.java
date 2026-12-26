// Compile-only API stub mirroring Zoltraak: Cinematic Edition (ABI v2.0 API). Never packaged in output JARs.
package com.frierenflight.zoltraakcinematic.api.light;

public record ZoltraakAreaLight(
        double x, double y, double z,
        float normalX, float normalY, float normalZ,
        float tangentX, float tangentY, float tangentZ,
        Shape shape,
        float outerRadiusOrHalfW,
        float innerRadiusOrHalfH,
        boolean doubleSided,
        float maxRadius,
        float r, float g, float b,
        float intensity,
        boolean castShadow,
        float volumetricWeight,
        double priorityScore
) {
    public enum Shape { DISC, RING, RECT }

    public boolean isActive() { return intensity > 0.0f && maxRadius > 0.0f; }
}
