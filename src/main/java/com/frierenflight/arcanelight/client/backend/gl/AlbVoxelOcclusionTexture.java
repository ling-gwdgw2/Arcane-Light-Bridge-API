// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.client.backend.gl;

import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.server.packs.resources.ResourceManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Dynamic {@code GL_R8} 2D voxel occupancy atlas supporting both:
 * <ul>
 *   <li><b>ABI v1.3 ({@code 256 x 130} = 33,280 bytes)</b>: rows {@code 0..127} hold the toroidal
 *       {@code 64 x 64 x 64} 8-Y-bit-packed fine grid ({@code 32,768} bytes), and rows {@code 128..129}
 *       hold the {@code 16 x 16 x 16} ({@code 4 x 4 x 4}-block) 8-macroY-bit-packed macro-empty skip
 *       grid ({@code 512} bytes).</li>
 *   <li><b>Legacy ABI v1.2 ({@code 256 x 128} = 32,768 bytes)</b>: automatically shrinks to 128 rows
 *       when an un-repatched v1.2 shader pack is active so GLSL 120 {@code / 128.0} UV lookups stay exact.</li>
 * </ul>
 */
public final class AlbVoxelOcclusionTexture extends AbstractTexture {

    public static final int GRID_X = 64;
    public static final int GRID_Y = 64;
    public static final int GRID_Z = 64;
    public static final int Y_BITS_PER_TEXEL = 8;
    public static final int Y_SLABS = GRID_Y / Y_BITS_PER_TEXEL;      // 8
    public static final int TILES_X = 4;
    public static final int TILES_Y = 2;
    public static final int TEX_WIDTH = GRID_X * TILES_X;             // 256
    public static final int TEX_HEIGHT_V12 = GRID_Z * TILES_Y;        // 128
    public static final int MACRO_ROWS = 2;                           // rows 128..129 (16x16x16 @ 8 macroY/byte)
    public static final int TEX_HEIGHT = TEX_HEIGHT_V12 + MACRO_ROWS; // 130 (ABI v1.3 default)
    public static final int FINE_BYTES = TEX_WIDTH * TEX_HEIGHT_V12;  // 32,768 bytes (32 KB)
    public static final int MACRO_BYTES = TEX_WIDTH * MACRO_ROWS;     // 512 bytes
    public static final int TOTAL_BYTES = FINE_BYTES + MACRO_BYTES;   // 33,280 bytes

    private final ByteBuffer emptyBuf;
    private volatile ByteBuffer lastDirectBuf;
    private volatile boolean lastIncludeMacroRows = true;
    private final int[] pboIds = new int[2];
    private int pboIndex = 0;
    private boolean pbosInitialized = false;
    private volatile boolean allocated = false;
    private volatile int allocatedHeight = 0;
    private volatile int allocatedTexId = -1;
    private boolean loggedAllocFailureOnce = false;

    public AlbVoxelOcclusionTexture() {
        this.emptyBuf = allocateReusableDirectBuffer();
        this.lastDirectBuf = this.emptyBuf;
    }

    public static ByteBuffer allocateReusableDirectBuffer() {
        return ByteBuffer.allocateDirect(TOTAL_BYTES).order(ByteOrder.nativeOrder());
    }

    @Override
    public void load(ResourceManager resourceManager) {
        Runnable doLoad = () -> {
            allocated = false;
            allocatedHeight = 0;
            allocatedTexId = -1;
            ByteBuffer src = lastDirectBuf;
            allocateAndUploadOnRenderThread(src != null ? src : emptyBuf, lastIncludeMacroRows);
        };
        if (RenderSystem.isOnRenderThread()) {
            doLoad.run();
        } else {
            RenderSystem.recordRenderCall(doLoad::run);
        }
    }

    /** Uploads the caller's reusable direct ByteBuffer via double-buffered PBO (ABI v1.3 256x130). */
    public void upload(ByteBuffer srcBuf) {
        upload(srcBuf, true);
    }

    /**
     * Uploads the caller's reusable direct ByteBuffer via double-buffered PBO with zero extra copy.
     * When {@code includeMacroRows} is {@code true}, uploads {@code 256 x 130} (33,280 B, ABI v1.3);
     * when {@code false}, uploads {@code 256 x 128} (32,768 B, legacy ABI v1.2 GLSL 120 safe).
     */
    public void upload(ByteBuffer srcBuf, boolean includeMacroRows) {
        int targetHeight = includeMacroRows ? TEX_HEIGHT : TEX_HEIGHT_V12;
        int uploadBytes = TEX_WIDTH * targetHeight;
        if (srcBuf == null || srcBuf.capacity() < uploadBytes) {
            return;
        }
        this.lastDirectBuf = srcBuf;
        this.lastIncludeMacroRows = includeMacroRows;
        if (!RenderSystem.isOnRenderThread()) {
            return;
        }
        srcBuf.clear();
        srcBuf.limit(uploadBytes);
        allocateAndUploadOnRenderThread(srcBuf, includeMacroRows);
        srcBuf.clear();
    }

    /**
     * Clears stale world voxel occupancy data on level unload and resets {@code lastDirectBuf}
     * without allocating GPU storage if the texture was never allocated.
     */
    public void clearToEmpty() {
        this.lastDirectBuf = this.emptyBuf;
        if (!isAllocated()) {
            return;
        }
        Runnable doClear = () -> {
            // Re-check lastDirectBuf on render thread so a newer upload() is never overwritten with zeros
            if (this.lastDirectBuf != this.emptyBuf || !isAllocated()) {
                return;
            }
            boolean keepMacro = (allocatedHeight != TEX_HEIGHT_V12);
            int uploadBytes = TEX_WIDTH * (keepMacro ? TEX_HEIGHT : TEX_HEIGHT_V12);
            this.emptyBuf.clear();
            this.emptyBuf.limit(uploadBytes);
            allocateAndUploadOnRenderThread(this.emptyBuf, keepMacro);
            this.emptyBuf.clear();
        };
        if (RenderSystem.isOnRenderThread()) {
            doClear.run();
        } else {
            RenderSystem.recordRenderCall(doClear::run);
        }
    }

    public boolean isAllocated() {
        int curId = this.id;
        return allocated && curId > 0 && allocatedTexId == curId;
    }

    @Override
    public void releaseId() {
        allocated = false;
        allocatedHeight = 0;
        allocatedTexId = -1;
        if (RenderSystem.isOnRenderThread()) {
            releaseOnRenderThread();
        } else {
            RenderSystem.recordRenderCall(this::releaseOnRenderThread);
        }
    }

    private void releaseOnRenderThread() {
        allocated = false;
        allocatedHeight = 0;
        allocatedTexId = -1;
        deletePbosOnRenderThread();
        super.releaseId();
    }

    private void ensurePbos() {
        if (pbosInitialized) return;
        pbosInitialized = true;
        int id0 = 0;
        int id1 = 0;
        try {
            id0 = GL15.glGenBuffers();
            id1 = GL15.glGenBuffers();
            pboIds[0] = id0;
            pboIds[1] = id1;
        } catch (Throwable ignored) {
            if (id0 > 0) {
                try {
                    GL15.glDeleteBuffers(id0);
                } catch (Throwable ignoredDel) {
                }
            }
            if (id1 > 0) {
                try {
                    GL15.glDeleteBuffers(id1);
                } catch (Throwable ignoredDel) {
                }
            }
            pboIds[0] = 0;
            pboIds[1] = 0;
        }
    }

    private void deletePbosOnRenderThread() {
        if (pbosInitialized) {
            pbosInitialized = false;
            for (int i = 0; i < pboIds.length; i++) {
                if (pboIds[i] > 0) {
                    try {
                        GL15.glDeleteBuffers(pboIds[i]);
                    } catch (Throwable ignored) {
                    }
                    pboIds[i] = 0;
                }
            }
        }
    }

    private void allocateAndUploadOnRenderThread(ByteBuffer data, boolean includeMacroRows) {
        int texId = getId();
        if (texId <= 0) {
            return;
        }
        int targetHeight = includeMacroRows ? TEX_HEIGHT : TEX_HEIGHT_V12;
        int uploadBytes = TEX_WIDTH * targetHeight;

        ensurePbos();

        int prevBinding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int prevPbo = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        int prevAlign = GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT);
        int prevRowLen = GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH);
        int prevSkipRows = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS);
        int prevSkipPixels = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_PIXELS);

        try {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texId);
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);

            data.position(0);
            data.limit(uploadBytes);
            if (!allocated || allocatedHeight != targetHeight || allocatedTexId != texId) {
                GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_BASE_LEVEL, 0);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);

                for (int k = 0; k < 32 && GL11.glGetError() != GL11.GL_NO_ERROR; k++) {
                    // Bounded drain of pre-existing GL error state (prevents spin-lock on GL_CONTEXT_LOST)
                }

                GL11.glTexImage2D(
                        GL11.GL_TEXTURE_2D, 0, GL30.GL_R8,
                        TEX_WIDTH, targetHeight, 0,
                        GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, data
                );
                int err = GL11.glGetError();
                if (err != GL11.GL_NO_ERROR) {
                    allocated = false;
                    allocatedHeight = 0;
                    allocatedTexId = -1;
                    if (!loggedAllocFailureOnce) {
                        loggedAllocFailureOnce = true;
                        System.err.println("[ArcaneLightBridge] GL_R8 allocation returned GL error 0x"
                                + Integer.toHexString(err) + " for albVoxelTex (" + TEX_WIDTH + "x" + targetHeight
                                + "); keeping allocated=false.");
                    }
                } else {
                    allocated = true;
                    allocatedHeight = targetHeight;
                    allocatedTexId = texId;
                }
            } else {
                int pbo = pboIds[pboIndex & 1];
                pboIndex++;
                if (pbo > 0) {
                    GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, pbo);
                    GL15.glBufferData(GL21.GL_PIXEL_UNPACK_BUFFER, uploadBytes, GL15.GL_STREAM_DRAW);
                    GL15.glBufferSubData(GL21.GL_PIXEL_UNPACK_BUFFER, 0L, data);
                    GL11.glTexSubImage2D(
                            GL11.GL_TEXTURE_2D, 0, 0, 0,
                            TEX_WIDTH, targetHeight,
                            GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, 0L
                    );
                } else {
                    GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
                    GL11.glTexSubImage2D(
                            GL11.GL_TEXTURE_2D, 0, 0, 0,
                            TEX_WIDTH, targetHeight,
                            GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, data
                    );
                }
            }
        } finally {
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, prevPbo);
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, prevAlign);
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, prevRowLen);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, prevSkipRows);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, prevSkipPixels);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevBinding);
        }
    }

    @Override
    public void close() {
        allocated = false;
        allocatedHeight = 0;
        allocatedTexId = -1;
        Runnable cleanup = () -> {
            allocated = false;
            allocatedHeight = 0;
            allocatedTexId = -1;
            deletePbosOnRenderThread();
            if (this.id != -1) {
                try {
                    TextureUtil.releaseTextureId(this.id);
                } catch (Throwable ignored) {
                }
                this.id = -1;
            }
        };
        if (RenderSystem.isOnRenderThread()) {
            cleanup.run();
        } else {
            RenderSystem.recordRenderCall(cleanup::run);
        }
    }
}
