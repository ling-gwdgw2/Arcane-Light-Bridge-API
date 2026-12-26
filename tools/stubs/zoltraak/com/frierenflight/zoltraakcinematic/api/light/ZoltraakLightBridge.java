// Compile-only API stub mirroring Zoltraak: Cinematic Edition (ABI v2.0 API). Never packaged in output JARs.
package com.frierenflight.zoltraakcinematic.api.light;

public final class ZoltraakLightBridge {
    public static final double PRIORITY_AMBIENT = 10.0;
    public static final double PRIORITY_TORCH = 25.0;
    public static final double PRIORITY_EFFECT = 60.0;
    public static final double PRIORITY_SPELL = 120.0;
    public static final double PRIORITY_BEAM = 220.0;
    public static final double PRIORITY_HERO = 400.0;

    private ZoltraakLightBridge() {}

    public interface ExternalLightHandler {
        boolean isNativeTerrainLightingActive();
        default boolean isNativeVolumetricBloomActive() { return false; }
    }

    public interface LightCollector {
        ZoltraakLightSnapshot collect(double camX, double camY, double camZ, float partialTick);
    }

    public static void setDirectBridgeConnected(boolean connected) {}
    public static boolean isDirectBridgeConnected() { return false; }
    public static void registerHandler(ExternalLightHandler handler) {}
    public static void unregisterHandler(ExternalLightHandler handler) {}
    public static void clearHandlers() {}
    public static boolean hasRegisteredHandler() { return false; }
    public static boolean isNativeTerrainLightingActive() { return false; }
    public static boolean isNativeVolumetricBloomActive() { return false; }
    public static void registerCollector(LightCollector collector) {}
    public static ZoltraakLightSnapshot collectCurrentFrame(double camX, double camY, double camZ, float partialTick) {
        return ZoltraakLightSnapshot.EMPTY;
    }
}
