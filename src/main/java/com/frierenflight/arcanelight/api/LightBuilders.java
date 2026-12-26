// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.api;

/**
 * Zero-GC reusable fluent builders for all 4 ABI v2.0 light types ({@link PointBuilder},
 * {@link CapsuleBuilder}, {@link SpotBuilder}, {@link AreaBuilder}).
 *
 * <p>Obtained via {@link LightCollectorSink#point()}, {@link LightCollectorSink#capsule()},
 * {@link LightCollectorSink#spot()}, {@link LightCollectorSink#ring()},
 * {@link LightCollectorSink#disc()}, or {@link LightCollectorSink#rect()}.
 *
 * <p><b>Usage pattern</b> (zero per-frame heap allocations, impossible to mix up float arguments):
 * <pre>{@code
 * sink.point()
 *     .pos(x, y, z)
 *     .radius(18.0f)
 *     .colorSrgb(0x38D4FF)
 *     .intensity(2.2f)
 *     .shadow(true)
 *     .volumetric(0.8f)
 *     .priority(LightPriority.SPELL)
 *     .emit();
 * }</pre>
 *
 * <p><b>Important</b>: Builders are single-use per chain and reused across emissions — call
 * {@code .emit()} before starting another builder of the same light type on the same thread.
 */
public final class LightBuilders {

    private static final ThreadLocal<Pool> THREAD_LOCAL_POOL = new ThreadLocal<>();

    private LightBuilders() {}

    /** Returns the per-thread reusable builder pool (used as default fallback for custom sinks). */
    public static Pool threadLocalPool() {
        Pool pool = THREAD_LOCAL_POOL.get();
        if (pool == null) {
            pool = new Pool();
            THREAD_LOCAL_POOL.set(pool);
        }
        return pool;
    }

    /**
     * Clears any retained sink references in the current thread's builder pool and removes the
     * {@link ThreadLocal} entry so abandoned or throwing custom-sink chains cannot pin references.
     */
    public static void clearThreadLocalPool() {
        Pool pool = THREAD_LOCAL_POOL.get();
        if (pool != null) {
            pool.clearSinkReferences();
            THREAD_LOCAL_POOL.remove();
        }
    }

    /** Per-sink (or per-thread) container holding one reusable builder instance per light type. */
    public static final class Pool {
        private final PointBuilder point = new PointBuilder();
        private final CapsuleBuilder capsule = new CapsuleBuilder();
        private final SpotBuilder spot = new SpotBuilder();
        private final AreaBuilder area = new AreaBuilder();

        /** Clears any retained {@link LightCollectorSink} references on all pooled builders. */
        public void clearSinkReferences() {
            point.clearSink();
            capsule.clearSink();
            spot.clearSink();
            area.clearSink();
        }

        public PointBuilder point(LightCollectorSink sink) {
            return point.reset(sink);
        }

        public CapsuleBuilder capsule(LightCollectorSink sink) {
            return capsule.reset(sink);
        }

        public SpotBuilder spot(LightCollectorSink sink) {
            return spot.reset(sink);
        }

        public AreaBuilder ring(LightCollectorSink sink) {
            return area.reset(sink, AreaLightDesc.Shape.RING);
        }

        public AreaBuilder disc(LightCollectorSink sink) {
            return area.reset(sink, AreaLightDesc.Shape.DISC);
        }

        public AreaBuilder rect(LightCollectorSink sink) {
            return area.reset(sink, AreaLightDesc.Shape.RECT);
        }
    }

    public static final class PointBuilder {
        private LightCollectorSink sink;
        private double x, y, z;
        private float radius;
        private float r, g, b;
        private float intensity;
        private float softRadius;
        private boolean castShadow;
        private float volumetricWeight;
        private double priorityScore;

        PointBuilder reset(LightCollectorSink sink) {
            this.sink = sink;
            this.x = 0.0;
            this.y = 0.0;
            this.z = 0.0;
            this.radius = 12.0f;
            this.r = 1.0f;
            this.g = 1.0f;
            this.b = 1.0f;
            this.intensity = 1.5f;
            this.softRadius = 0.35f;
            this.castShadow = false;
            this.volumetricWeight = 0.0f;
            this.priorityScore = LightPriority.EFFECT;
            return this;
        }

        public PointBuilder pos(double x, double y, double z) {
            this.x = x; this.y = y; this.z = z;
            return this;
        }

        public PointBuilder radius(float radius) {
            this.radius = radius;
            return this;
        }

        public PointBuilder colorSrgb(int srgbHex) {
            this.r = LightColor.redFromSrgb(srgbHex);
            this.g = LightColor.greenFromSrgb(srgbHex);
            this.b = LightColor.blueFromSrgb(srgbHex);
            return this;
        }

        public PointBuilder colorRgb(int r255, int g255, int b255) {
            this.r = LightColor.srgbByteToLinear(r255);
            this.g = LightColor.srgbByteToLinear(g255);
            this.b = LightColor.srgbByteToLinear(b255);
            return this;
        }

        public PointBuilder colorLinear(float r, float g, float b) {
            this.r = r; this.g = g; this.b = b;
            return this;
        }

        public PointBuilder intensity(float intensity) {
            this.intensity = intensity;
            return this;
        }

        public PointBuilder softRadius(float softRadius) {
            this.softRadius = softRadius;
            return this;
        }

        public PointBuilder shadow(boolean castShadow) {
            this.castShadow = castShadow;
            return this;
        }

        public PointBuilder volumetric(float weight) {
            this.volumetricWeight = weight;
            return this;
        }

        public PointBuilder priority(double priorityScore) {
            this.priorityScore = priorityScore;
            return this;
        }

        void clearSink() {
            this.sink = null;
        }

        public void emit() {
            LightCollectorSink target = this.sink;
            this.sink = null;
            if (target != null) {
                target.addPoint(x, y, z, radius, r, g, b, intensity, softRadius, castShadow, volumetricWeight, priorityScore);
            }
        }
    }

    public static final class CapsuleBuilder {
        private LightCollectorSink sink;
        private double sx, sy, sz;
        private double ex, ey, ez;
        private float radius;
        private float coreRadius;
        private float r, g, b;
        private float intensity;
        private boolean voidDarkCore;
        private boolean castShadow;
        private float volumetricWeight;
        private double priorityScore;

        CapsuleBuilder reset(LightCollectorSink sink) {
            this.sink = sink;
            this.sx = 0.0; this.sy = 0.0; this.sz = 0.0;
            this.ex = 0.0; this.ey = 1.0; this.ez = 0.0;
            this.radius = 16.0f;
            this.coreRadius = 0.30f;
            this.r = 1.0f; this.g = 1.0f; this.b = 1.0f;
            this.intensity = 2.0f;
            this.voidDarkCore = false;
            this.castShadow = true;
            this.volumetricWeight = 0.75f;
            this.priorityScore = LightPriority.BEAM;
            return this;
        }

        public CapsuleBuilder from(double sx, double sy, double sz) {
            this.sx = sx; this.sy = sy; this.sz = sz;
            return this;
        }

        public CapsuleBuilder to(double ex, double ey, double ez) {
            this.ex = ex; this.ey = ey; this.ez = ez;
            return this;
        }

        public CapsuleBuilder segment(double sx, double sy, double sz, double ex, double ey, double ez) {
            this.sx = sx; this.sy = sy; this.sz = sz;
            this.ex = ex; this.ey = ey; this.ez = ez;
            return this;
        }

        public CapsuleBuilder radius(float radius) {
            this.radius = radius;
            return this;
        }

        public CapsuleBuilder coreRadius(float coreRadius) {
            this.coreRadius = coreRadius;
            return this;
        }

        public CapsuleBuilder colorSrgb(int srgbHex) {
            this.r = LightColor.redFromSrgb(srgbHex);
            this.g = LightColor.greenFromSrgb(srgbHex);
            this.b = LightColor.blueFromSrgb(srgbHex);
            return this;
        }

        public CapsuleBuilder colorRgb(int r255, int g255, int b255) {
            this.r = LightColor.srgbByteToLinear(r255);
            this.g = LightColor.srgbByteToLinear(g255);
            this.b = LightColor.srgbByteToLinear(b255);
            return this;
        }

        public CapsuleBuilder colorLinear(float r, float g, float b) {
            this.r = r; this.g = g; this.b = b;
            return this;
        }

        public CapsuleBuilder intensity(float intensity) {
            this.intensity = intensity;
            return this;
        }

        public CapsuleBuilder voidDarkCore(boolean voidDarkCore) {
            this.voidDarkCore = voidDarkCore;
            return this;
        }

        public CapsuleBuilder shadow(boolean castShadow) {
            this.castShadow = castShadow;
            return this;
        }

        public CapsuleBuilder volumetric(float weight) {
            this.volumetricWeight = weight;
            return this;
        }

        public CapsuleBuilder priority(double priorityScore) {
            this.priorityScore = priorityScore;
            return this;
        }

        void clearSink() {
            this.sink = null;
        }

        public void emit() {
            LightCollectorSink target = this.sink;
            this.sink = null;
            if (target != null) {
                target.addCapsule(
                        sx, sy, sz, ex, ey, ez, radius, coreRadius,
                        r, g, b, intensity, voidDarkCore, castShadow, volumetricWeight, priorityScore
                );
            }
        }
    }

    public static final class SpotBuilder {
        private LightCollectorSink sink;
        private double x, y, z;
        private float dirX, dirY, dirZ;
        private float radius;
        private float innerConeDeg;
        private float outerConeDeg;
        private float r, g, b;
        private float intensity;
        private float softRadius;
        private float penumbraExponent;
        private boolean castShadow;
        private float volumetricWeight;
        private double priorityScore;

        SpotBuilder reset(LightCollectorSink sink) {
            this.sink = sink;
            this.x = 0.0; this.y = 0.0; this.z = 0.0;
            this.dirX = 0.0f; this.dirY = -1.0f; this.dirZ = 0.0f;
            this.radius = 20.0f;
            this.innerConeDeg = 15.0f;
            this.outerConeDeg = 30.0f;
            this.r = 1.0f; this.g = 1.0f; this.b = 1.0f;
            this.intensity = 2.5f;
            this.softRadius = 0.35f;
            this.penumbraExponent = 1.0f;
            this.castShadow = true;
            this.volumetricWeight = 0.6f;
            this.priorityScore = LightPriority.SPELL;
            return this;
        }

        public SpotBuilder pos(double x, double y, double z) {
            this.x = x; this.y = y; this.z = z;
            return this;
        }

        public SpotBuilder dir(float dirX, float dirY, float dirZ) {
            this.dirX = dirX; this.dirY = dirY; this.dirZ = dirZ;
            return this;
        }

        public SpotBuilder radius(float radius) {
            this.radius = radius;
            return this;
        }

        public SpotBuilder cone(float innerDeg, float outerDeg) {
            this.innerConeDeg = innerDeg;
            this.outerConeDeg = outerDeg;
            return this;
        }

        public SpotBuilder colorSrgb(int srgbHex) {
            this.r = LightColor.redFromSrgb(srgbHex);
            this.g = LightColor.greenFromSrgb(srgbHex);
            this.b = LightColor.blueFromSrgb(srgbHex);
            return this;
        }

        public SpotBuilder colorRgb(int r255, int g255, int b255) {
            this.r = LightColor.srgbByteToLinear(r255);
            this.g = LightColor.srgbByteToLinear(g255);
            this.b = LightColor.srgbByteToLinear(b255);
            return this;
        }

        public SpotBuilder colorLinear(float r, float g, float b) {
            this.r = r; this.g = g; this.b = b;
            return this;
        }

        public SpotBuilder intensity(float intensity) {
            this.intensity = intensity;
            return this;
        }

        public SpotBuilder softRadius(float softRadius) {
            this.softRadius = softRadius;
            return this;
        }

        public SpotBuilder penumbra(float exponent) {
            this.penumbraExponent = exponent;
            return this;
        }

        public SpotBuilder shadow(boolean castShadow) {
            this.castShadow = castShadow;
            return this;
        }

        public SpotBuilder volumetric(float weight) {
            this.volumetricWeight = weight;
            return this;
        }

        public SpotBuilder priority(double priorityScore) {
            this.priorityScore = priorityScore;
            return this;
        }

        void clearSink() {
            this.sink = null;
        }

        public void emit() {
            LightCollectorSink target = this.sink;
            this.sink = null;
            if (target != null) {
                target.addSpot(
                        x, y, z, dirX, dirY, dirZ, radius, innerConeDeg, outerConeDeg,
                        r, g, b, intensity, softRadius, penumbraExponent,
                        castShadow, volumetricWeight, priorityScore
                );
            }
        }
    }

    public static final class AreaBuilder {
        private LightCollectorSink sink;
        private double x, y, z;
        private float nx, ny, nz;
        private float tx, ty, tz;
        private AreaLightDesc.Shape shape;
        private float outerOrHalfW;
        private float innerOrHalfH;
        private boolean doubleSided;
        private float maxRadius;
        private float r, g, b;
        private float intensity;
        private boolean castShadow;
        private float volumetricWeight;
        private boolean volumetricOverridden;
        private double priorityScore;

        private static float defaultVolumetricFor(AreaLightDesc.Shape shape) {
            if (shape == AreaLightDesc.Shape.RING) return 0.45f;
            if (shape == AreaLightDesc.Shape.DISC) return 0.35f;
            return 0.40f;
        }

        AreaBuilder reset(LightCollectorSink sink, AreaLightDesc.Shape shape) {
            this.sink = sink;
            this.x = 0.0; this.y = 0.0; this.z = 0.0;
            this.nx = 0.0f; this.ny = 1.0f; this.nz = 0.0f;
            this.tx = 1.0f; this.ty = 0.0f; this.tz = 0.0f;
            this.shape = shape != null ? shape : AreaLightDesc.Shape.DISC;
            this.outerOrHalfW = 1.5f;
            this.innerOrHalfH = (this.shape == AreaLightDesc.Shape.RING) ? 1.0f
                    : (this.shape == AreaLightDesc.Shape.RECT ? 1.5f : 0.0f);
            this.doubleSided = true;
            this.maxRadius = 14.0f;
            this.r = 1.0f; this.g = 1.0f; this.b = 1.0f;
            this.intensity = 2.0f;
            this.castShadow = false;
            this.volumetricWeight = defaultVolumetricFor(this.shape);
            this.volumetricOverridden = false;
            this.priorityScore = LightPriority.SPELL;
            return this;
        }

        public AreaBuilder pos(double x, double y, double z) {
            this.x = x; this.y = y; this.z = z;
            return this;
        }

        public AreaBuilder normal(float nx, float ny, float nz) {
            this.nx = nx; this.ny = ny; this.nz = nz;
            return this;
        }

        public AreaBuilder tangent(float tx, float ty, float tz) {
            this.tx = tx; this.ty = ty; this.tz = tz;
            return this;
        }

        /** Configures emitter as a hollow Ring / Magic Circle. */
        public AreaBuilder ring(float outerRadius, float innerRadius) {
            this.shape = AreaLightDesc.Shape.RING;
            this.outerOrHalfW = outerRadius;
            this.innerOrHalfH = innerRadius;
            if (!this.volumetricOverridden) {
                this.volumetricWeight = defaultVolumetricFor(this.shape);
            }
            return this;
        }

        /** Configures emitter as a filled Disc. */
        public AreaBuilder disc(float radius) {
            this.shape = AreaLightDesc.Shape.DISC;
            this.outerOrHalfW = radius;
            this.innerOrHalfH = 0.0f;
            if (!this.volumetricOverridden) {
                this.volumetricWeight = defaultVolumetricFor(this.shape);
            }
            return this;
        }

        /** Configures emitter as an oriented Rectangle (portal / light panel). */
        public AreaBuilder rect(float halfWidth, float halfHeight) {
            this.shape = AreaLightDesc.Shape.RECT;
            this.outerOrHalfW = halfWidth;
            this.innerOrHalfH = halfHeight;
            if (!this.volumetricOverridden) {
                this.volumetricWeight = defaultVolumetricFor(this.shape);
            }
            return this;
        }

        public AreaBuilder doubleSided(boolean doubleSided) {
            this.doubleSided = doubleSided;
            return this;
        }

        public AreaBuilder singleSided() {
            this.doubleSided = false;
            return this;
        }

        public AreaBuilder maxRadius(float maxRadius) {
            this.maxRadius = maxRadius;
            return this;
        }

        /** Alias for {@link #maxRadius(float)}. */
        public AreaBuilder radius(float maxRadius) {
            this.maxRadius = maxRadius;
            return this;
        }

        public AreaBuilder colorSrgb(int srgbHex) {
            this.r = LightColor.redFromSrgb(srgbHex);
            this.g = LightColor.greenFromSrgb(srgbHex);
            this.b = LightColor.blueFromSrgb(srgbHex);
            return this;
        }

        public AreaBuilder colorRgb(int r255, int g255, int b255) {
            this.r = LightColor.srgbByteToLinear(r255);
            this.g = LightColor.srgbByteToLinear(g255);
            this.b = LightColor.srgbByteToLinear(b255);
            return this;
        }

        public AreaBuilder colorLinear(float r, float g, float b) {
            this.r = r; this.g = g; this.b = b;
            return this;
        }

        public AreaBuilder intensity(float intensity) {
            this.intensity = intensity;
            return this;
        }

        public AreaBuilder shadow(boolean castShadow) {
            this.castShadow = castShadow;
            return this;
        }

        public AreaBuilder volumetric(float weight) {
            this.volumetricWeight = weight;
            this.volumetricOverridden = true;
            return this;
        }

        public AreaBuilder priority(double priorityScore) {
            this.priorityScore = priorityScore;
            return this;
        }

        void clearSink() {
            this.sink = null;
        }

        public void emit() {
            LightCollectorSink target = this.sink;
            this.sink = null;
            if (target != null) {
                target.addArea(
                        x, y, z, nx, ny, nz, tx, ty, tz, shape,
                        outerOrHalfW, innerOrHalfH, doubleSided, maxRadius,
                        r, g, b, intensity, castShadow, volumetricWeight, priorityScore
                );
            }
        }
    }
}
