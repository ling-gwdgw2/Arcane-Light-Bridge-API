// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.api;

/**
 * Standardized cross-mod light priority tiers for Arcane Light Bridge.
 *
 * <p>To prevent "priority score wars" when players install many light-emitting mods simultaneously,
 * {@link LightBufferLayout#computeFairPriority(double, float, float)} asymptotically soft-caps
 * runaway raw scores above {@link #MAX_PUBLIC_PRIORITY} and smoothly weights lights by camera
 * distance beyond {@link #DEFAULT_FAIR_RANGE}. Using these shared tiers keeps multi-mod scenes
 * balanced and predictable.
 */
public final class LightPriority {

    /** Subtle ambient glow, fireflies, passive runes, decorative crystals. */
    public static final double AMBIENT = 10.0;

    /** Held torches, lanterns, glowing items, minor dynamic torches. */
    public static final double TORCH = 25.0;

    /** Projectiles, particles, minor explosions, small shields. */
    public static final double EFFECT = 60.0;

    /** Active spell casts, magic circles, directional flashlights/spotlights. */
    public static final double SPELL = 120.0;

    /** Continuous energy beams, large portals, lightning arcs. */
    public static final double BEAM = 220.0;

    /** Hero / centerpiece spells, boss ultimates, cinematic focal points. */
    public static final double HERO = 400.0;

    /**
     * Upper bound of the linear priority scale. Raw values above this threshold are smoothly
     * compressed into a bounded monotonic asymptote so no single distant mod can starve nearby lights from other mods.
     */
    public static final double MAX_PUBLIC_PRIORITY = 1000.0;

    /**
     * Immediate camera action radius in blocks within which lights retain full priority weight
     * before smooth quadratic distance attenuation applies.
     */
    public static final float DEFAULT_FAIR_RANGE = 24.0f;

    private LightPriority() {}
}
