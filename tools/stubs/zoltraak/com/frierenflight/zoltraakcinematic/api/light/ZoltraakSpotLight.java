// Compile-only API stub mirroring Zoltraak: Cinematic Edition (ABI v2.0 API). Never packaged in output JARs.
package com.frierenflight.zoltraakcinematic.api.light;

public record ZoltraakSpotLight(
        double x, double y, double z,
        float dirX, float dirY, float dirZ,
        float radius,
        float innerConeDeg,
        float outerConeDeg,
        float r, float g, float b,
        float intensity,
        float softRadius,
        float penumbraExponent,
        boolean castShadow,
        float volumetricWeight,
        double priorityScore
) {
    public boolean isActive() { return intensity > 0.0f && radius > 0.0f; }
}
