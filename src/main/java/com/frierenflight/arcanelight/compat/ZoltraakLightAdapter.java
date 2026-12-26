// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.compat;

import com.frierenflight.arcanelight.api.ArcaneLightApi;
import com.frierenflight.arcanelight.api.AreaLightDesc;
import com.frierenflight.arcanelight.api.LightCollectorSink;
import com.frierenflight.arcanelight.api.LightPriority;
import com.frierenflight.arcanelight.api.LightProvider;
import com.frierenflight.zoltraakcinematic.api.light.ZoltraakAreaLight;
import com.frierenflight.zoltraakcinematic.api.light.ZoltraakCapsuleLight;
import com.frierenflight.zoltraakcinematic.api.light.ZoltraakLightBridge;
import com.frierenflight.zoltraakcinematic.api.light.ZoltraakLightSnapshot;
import com.frierenflight.zoltraakcinematic.api.light.ZoltraakPointLight;
import com.frierenflight.zoltraakcinematic.api.light.ZoltraakSpotLight;

import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Optional soft-depend adapter connecting {@code Zoltraak: Cinematic Edition} ({@code ZoltraakLightBridge})
 * to {@code Arcane Light Bridge} (ABI v2.0 Open API) with zero JPMS split-package overlap and
 * zero per-frame intermediate record allocations.
 *
 * <p>Supports BOTH:
 * <ul>
 *   <li>Init-order-safe deduplication: when Zoltraak directly connects via its own Zero-GC
 *       {@code ZoltraakArcaneLightCompat} soft-depend ({@code ZoltraakLightBridge.isDirectBridgeConnected()}),
 *       this adapter immediately yields so lights are never double-submitted.</li>
 *   <li>Full ABI v2.0 forwarding (Point + Capsule + Spot + Area/Ring/Disc/Rect) with automatic
 *       ABI v1.x downgrade ({@code Area -> Point}) when a legacy v1.x shader pack is active,
 *       plus smooth priority lifting for older Zoltraak JARs using legacy v1.0 scores.</li>
 * </ul>
 *
 * <p>ONLY class-loaded when {@code Services.PLATFORM.isModLoaded("zoltraak_cinematic")} is {@code true}
 * (or directly during integration tests).
 */
public final class ZoltraakLightAdapter {

    private static ZoltraakLightBridge.ExternalLightHandler registeredHandler;
    private static LightProvider registeredProvider;

    private ZoltraakLightAdapter() {}

    public static void attach(BooleanSupplier terrainActive, BooleanSupplier volumetricActive) {
        detach();

        registeredHandler = new ZoltraakLightBridge.ExternalLightHandler() {
            @Override
            public boolean isNativeTerrainLightingActive() {
                return terrainActive.getAsBoolean();
            }

            @Override
            public boolean isNativeVolumetricBloomActive() {
                return volumetricActive.getAsBoolean();
            }
        };
        ZoltraakLightBridge.registerHandler(registeredHandler);

        registeredProvider = ZoltraakLightAdapter::forwardZoltraakLights;
        ArcaneLightApi.registerProvider(registeredProvider);
    }

    public static void detach() {
        if (registeredHandler != null) {
            ZoltraakLightBridge.unregisterHandler(registeredHandler);
            registeredHandler = null;
        }
        if (registeredProvider != null) {
            ArcaneLightApi.unregisterProvider(registeredProvider);
            registeredProvider = null;
        }
    }

    private static boolean isZoltraakDirectBridgeConnected() {
        try {
            return ZoltraakLightBridge.isDirectBridgeConnected();
        } catch (LinkageError ignored) {
            // Older Zoltraak build predating directBridgeConnected flag
            return false;
        }
    }

    /**
     * Lifts legacy Zoltraak v1.0 distance-divided priorities (< 5.0) into fair LightPriority tiers
     * while passing modern LightPriority-calibrated scores (>= 5.0) through unmodified.
     */
    private static double normalizePriority(double rawPriority, double legacyTierFloor) {
        if (!Double.isFinite(rawPriority) || rawPriority <= 0.0) {
            return legacyTierFloor;
        }
        if (rawPriority < 5.0) {
            return legacyTierFloor + rawPriority * 30.0;
        }
        return rawPriority;
    }

    private static void forwardZoltraakLights(
            double camX, double camY, double camZ, float partialTick, LightCollectorSink sink
    ) {
        if (isZoltraakDirectBridgeConnected()) {
            return;
        }
        ZoltraakLightSnapshot snap = ZoltraakLightBridge.collectCurrentFrame(camX, camY, camZ, partialTick);
        if (snap == null || snap.isEmpty()) {
            return;
        }

        List<ZoltraakPointLight> pts = snap.pointLights();
        for (int i = 0; i < pts.size(); i++) {
            ZoltraakPointLight p = pts.get(i);
            sink.addPoint(
                    p.x(), p.y(), p.z(),
                    p.radius(), p.r(), p.g(), p.b(), p.intensity(),
                    p.softRadius(), p.castShadow(), p.volumetricWeight(),
                    normalizePriority(p.priorityScore(), LightPriority.SPELL)
            );
        }

        List<ZoltraakCapsuleLight> caps = snap.capsuleLights();
        for (int i = 0; i < caps.size(); i++) {
            ZoltraakCapsuleLight c = caps.get(i);
            sink.addCapsule(
                    c.startX(), c.startY(), c.startZ(),
                    c.endX(), c.endY(), c.endZ(),
                    c.radius(), c.coreRadius(), c.r(), c.g(), c.b(), c.intensity(),
                    c.voidDarkCore(), c.castShadow(), c.volumetricWeight(),
                    normalizePriority(c.priorityScore(), LightPriority.BEAM)
            );
        }

        // ABI v2.0 Spot + Area (Ring/Disc/Rect) lights — guarded for older Zoltraak JARs without these methods
        boolean packV20 = ArcaneLightApi.isActivePackAbiV20();
        try {
            List<ZoltraakSpotLight> spots = snap.spotLights();
            if (packV20 && spots != null && !spots.isEmpty()) {
                for (int i = 0; i < spots.size(); i++) {
                    ZoltraakSpotLight s = spots.get(i);
                    sink.addSpot(
                            s.x(), s.y(), s.z(),
                            s.dirX(), s.dirY(), s.dirZ(),
                            s.radius(), s.innerConeDeg(), s.outerConeDeg(),
                            s.r(), s.g(), s.b(), s.intensity(),
                            s.softRadius(), s.penumbraExponent(),
                            s.castShadow(), s.volumetricWeight(),
                            normalizePriority(s.priorityScore(), LightPriority.SPELL)
                    );
                }
            }

            List<ZoltraakAreaLight> areas = snap.areaLights();
            if (areas != null && !areas.isEmpty()) {
                for (int i = 0; i < areas.size(); i++) {
                    ZoltraakAreaLight a = areas.get(i);
                    double prio = normalizePriority(a.priorityScore(), LightPriority.SPELL);
                    if (packV20) {
                        AreaLightDesc.Shape shape = mapShape(a.shape());
                        sink.addArea(
                                a.x(), a.y(), a.z(),
                                a.normalX(), a.normalY(), a.normalZ(),
                                a.tangentX(), a.tangentY(), a.tangentZ(),
                                shape, a.outerRadiusOrHalfW(), a.innerRadiusOrHalfH(),
                                a.doubleSided(), a.maxRadius(),
                                a.r(), a.g(), a.b(), a.intensity(),
                                a.castShadow(), a.volumetricWeight(), prio
                        );
                    } else {
                        // Automatic ABI v1.x fallback: preserve illumination as equivalent Point light
                        float equivSoftR = Math.max(0.35f, a.outerRadiusOrHalfW() * 0.55f);
                        sink.addPoint(
                                a.x(), a.y(), a.z(),
                                a.maxRadius(), a.r(), a.g(), a.b(), a.intensity(),
                                equivSoftR, a.castShadow(), a.volumetricWeight(), prio
                        );
                    }
                }
            }
        } catch (LinkageError ignored) {
            // Older Zoltraak JAR without ABI v2.0 Spot/Area accessors — Point & Capsule already forwarded above
        }
    }

    private static AreaLightDesc.Shape mapShape(ZoltraakAreaLight.Shape shape) {
        if (shape == ZoltraakAreaLight.Shape.RING) return AreaLightDesc.Shape.RING;
        if (shape == ZoltraakAreaLight.Shape.RECT) return AreaLightDesc.Shape.RECT;
        return AreaLightDesc.Shape.DISC;
    }
}
