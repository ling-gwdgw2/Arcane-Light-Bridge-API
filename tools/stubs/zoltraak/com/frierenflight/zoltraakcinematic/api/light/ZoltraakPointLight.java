// Compile-only API stub mirroring Zoltraak: Cinematic Edition (Phase 1 API). Never packaged in output JARs.
package com.frierenflight.zoltraakcinematic.api.light;

public record ZoltraakPointLight(
        double x, double y, double z,
        float radius,
        float r, float g, float b,
        float intensity,
        float softRadius,
        boolean castShadow,
        float volumetricWeight,
        double priorityScore
) {
    public boolean isActive() { return intensity > 0.0f && radius > 0.0f; }
}
