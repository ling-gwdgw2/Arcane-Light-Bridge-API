// Copyright (c) 2026 Aling7788565. All Rights Reserved.
package com.frierenflight.arcanelight.api;

/**
 * Implemented by any mod (e.g., Zoltraak, Iron's Spells, Ars Nouveau, Cataclysm) to emit
 * real-time colored Point and Capsule lights into Arcane Light Bridge.
 */
@FunctionalInterface
public interface LightProvider {
    void collectLights(double camX, double camY, double camZ, float partialTick, LightCollectorSink sink);
}
