// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.api;

/**
 * Implemented by any mod (e.g., Zoltraak, Iron's Spells, Ars Nouveau, Cataclysm) to emit
 * real-time colored Point, 3D Capsule/Beam, Directional Spot, and Planar Area/Ring/Disc/Rect
 * lights into Arcane Light Bridge.
 */
@FunctionalInterface
public interface LightProvider {
    void collectLights(double camX, double camY, double camZ, float partialTick, LightCollectorSink sink);
}
