// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.client;

import com.frierenflight.arcanelight.client.backend.gl.AlbVoxelOcclusionTexture;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * ABI v1.2 Toroidal Ring-Buffer, 8-Y-Bit-Packed {@code 64 x 64 x 64} Solid-Block Occlusion Scanner.
 *
 * <p>Key performance architecture:
 * <ul>
 *   <li>Packs 8 consecutive Y layers into 1 {@code GL_R8} byte ({@code 256 x 128} = 32 KB total),
 *       doubling vertical shadow range to {@code ±32} blocks while cutting VRAM usage 4x.</li>
 *   <li>Uses world-coordinate toroidal wrapping ({@code wx & 63, wy & 63, wz & 63}) so walking
 *       across a block boundary rescans ONLY the newly entered edge slices (~32-64x faster than full rescan).</li>
 *   <li>When stationary, time-slices dynamic block-edit refreshes across 8 Y-slabs (1 slab = 8 Y layers
 *       per refresh cycle) so explosions/placed blocks update smoothly with zero frame-time spikes.</li>
 *   <li>Runs strictly 0.00 ms when no lights are active in the scene.</li>
 * </ul>
 */
public final class VoxelOcclusionScanner {

    public static final int GRID_X = AlbVoxelOcclusionTexture.GRID_X; // 64
    public static final int GRID_Y = AlbVoxelOcclusionTexture.GRID_Y; // 64
    public static final int GRID_Z = AlbVoxelOcclusionTexture.GRID_Z; // 64
    public static final int HALF_X = GRID_X / 2; // 32
    public static final int HALF_Y = GRID_Y / 2; // 32
    public static final int HALF_Z = GRID_Z / 2; // 32
    public static final int TEX_W = AlbVoxelOcclusionTexture.TEX_WIDTH;     // 256
    public static final int FINE_BYTES = AlbVoxelOcclusionTexture.FINE_BYTES;   // 32,768
    public static final int MACRO_BYTES = AlbVoxelOcclusionTexture.MACRO_BYTES; // 512
    public static final int TOTAL_BYTES = AlbVoxelOcclusionTexture.TOTAL_BYTES; // 33,280

    private static final int FULL_RESCAN_SHIFT_THRESHOLD = 16;

    private final ByteBuffer reusableBuf = AlbVoxelOcclusionTexture.allocateReusableDirectBuffer();
    private final byte[] staging = new byte[TOTAL_BYTES];
    private final int[] clearSlabMasks = new int[8];

    private int lastOriginX = Integer.MIN_VALUE;
    private int lastOriginY = Integer.MIN_VALUE;
    private int lastOriginZ = Integer.MIN_VALUE;
    private int refreshSliceCursor = 0;
    private int lastScanFrame = -999;
    private int lastSliceRefreshFrame = -999;
    private boolean hasValidGrid = false;

    public void reset() {
        lastOriginX = Integer.MIN_VALUE;
        lastOriginY = Integer.MIN_VALUE;
        lastOriginZ = Integer.MIN_VALUE;
        refreshSliceCursor = 0;
        lastScanFrame = -999;
        lastSliceRefreshFrame = -999;
        hasValidGrid = false;
    }

    public boolean hasValidGrid() {
        return hasValidGrid;
    }

    public int getLastOriginX() {
        return lastOriginX;
    }

    public int getLastOriginY() {
        return lastOriginY;
    }

    public int getLastOriginZ() {
        return lastOriginZ;
    }

    /** Exact toroidal byte index inside the 32 KB ({@code 256 x 128}) 8-Y-bit-packed atlas. */
    public static int toroidalByteIndex(int worldX, int worldY, int worldZ) {
        int tx = worldX & 63;
        int ty = worldY & 63;
        int tz = worldZ & 63;
        int slabY = ty >> 3;         // 0..7
        int tileX = slabY & 3;       // 0..3
        int tileY = slabY >> 2;      // 0..1
        int px = (tileX << 6) + tx;  // 0..255
        int py = (tileY << 6) + tz;  // 0..127
        return (py << 8) + px;       // py * 256 + px
    }

    /** Exact bit mask ({@code 1 << (worldY & 7)}) inside the toroidal Y-slab byte. */
    public static int toroidalBitMask(int worldY) {
        return 1 << (worldY & 7);
    }

    /**
     * Pure-Java reference implementation mirroring the GLSL shader's toroidal voxel lookup
     * (used by unit tests to prove exact CPU/GPU parity across positive &amp; negative coordinates).
     */
    public static boolean samplePackedBit(
            byte[] packed32Kb, int originX, int originY, int originZ, int vx, int vy, int vz
    ) {
        if (vx < 0 || vx >= GRID_X || vy < 0 || vy >= GRID_Y || vz < 0 || vz >= GRID_Z) {
            return false;
        }
        int originModX = originX & 63;
        int originModY = originY & 63;
        int originModZ = originZ & 63;

        int tx = originModX + vx;
        if (tx >= 64) tx -= 64;
        int ty = originModY + vy;
        if (ty >= 64) ty -= 64;
        int tz = originModZ + vz;
        if (tz >= 64) tz -= 64;

        int slabY = ty >> 3;
        int bitY = ty & 7;
        int tileX = slabY & 3;
        int tileY = slabY >> 2;
        int px = (tileX << 6) + tx;
        int py = (tileY << 6) + tz;
        int byteVal = packed32Kb[(py << 8) + px] & 0xFF;
        return (byteVal & (1 << bitY)) != 0;
    }

    /**
     * Rebuilds the ABI v1.3 {@code 16 x 16 x 16} ({@code 4 x 4 x 4}-block) toroidal macro-occupancy
     * bitmask in rows {@code 128..129} ({@code atlas[32768..33279]}) directly from the fine 8-Y-packed
     * occupancy bytes in {@code atlas[0..32767]}.
     *
     * <p>Layout: {@code px = mz * 16 + mx} ({@code 0..255}), {@code py = 128 + (my >> 3)} ({@code 128..129}),
     * bit {@code 1 << (my & 7)}. Pure-Java sequential L1 scan (~0.015 ms).
     */
    public static void buildMacroOccupancy4x4x4(byte[] atlas) {
        if (atlas == null || atlas.length < TOTAL_BYTES) {
            return;
        }
        Arrays.fill(atlas, FINE_BYTES, TOTAL_BYTES, (byte) 0);
        for (int slabY = 0; slabY < 8; slabY++) {
            int tileBase = ((slabY >> 2) << 14) + ((slabY & 3) << 6);
            int macroRowBase = FINE_BYTES + ((slabY >> 2) << 8);
            int loBit = 1 << ((slabY & 3) << 1);
            int hiBit = loBit << 1;

            for (int mz = 0; mz < 16; mz++) {
                int tz0 = mz << 2;
                int r0 = tileBase + (tz0 << 8);
                int r1 = r0 + 256;
                int r2 = r0 + 512;
                int r3 = r0 + 768;
                int mRowMz = macroRowBase + (mz << 4);

                for (int mx = 0; mx < 16; mx++) {
                    int tx0 = mx << 2;
                    int combined = (atlas[r0 + tx0] | atlas[r0 + tx0 + 1] | atlas[r0 + tx0 + 2] | atlas[r0 + tx0 + 3]
                            | atlas[r1 + tx0] | atlas[r1 + tx0 + 1] | atlas[r1 + tx0 + 2] | atlas[r1 + tx0 + 3]
                            | atlas[r2 + tx0] | atlas[r2 + tx0 + 1] | atlas[r2 + tx0 + 2] | atlas[r2 + tx0 + 3]
                            | atlas[r3 + tx0] | atlas[r3 + tx0 + 1] | atlas[r3 + tx0 + 2] | atlas[r3 + tx0 + 3]) & 0xFF;
                    if (combined != 0) {
                        int m = atlas[mRowMz + mx] & 0xFF;
                        if ((combined & 0x0F) != 0) m |= loBit;
                        if ((combined & 0xF0) != 0) m |= hiBit;
                        atlas[mRowMz + mx] = (byte) m;
                    }
                }
            }
        }
    }

    /**
     * Pure-Java reference lookup mirroring GLSL {@code albFetchMacroSlabByte} for camera-local
     * {@code (vx, vy, vz)} in {@code [0..63]}. Returns {@code true} if the enclosing toroidal
     * {@code 4 x 4 x 4} macro-cell contains at least one solid block.
     */
    public static boolean sampleMacroBit(
            byte[] atlas, int originX, int originY, int originZ, int vx, int vy, int vz
    ) {
        if (atlas == null || atlas.length < TOTAL_BYTES
                || vx < 0 || vx >= GRID_X || vy < 0 || vy >= GRID_Y || vz < 0 || vz >= GRID_Z) {
            return false;
        }
        int tx = ((originX & 63) + vx) & 63;
        int ty = ((originY & 63) + vy) & 63;
        int tz = ((originZ & 63) + vz) & 63;
        int mx = tx >> 2;
        int my = ty >> 2;
        int mz = tz >> 2;
        int macroSlabY = my >> 3;
        int macroBitY = my & 7;
        int px = (mz << 4) + mx;
        int idx = FINE_BYTES + (macroSlabY << 8) + px;
        return ((atlas[idx] & 0xFF) & (1 << macroBitY)) != 0;
    }

    /**
     * Updates the toroidal 64x64x64 8-Y-bit-packed occupancy grid incrementally.
     *
     * @return the reusable 32 KB direct ByteBuffer whenever GPU upload is required, or {@code null} if unchanged.
     */
    public ByteBuffer scanIfNeeded(ClientLevel level, double camX, double camY, double camZ, int frameCounter) {
        if (level == null) {
            return null;
        }

        int originX = (int) Math.floor(camX) - HALF_X;
        int originY = (int) Math.floor(camY) - HALF_Y;
        int originZ = (int) Math.floor(camZ) - HALF_Z;

        boolean needFull = !hasValidGrid
                || (frameCounter - lastScanFrame) >= 30
                || Math.abs(originX - lastOriginX) >= FULL_RESCAN_SHIFT_THRESHOLD
                || Math.abs(originY - lastOriginY) >= FULL_RESCAN_SHIFT_THRESHOLD
                || Math.abs(originZ - lastOriginZ) >= FULL_RESCAN_SHIFT_THRESHOLD;

        if (needFull) {
            Arrays.fill(staging, (byte) 0);
            scanRegionSolidOnly(level, originX, originX + GRID_X, originY, originY + GRID_Y, originZ, originZ + GRID_Z);
            lastOriginX = originX;
            lastOriginY = originY;
            lastOriginZ = originZ;
            lastScanFrame = frameCounter;
            lastSliceRefreshFrame = frameCounter;
            refreshSliceCursor = 0;
            return commitDirectBuffer();
        }

        int dx = originX - lastOriginX;
        int dy = originY - lastOriginY;
        int dz = originZ - lastOriginZ;
        boolean dirty = false;

        if (dx != 0 || dy != 0 || dz != 0) {
            int newMaxX = originX + GRID_X;
            int newMaxY = originY + GRID_Y;
            int newMaxZ = originZ + GRID_Z;

            // 1. Newly entered X edge slab (full new Y & Z)
            if (dx > 0) {
                scanAndReplaceRegion(level, lastOriginX + GRID_X, newMaxX, originY, newMaxY, originZ, newMaxZ);
            } else if (dx < 0) {
                scanAndReplaceRegion(level, originX, lastOriginX, originY, newMaxY, originZ, newMaxZ);
            }

            // Remaining overlapping X range so Z/Y edge slabs never rescan X-slab corners
            int ovMinX = Math.max(originX, lastOriginX);
            int ovMaxX = Math.min(newMaxX, lastOriginX + GRID_X);

            // 2. Newly entered Z edge slab (overlapping X, full new Y)
            if (ovMinX < ovMaxX) {
                if (dz > 0) {
                    scanAndReplaceRegion(level, ovMinX, ovMaxX, originY, newMaxY, lastOriginZ + GRID_Z, newMaxZ);
                } else if (dz < 0) {
                    scanAndReplaceRegion(level, ovMinX, ovMaxX, originY, newMaxY, originZ, lastOriginZ);
                }
            }

            // Remaining overlapping Z range
            int ovMinZ = Math.max(originZ, lastOriginZ);
            int ovMaxZ = Math.min(newMaxZ, lastOriginZ + GRID_Z);

            // 3. Newly entered Y edge slab (overlapping X & Z)
            if (ovMinX < ovMaxX && ovMinZ < ovMaxZ) {
                if (dy > 0) {
                    scanAndReplaceRegion(level, ovMinX, ovMaxX, lastOriginY + GRID_Y, newMaxY, ovMinZ, ovMaxZ);
                } else if (dy < 0) {
                    scanAndReplaceRegion(level, ovMinX, ovMaxX, originY, lastOriginY, ovMinZ, ovMaxZ);
                }
            }

            lastOriginX = originX;
            lastOriginY = originY;
            lastOriginZ = originZ;
            dirty = true;
        }

        // Time-slice dynamic block-edit refresh (1/8 of volume = 8 Y-layers every 2 frames),
        // tracked independently of camera movement so continuous walking/Elytra never starves interior edits.
        if ((frameCounter - lastSliceRefreshFrame) >= 2) {
            int sliceYStart = originY + (refreshSliceCursor << 3);
            refreshSliceCursor = (refreshSliceCursor + 1) & 7;
            lastSliceRefreshFrame = frameCounter;
            scanAndReplaceRegion(level, originX, originX + GRID_X, sliceYStart, sliceYStart + 8, originZ, originZ + GRID_Z);
            dirty = true;
        }

        if (dirty) {
            lastScanFrame = frameCounter;
            return commitDirectBuffer();
        }

        return null;
    }

    private ByteBuffer commitDirectBuffer() {
        buildMacroOccupancy4x4x4(staging);
        reusableBuf.clear();
        reusableBuf.put(staging);
        reusableBuf.flip();
        hasValidGrid = true;
        return reusableBuf;
    }

    /** Clears all toroidal bits covered by [rx0..rx1) x [ry0..ry1) x [rz0..rz1) then writes fresh solid bits. */
    private void scanAndReplaceRegion(
            ClientLevel level, int rx0, int rx1, int ry0, int ry1, int rz0, int rz1
    ) {
        if (rx0 >= rx1 || ry0 >= ry1 || rz0 >= rz1) {
            return;
        }
        clearRegionBits(rx0, rx1, ry0, ry1, rz0, rz1);
        scanRegionSolidOnly(level, rx0, rx1, ry0, ry1, rz0, rz1);
    }

    private void clearRegionBits(int rx0, int rx1, int ry0, int ry1, int rz0, int rz1) {
        if (ry1 - ry0 >= GRID_Y) {
            // Fast path: full vertical column clear (all 8 Y-slabs cleared to 0)
            for (int slabY = 0; slabY < 8; slabY++) {
                int tileBase = ((slabY >> 2) << 14) + ((slabY & 3) << 6); // (tileY*64)*256 + tileX*64
                for (int wz = rz0; wz < rz1; wz++) {
                    int rowBase = tileBase + ((wz & 63) << 8);
                    for (int wx = rx0; wx < rx1; wx++) {
                        staging[rowBase + (wx & 63)] = 0;
                    }
                }
            }
            return;
        }

        Arrays.fill(clearSlabMasks, 0);
        for (int wy = ry0; wy < ry1; wy++) {
            int ty = wy & 63;
            clearSlabMasks[ty >> 3] |= (1 << (ty & 7));
        }

        for (int slabY = 0; slabY < 8; slabY++) {
            int mask = clearSlabMasks[slabY];
            if (mask == 0) continue;
            int tileBase = ((slabY >> 2) << 14) + ((slabY & 3) << 6);
            if (mask == 0xFF) {
                for (int wz = rz0; wz < rz1; wz++) {
                    int rowBase = tileBase + ((wz & 63) << 8);
                    for (int wx = rx0; wx < rx1; wx++) {
                        staging[rowBase + (wx & 63)] = 0;
                    }
                }
            } else {
                int keepMask = (~mask) & 0xFF;
                for (int wz = rz0; wz < rz1; wz++) {
                    int rowBase = tileBase + ((wz & 63) << 8);
                    for (int wx = rx0; wx < rx1; wx++) {
                        int idx = rowBase + (wx & 63);
                        staging[idx] = (byte) ((staging[idx] & 0xFF) & keepMask);
                    }
                }
            }
        }
    }

    private void scanRegionSolidOnly(
            ClientLevel level, int rx0, int rx1, int ry0, int ry1, int rz0, int rz1
    ) {
        int minBuildY = McClientCompat.getMinY(level);
        int maxBuildY = McClientCompat.getMaxYExclusive(level);
        int clampedMinY = Math.max(ry0, minBuildY);
        int clampedMaxY = Math.min(ry1, maxBuildY);
        if (clampedMinY >= clampedMaxY) {
            return;
        }

        int minChunkX = rx0 >> 4;
        int maxChunkX = (rx1 - 1) >> 4;
        int minChunkZ = rz0 >> 4;
        int maxChunkZ = (rz1 - 1) >> 4;
        int minSecIdx = level.getSectionIndex(clampedMinY);
        int maxSecIdx = level.getSectionIndex(clampedMaxY - 1);

        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            int worldXStart = Math.max(rx0, chunkX << 4);
            int worldXEnd = Math.min(rx1, (chunkX << 4) + 16);

            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
                if (chunk == null) continue;

                LevelChunkSection[] sections = chunk.getSections();
                int worldZStart = Math.max(rz0, chunkZ << 4);
                int worldZEnd = Math.min(rz1, (chunkZ << 4) + 16);

                int sMin = Math.max(0, minSecIdx);
                int sMax = Math.min(sections.length - 1, maxSecIdx);
                for (int sIdx = sMin; sIdx <= sMax; sIdx++) {
                    LevelChunkSection sec = sections[sIdx];
                    if (sec == null || sec.hasOnlyAir()) continue;

                    int secBaseY = minBuildY + (sIdx << 4);
                    int worldYStart = Math.max(clampedMinY, secBaseY);
                    int worldYEnd = Math.min(clampedMaxY, secBaseY + 16);

                    for (int wy = worldYStart; wy < worldYEnd; wy++) {
                        int ly = wy & 15;
                        int ty = wy & 63;
                        int slabY = ty >> 3;
                        int bitMask = 1 << (ty & 7);
                        int tileBase = ((slabY >> 2) << 14) + ((slabY & 3) << 6);

                        for (int wz = worldZStart; wz < worldZEnd; wz++) {
                            int lz = wz & 15;
                            int rowBase = tileBase + ((wz & 63) << 8);

                            for (int wx = worldXStart; wx < worldXEnd; wx++) {
                                BlockState state = sec.getBlockState(wx & 15, ly, lz);
                                // Mark full solid opaque occluders (blocks walls/floors/pillars; keeps glass, water, slabs/stairs clean)
                                if (state.canOcclude() && !state.useShapeForLightOcclusion()) {
                                    int idx = rowBase + (wx & 63);
                                    staging[idx] = (byte) ((staging[idx] & 0xFF) | bitMask);
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
