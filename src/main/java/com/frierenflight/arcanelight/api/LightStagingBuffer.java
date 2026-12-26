// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.api;

import java.util.Arrays;

/**
 * Reusable Pure-Java Struct-of-Arrays (SoA) light staging buffer implementing {@link LightCollectorSink}.
 *
 * <p>Accepts both zero-GC primitive overloads and record descriptors for all 4 ABI v2.0 light types
 * (Point, Capsule, Spot, and Planar Area/Ring/Disc/Rect), filtering non-finite/inactive lights
 * immediately on ingest and achieving strictly zero per-frame allocations in steady state.
 */
public final class LightStagingBuffer implements LightCollectorSink {

    private static final int DEFAULT_POINT_CAP = 128;
    private static final int DEFAULT_CAPSULE_CAP = 64;
    private static final int DEFAULT_SPOT_CAP = 32;
    private static final int DEFAULT_AREA_CAP = 32;

    static final byte SHAPE_DISC = 0;
    static final byte SHAPE_RING = 1;
    static final byte SHAPE_RECT = 2;

    private final LightBuilders.Pool builderPool = new LightBuilders.Pool();

    int pointCount = 0;
    double[] ptX;
    double[] ptY;
    double[] ptZ;
    float[] ptRadius;
    float[] ptR;
    float[] ptG;
    float[] ptB;
    float[] ptIntensity;
    float[] ptSoftRadius;
    boolean[] ptCastShadow;
    float[] ptVolWeight;
    double[] ptPriority;

    int capsuleCount = 0;
    double[] capSX;
    double[] capSY;
    double[] capSZ;
    double[] capEX;
    double[] capEY;
    double[] capEZ;
    float[] capRadius;
    float[] capCoreRadius;
    float[] capR;
    float[] capG;
    float[] capB;
    float[] capIntensity;
    boolean[] capVoidDarkCore;
    boolean[] capCastShadow;
    float[] capVolWeight;
    double[] capPriority;

    int spotCount = 0;
    double[] spX;
    double[] spY;
    double[] spZ;
    float[] spDirX;
    float[] spDirY;
    float[] spDirZ;
    float[] spRadius;
    float[] spInnerDeg;
    float[] spOuterDeg;
    float[] spR;
    float[] spG;
    float[] spB;
    float[] spIntensity;
    float[] spSoftRadius;
    float[] spPenumbraExp;
    boolean[] spCastShadow;
    float[] spVolWeight;
    double[] spPriority;

    int areaCount = 0;
    double[] arX;
    double[] arY;
    double[] arZ;
    float[] arNormX;
    float[] arNormY;
    float[] arNormZ;
    float[] arTanX;
    float[] arTanY;
    float[] arTanZ;
    byte[] arShape;
    float[] arOuterOrHalfW;
    float[] arInnerOrHalfH;
    boolean[] arDoubleSided;
    float[] arMaxRadius;
    float[] arR;
    float[] arG;
    float[] arB;
    float[] arIntensity;
    boolean[] arCastShadow;
    float[] arVolWeight;
    double[] arPriority;

    public LightStagingBuffer() {
        this(DEFAULT_POINT_CAP, DEFAULT_CAPSULE_CAP, DEFAULT_SPOT_CAP, DEFAULT_AREA_CAP);
    }

    public LightStagingBuffer(int initialPointCap, int initialCapsuleCap) {
        this(initialPointCap, initialCapsuleCap, DEFAULT_SPOT_CAP, DEFAULT_AREA_CAP);
    }

    public LightStagingBuffer(int initialPointCap, int initialCapsuleCap, int initialSpotCap, int initialAreaCap) {
        allocPointArrays(Math.max(16, initialPointCap));
        allocCapsuleArrays(Math.max(8, initialCapsuleCap));
        allocSpotArrays(Math.max(8, initialSpotCap));
        allocAreaArrays(Math.max(8, initialAreaCap));
    }

    private void allocPointArrays(int cap) {
        ptX = new double[cap];
        ptY = new double[cap];
        ptZ = new double[cap];
        ptRadius = new float[cap];
        ptR = new float[cap];
        ptG = new float[cap];
        ptB = new float[cap];
        ptIntensity = new float[cap];
        ptSoftRadius = new float[cap];
        ptCastShadow = new boolean[cap];
        ptVolWeight = new float[cap];
        ptPriority = new double[cap];
    }

    private void allocCapsuleArrays(int cap) {
        capSX = new double[cap];
        capSY = new double[cap];
        capSZ = new double[cap];
        capEX = new double[cap];
        capEY = new double[cap];
        capEZ = new double[cap];
        capRadius = new float[cap];
        capCoreRadius = new float[cap];
        capR = new float[cap];
        capG = new float[cap];
        capB = new float[cap];
        capIntensity = new float[cap];
        capVoidDarkCore = new boolean[cap];
        capCastShadow = new boolean[cap];
        capVolWeight = new float[cap];
        capPriority = new double[cap];
    }

    private void allocSpotArrays(int cap) {
        spX = new double[cap];
        spY = new double[cap];
        spZ = new double[cap];
        spDirX = new float[cap];
        spDirY = new float[cap];
        spDirZ = new float[cap];
        spRadius = new float[cap];
        spInnerDeg = new float[cap];
        spOuterDeg = new float[cap];
        spR = new float[cap];
        spG = new float[cap];
        spB = new float[cap];
        spIntensity = new float[cap];
        spSoftRadius = new float[cap];
        spPenumbraExp = new float[cap];
        spCastShadow = new boolean[cap];
        spVolWeight = new float[cap];
        spPriority = new double[cap];
    }

    private void allocAreaArrays(int cap) {
        arX = new double[cap];
        arY = new double[cap];
        arZ = new double[cap];
        arNormX = new float[cap];
        arNormY = new float[cap];
        arNormZ = new float[cap];
        arTanX = new float[cap];
        arTanY = new float[cap];
        arTanZ = new float[cap];
        arShape = new byte[cap];
        arOuterOrHalfW = new float[cap];
        arInnerOrHalfH = new float[cap];
        arDoubleSided = new boolean[cap];
        arMaxRadius = new float[cap];
        arR = new float[cap];
        arG = new float[cap];
        arB = new float[cap];
        arIntensity = new float[cap];
        arCastShadow = new boolean[cap];
        arVolWeight = new float[cap];
        arPriority = new double[cap];
    }

    private void ensurePointCapacity(int minCap) {
        if (minCap <= ptX.length) return;
        int newCap = Math.max(minCap, ptX.length * 2);
        ptX = Arrays.copyOf(ptX, newCap);
        ptY = Arrays.copyOf(ptY, newCap);
        ptZ = Arrays.copyOf(ptZ, newCap);
        ptRadius = Arrays.copyOf(ptRadius, newCap);
        ptR = Arrays.copyOf(ptR, newCap);
        ptG = Arrays.copyOf(ptG, newCap);
        ptB = Arrays.copyOf(ptB, newCap);
        ptIntensity = Arrays.copyOf(ptIntensity, newCap);
        ptSoftRadius = Arrays.copyOf(ptSoftRadius, newCap);
        ptCastShadow = Arrays.copyOf(ptCastShadow, newCap);
        ptVolWeight = Arrays.copyOf(ptVolWeight, newCap);
        ptPriority = Arrays.copyOf(ptPriority, newCap);
    }

    private void ensureCapsuleCapacity(int minCap) {
        if (minCap <= capSX.length) return;
        int newCap = Math.max(minCap, capSX.length * 2);
        capSX = Arrays.copyOf(capSX, newCap);
        capSY = Arrays.copyOf(capSY, newCap);
        capSZ = Arrays.copyOf(capSZ, newCap);
        capEX = Arrays.copyOf(capEX, newCap);
        capEY = Arrays.copyOf(capEY, newCap);
        capEZ = Arrays.copyOf(capEZ, newCap);
        capRadius = Arrays.copyOf(capRadius, newCap);
        capCoreRadius = Arrays.copyOf(capCoreRadius, newCap);
        capR = Arrays.copyOf(capR, newCap);
        capG = Arrays.copyOf(capG, newCap);
        capB = Arrays.copyOf(capB, newCap);
        capIntensity = Arrays.copyOf(capIntensity, newCap);
        capVoidDarkCore = Arrays.copyOf(capVoidDarkCore, newCap);
        capCastShadow = Arrays.copyOf(capCastShadow, newCap);
        capVolWeight = Arrays.copyOf(capVolWeight, newCap);
        capPriority = Arrays.copyOf(capPriority, newCap);
    }

    private void ensureSpotCapacity(int minCap) {
        if (minCap <= spX.length) return;
        int newCap = Math.max(minCap, spX.length * 2);
        spX = Arrays.copyOf(spX, newCap);
        spY = Arrays.copyOf(spY, newCap);
        spZ = Arrays.copyOf(spZ, newCap);
        spDirX = Arrays.copyOf(spDirX, newCap);
        spDirY = Arrays.copyOf(spDirY, newCap);
        spDirZ = Arrays.copyOf(spDirZ, newCap);
        spRadius = Arrays.copyOf(spRadius, newCap);
        spInnerDeg = Arrays.copyOf(spInnerDeg, newCap);
        spOuterDeg = Arrays.copyOf(spOuterDeg, newCap);
        spR = Arrays.copyOf(spR, newCap);
        spG = Arrays.copyOf(spG, newCap);
        spB = Arrays.copyOf(spB, newCap);
        spIntensity = Arrays.copyOf(spIntensity, newCap);
        spSoftRadius = Arrays.copyOf(spSoftRadius, newCap);
        spPenumbraExp = Arrays.copyOf(spPenumbraExp, newCap);
        spCastShadow = Arrays.copyOf(spCastShadow, newCap);
        spVolWeight = Arrays.copyOf(spVolWeight, newCap);
        spPriority = Arrays.copyOf(spPriority, newCap);
    }

    private void ensureAreaCapacity(int minCap) {
        if (minCap <= arX.length) return;
        int newCap = Math.max(minCap, arX.length * 2);
        arX = Arrays.copyOf(arX, newCap);
        arY = Arrays.copyOf(arY, newCap);
        arZ = Arrays.copyOf(arZ, newCap);
        arNormX = Arrays.copyOf(arNormX, newCap);
        arNormY = Arrays.copyOf(arNormY, newCap);
        arNormZ = Arrays.copyOf(arNormZ, newCap);
        arTanX = Arrays.copyOf(arTanX, newCap);
        arTanY = Arrays.copyOf(arTanY, newCap);
        arTanZ = Arrays.copyOf(arTanZ, newCap);
        arShape = Arrays.copyOf(arShape, newCap);
        arOuterOrHalfW = Arrays.copyOf(arOuterOrHalfW, newCap);
        arInnerOrHalfH = Arrays.copyOf(arInnerOrHalfH, newCap);
        arDoubleSided = Arrays.copyOf(arDoubleSided, newCap);
        arMaxRadius = Arrays.copyOf(arMaxRadius, newCap);
        arR = Arrays.copyOf(arR, newCap);
        arG = Arrays.copyOf(arG, newCap);
        arB = Arrays.copyOf(arB, newCap);
        arIntensity = Arrays.copyOf(arIntensity, newCap);
        arCastShadow = Arrays.copyOf(arCastShadow, newCap);
        arVolWeight = Arrays.copyOf(arVolWeight, newCap);
        arPriority = Arrays.copyOf(arPriority, newCap);
    }

    public void clear() {
        pointCount = 0;
        capsuleCount = 0;
        spotCount = 0;
        areaCount = 0;
    }

    public int pointCount() {
        return pointCount;
    }

    public int capsuleCount() {
        return capsuleCount;
    }

    public int spotCount() {
        return spotCount;
    }

    public int areaCount() {
        return areaCount;
    }

    public boolean isEmpty() {
        return pointCount == 0 && capsuleCount == 0 && spotCount == 0 && areaCount == 0;
    }

    @Override
    public LightBuilders.PointBuilder point() {
        return builderPool.point(this);
    }

    @Override
    public LightBuilders.CapsuleBuilder capsule() {
        return builderPool.capsule(this);
    }

    @Override
    public LightBuilders.SpotBuilder spot() {
        return builderPool.spot(this);
    }

    @Override
    public LightBuilders.AreaBuilder ring() {
        return builderPool.ring(this);
    }

    @Override
    public LightBuilders.AreaBuilder disc() {
        return builderPool.disc(this);
    }

    @Override
    public LightBuilders.AreaBuilder rect() {
        return builderPool.rect(this);
    }

    @Override
    public void addPoint(PointLightDesc light) {
        if (light == null || !light.isActive()) {
            return;
        }
        addPoint(
                light.x(), light.y(), light.z(),
                light.radius(), light.r(), light.g(), light.b(), light.intensity(),
                light.softRadius(), light.castShadow(), light.volumetricWeight(), light.priorityScore()
        );
    }

    static boolean hasVisibleColor(float r, float g, float b) {
        float sr = (Float.isFinite(r) && r > 0.0f) ? r : 0.0f;
        float sg = (Float.isFinite(g) && g > 0.0f) ? g : 0.0f;
        float sb = (Float.isFinite(b) && b > 0.0f) ? b : 0.0f;
        return Math.max(sr, Math.max(sg, sb)) > 1.0e-4f;
    }

    @Override
    public void addPoint(
            double x, double y, double z, float radius,
            float r, float g, float b, float intensity,
            float softRadius, boolean castShadow,
            float volumetricWeight, double priorityScore
    ) {
        if (!Float.isFinite(radius) || radius <= 0.05f
                || !Float.isFinite(intensity) || intensity <= 1.0e-4f
                || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || !hasVisibleColor(r, g, b)) {
            return;
        }
        int idx = pointCount;
        ensurePointCapacity(idx + 1);
        ptX[idx] = x;
        ptY[idx] = y;
        ptZ[idx] = z;
        ptRadius[idx] = radius;
        ptR[idx] = r;
        ptG[idx] = g;
        ptB[idx] = b;
        ptIntensity[idx] = intensity;
        ptSoftRadius[idx] = softRadius;
        ptCastShadow[idx] = castShadow;
        ptVolWeight[idx] = volumetricWeight;
        ptPriority[idx] = priorityScore;
        pointCount = idx + 1;
    }

    @Override
    public void addCapsule(CapsuleLightDesc light) {
        if (light == null || !light.isActive()) {
            return;
        }
        addCapsule(
                light.startX(), light.startY(), light.startZ(),
                light.endX(), light.endY(), light.endZ(),
                light.radius(), light.coreRadius(),
                light.r(), light.g(), light.b(), light.intensity(),
                light.voidDarkCore(), light.castShadow(), light.volumetricWeight(), light.priorityScore()
        );
    }

    @Override
    public void addCapsule(
            double startX, double startY, double startZ,
            double endX, double endY, double endZ,
            float radius, float coreRadius,
            float r, float g, float b, float intensity,
            boolean voidDarkCore, boolean castShadow,
            float volumetricWeight, double priorityScore
    ) {
        if (!Float.isFinite(radius) || radius <= 0.05f
                || !Float.isFinite(intensity) || intensity <= 1.0e-4f
                || !Double.isFinite(startX) || !Double.isFinite(startY) || !Double.isFinite(startZ)
                || !Double.isFinite(endX) || !Double.isFinite(endY) || !Double.isFinite(endZ)
                || !hasVisibleColor(r, g, b)) {
            return;
        }
        int idx = capsuleCount;
        ensureCapsuleCapacity(idx + 1);
        capSX[idx] = startX;
        capSY[idx] = startY;
        capSZ[idx] = startZ;
        capEX[idx] = endX;
        capEY[idx] = endY;
        capEZ[idx] = endZ;
        capRadius[idx] = radius;
        capCoreRadius[idx] = coreRadius;
        capR[idx] = r;
        capG[idx] = g;
        capB[idx] = b;
        capIntensity[idx] = intensity;
        capVoidDarkCore[idx] = voidDarkCore;
        capCastShadow[idx] = castShadow;
        capVolWeight[idx] = volumetricWeight;
        capPriority[idx] = priorityScore;
        capsuleCount = idx + 1;
    }

    @Override
    public void addSpot(SpotLightDesc light) {
        if (light == null || !light.isActive()) {
            return;
        }
        addSpot(
                light.x(), light.y(), light.z(),
                light.dirX(), light.dirY(), light.dirZ(),
                light.radius(), light.innerConeDeg(), light.outerConeDeg(),
                light.r(), light.g(), light.b(), light.intensity(),
                light.softRadius(), light.penumbraExponent(),
                light.castShadow(), light.volumetricWeight(), light.priorityScore()
        );
    }

    @Override
    public void addSpot(
            double x, double y, double z,
            float dirX, float dirY, float dirZ,
            float radius, float innerConeDeg, float outerConeDeg,
            float r, float g, float b, float intensity,
            float softRadius, float penumbraExponent,
            boolean castShadow, float volumetricWeight, double priorityScore
    ) {
        double dirLenSq = (double) dirX * dirX + (double) dirY * dirY + (double) dirZ * dirZ;
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || !Float.isFinite(dirX) || !Float.isFinite(dirY) || !Float.isFinite(dirZ)
                || dirLenSq <= 1.0e-8
                || !Float.isFinite(radius) || radius <= 0.05f
                || !Float.isFinite(outerConeDeg) || outerConeDeg <= 0.1f
                || !Float.isFinite(intensity) || intensity <= 1.0e-4f
                || !hasVisibleColor(r, g, b)) {
            return;
        }
        int idx = spotCount;
        ensureSpotCapacity(idx + 1);
        double invLen = 1.0 / Math.sqrt(dirLenSq);
        spX[idx] = x;
        spY[idx] = y;
        spZ[idx] = z;
        spDirX[idx] = (float) (dirX * invLen);
        spDirY[idx] = (float) (dirY * invLen);
        spDirZ[idx] = (float) (dirZ * invLen);
        spRadius[idx] = radius;
        spInnerDeg[idx] = Float.isFinite(innerConeDeg) ? innerConeDeg : 0.0f;
        spOuterDeg[idx] = outerConeDeg;
        spR[idx] = r;
        spG[idx] = g;
        spB[idx] = b;
        spIntensity[idx] = intensity;
        spSoftRadius[idx] = softRadius;
        spPenumbraExp[idx] = penumbraExponent;
        spCastShadow[idx] = castShadow;
        spVolWeight[idx] = volumetricWeight;
        spPriority[idx] = priorityScore;
        spotCount = idx + 1;
    }

    @Override
    public void addArea(AreaLightDesc light) {
        if (light == null || !light.isActive()) {
            return;
        }
        addArea(
                light.x(), light.y(), light.z(),
                light.normalX(), light.normalY(), light.normalZ(),
                light.tangentX(), light.tangentY(), light.tangentZ(),
                light.shape(), light.outerRadiusOrHalfW(), light.innerRadiusOrHalfH(),
                light.doubleSided(), light.maxRadius(),
                light.r(), light.g(), light.b(), light.intensity(),
                light.castShadow(), light.volumetricWeight(), light.priorityScore()
        );
    }

    @Override
    public void addArea(
            double x, double y, double z,
            float normalX, float normalY, float normalZ,
            float tangentX, float tangentY, float tangentZ,
            AreaLightDesc.Shape shape,
            float outerRadiusOrHalfW, float innerRadiusOrHalfH,
            boolean doubleSided, float maxRadius,
            float r, float g, float b, float intensity,
            boolean castShadow, float volumetricWeight, double priorityScore
    ) {
        double nLenSq = (double) normalX * normalX + (double) normalY * normalY + (double) normalZ * normalZ;
        if (shape == null
                || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || !Float.isFinite(normalX) || !Float.isFinite(normalY) || !Float.isFinite(normalZ)
                || nLenSq <= 1.0e-8
                || !Float.isFinite(outerRadiusOrHalfW) || outerRadiusOrHalfW <= 0.02f
                || (shape == AreaLightDesc.Shape.RECT && (!Float.isFinite(innerRadiusOrHalfH) || innerRadiusOrHalfH <= 0.02f))
                || !Float.isFinite(maxRadius) || maxRadius <= 0.05f
                || !Float.isFinite(intensity) || intensity <= 1.0e-4f
                || !hasVisibleColor(r, g, b)) {
            return;
        }
        double invN = 1.0 / Math.sqrt(nLenSq);
        double nx = normalX * invN;
        double ny = normalY * invN;
        double nz = normalZ * invN;

        // Normalize tangent in double before Gram-Schmidt orthogonalization against normal
        double tx = Float.isFinite(tangentX) ? (double) tangentX : 1.0;
        double ty = Float.isFinite(tangentY) ? (double) tangentY : 0.0;
        double tz = Float.isFinite(tangentZ) ? (double) tangentZ : 0.0;
        double rawTLenSq = tx * tx + ty * ty + tz * tz;
        double tLenSq = 0.0;
        if (rawTLenSq > 1.0e-12) {
            double invRawT = 1.0 / Math.sqrt(rawTLenSq);
            tx *= invRawT;
            ty *= invRawT;
            tz *= invRawT;
            double dotTN = tx * nx + ty * ny + tz * nz;
            tx -= nx * dotTN;
            ty -= ny * dotTN;
            tz -= nz * dotTN;
            tLenSq = tx * tx + ty * ty + tz * tz;
        }
        if (tLenSq <= 1.0e-6) {
            // Pick arbitrary stable axis least aligned with normal
            if (Math.abs(ny) < 0.9) {
                tx = -nz;
                ty = 0.0;
                tz = nx;
            } else {
                tx = 1.0;
                ty = 0.0;
                tz = 0.0;
                double dotTN = tx * nx;
                tx -= nx * dotTN;
                ty -= ny * dotTN;
                tz -= nz * dotTN;
            }
            tLenSq = tx * tx + ty * ty + tz * tz;
        }
        double invT = 1.0 / Math.sqrt(Math.max(tLenSq, 1.0e-12));
        float fNx = (float) nx;
        float fNy = (float) ny;
        float fNz = (float) nz;
        float fTx = (float) (tx * invT);
        float fTy = (float) (ty * invT);
        float fTz = (float) (tz * invT);

        int idx = areaCount;
        ensureAreaCapacity(idx + 1);
        arX[idx] = x;
        arY[idx] = y;
        arZ[idx] = z;
        arNormX[idx] = fNx;
        arNormY[idx] = fNy;
        arNormZ[idx] = fNz;
        arTanX[idx] = fTx;
        arTanY[idx] = fTy;
        arTanZ[idx] = fTz;
        arShape[idx] = (shape == AreaLightDesc.Shape.RECT) ? SHAPE_RECT
                : (shape == AreaLightDesc.Shape.RING ? SHAPE_RING : SHAPE_DISC);
        arOuterOrHalfW[idx] = outerRadiusOrHalfW;
        arInnerOrHalfH[idx] = Float.isFinite(innerRadiusOrHalfH) ? innerRadiusOrHalfH : 0.0f;
        arDoubleSided[idx] = doubleSided;
        arMaxRadius[idx] = maxRadius;
        arR[idx] = r;
        arG[idx] = g;
        arB[idx] = b;
        arIntensity[idx] = intensity;
        arCastShadow[idx] = castShadow;
        arVolWeight[idx] = volumetricWeight;
        arPriority[idx] = priorityScore;
        areaCount = idx + 1;
    }
}
