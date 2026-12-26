// Compile-only API stub mirroring Zoltraak: Cinematic Edition (Phase 1 API). Never packaged in output JARs.
package com.frierenflight.zoltraakcinematic.api.light;

public record ZoltraakCapsuleLight(
        double startX, double startY, double startZ,
        double endX, double endY, double endZ,
        float radius,
        float coreRadius,
        float r, float g, float b,
        float intensity,
        boolean voidDarkCore,
        boolean castShadow,
        float volumetricWeight,
        double priorityScore
) {
    public boolean isActive() { return intensity > 0.0f && radius > 0.0f; }
}
