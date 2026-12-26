// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.api;

/**
 * Pure-Java 17+ zero-allocation color conversion utility for Arcane Light Bridge.
 *
 * <p>Minecraft colors (hex {@code 0xRRGGBB}, {@code 0xAARRGGBB}, {@code DyeColor}, particle RGB)
 * are encoded in perceptual <b>sRGB</b>, whereas shader lighting operates in physical <b>Linear HDR</b>.
 * Passing raw sRGB values directly washes out colored lights; use this helper (or
 * {@code .colorSrgb(0xRRGGBB)} on {@link LightBuilders}) to convert with a 1-lookup 256-entry
 * exact IEC 61966-2-1 sRGB LUT.
 */
public final class LightColor {

    private static final float[] SRGB_BYTE_LUT = new float[256];

    static {
        for (int i = 0; i < 256; i++) {
            SRGB_BYTE_LUT[i] = srgbChannelToLinear(i / 255.0f);
        }
    }

    private LightColor() {}

    /**
     * Converts a single 8-bit sRGB channel ({@code 0..255}) into Linear light intensity ({@code 0.0..1.0})
     * via a precomputed 256-entry exact IEC 61966-2-1 LUT (zero allocations, zero {@code Math.pow}).
     */
    public static float srgbByteToLinear(int channel) {
        if (channel <= 0) return 0.0f;
        if (channel >= 255) return 1.0f;
        return SRGB_BYTE_LUT[channel];
    }

    /**
     * Converts a normalized sRGB channel ({@code 0.0..1.0}) into Linear light intensity ({@code 0.0..1.0})
     * using the exact IEC 61966-2-1 transfer function.
     */
    public static float srgbChannelToLinear(float srgb) {
        if (Float.isNaN(srgb) || srgb <= 0.0f) return 0.0f;
        if (srgb >= 1.0f) return 1.0f;
        if (srgb <= 0.04045f) {
            return srgb / 12.92f;
        }
        return (float) Math.pow((srgb + 0.055) / 1.055, 2.4);
    }

    /** Extracts and linearizes the red channel from a packed sRGB {@code 0xRRGGBB} or {@code 0xAARRGGBB} integer. */
    public static float redFromSrgb(int srgbHex) {
        return SRGB_BYTE_LUT[(srgbHex >>> 16) & 0xFF];
    }

    /** Extracts and linearizes the green channel from a packed sRGB {@code 0xRRGGBB} or {@code 0xAARRGGBB} integer. */
    public static float greenFromSrgb(int srgbHex) {
        return SRGB_BYTE_LUT[(srgbHex >>> 8) & 0xFF];
    }

    /** Extracts and linearizes the blue channel from a packed sRGB {@code 0xRRGGBB} or {@code 0xAARRGGBB} integer. */
    public static float blueFromSrgb(int srgbHex) {
        return SRGB_BYTE_LUT[srgbHex & 0xFF];
    }

    /** Converts a Linear channel ({@code 0.0..1.0}) back to sRGB ({@code 0.0..1.0}). */
    public static float linearChannelToSrgb(float linear) {
        if (Float.isNaN(linear) || linear <= 0.0f) return 0.0f;
        if (linear >= 1.0f) return 1.0f;
        if (linear <= 0.0031308f) {
            return linear * 12.92f;
        }
        return (float) (1.055 * Math.pow(linear, 1.0 / 2.4) - 0.055);
    }

    /** Converts Linear RGB ({@code 0.0..1.0}) back into a packed {@code 0xRRGGBB} sRGB integer. */
    public static int linearToSrgbHex(float r, float g, float b) {
        int ri = Math.round(linearChannelToSrgb(r) * 255.0f);
        int gi = Math.round(linearChannelToSrgb(g) * 255.0f);
        int bi = Math.round(linearChannelToSrgb(b) * 255.0f);
        return (ri << 16) | (gi << 8) | bi;
    }
}
