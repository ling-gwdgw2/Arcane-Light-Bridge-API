// Copyright (c) 2026 Aling7788565. All Rights Reserved.
package com.frierenflight.arcanelight.api;

import java.util.Arrays;

/**
 * Reusable Pure-Java Struct-of-Arrays (SoA) light staging buffer implementing {@link LightCollectorSink}.
 *
 * <p>Accepts both zero-GC primitive overloads and legacy {@link PointLightDesc}/{@link CapsuleLightDesc}
 * records, filters non-finite/inactive lights immediately on ingest, and grows automatically only if
 * a frame exceeds prior peak capacity—achieving strictly zero per-frame allocations in steady state.
 */
public final class LightStagingBuffer implements LightCollectorSink {

    private static final int DEFAULT_POINT_CAP = 128;
    private static final int DEFAULT_CAPSULE_CAP = 64;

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

    public LightStagingBuffer() {
        this(DEFAULT_POINT_CAP, DEFAULT_CAPSULE_CAP);
    }

    public LightStagingBuffer(int initialPointCap, int initialCapsuleCap) {
        int pCap = Math.max(16, initialPointCap);
        int cCap = Math.max(8, initialCapsuleCap);
        allocPointArrays(pCap);
        allocCapsuleArrays(cCap);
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

    public void clear() {
        pointCount = 0;
        capsuleCount = 0;
    }

    public int pointCount() {
        return pointCount;
    }

    public int capsuleCount() {
        return capsuleCount;
    }

    public boolean isEmpty() {
        return pointCount == 0 && capsuleCount == 0;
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

    @Override
    public void addPoint(
            double x, double y, double z, float radius,
            float r, float g, float b, float intensity,
            float softRadius, boolean castShadow,
            float volumetricWeight, double priorityScore
    ) {
        if (!Float.isFinite(radius) || radius <= 0.05f
                || !Float.isFinite(intensity) || intensity <= 1.0e-4f
                || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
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
                || !Double.isFinite(endX) || !Double.isFinite(endY) || !Double.isFinite(endZ)) {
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
}
