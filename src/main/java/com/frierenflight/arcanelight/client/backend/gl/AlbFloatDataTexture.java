// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.client.backend.gl;

import com.frierenflight.arcanelight.api.LightBufferLayout;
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
import java.util.concurrent.atomic.AtomicLong;

/**
 * Dynamic {@code GL_RGBA32F} (with {@code GL_RGBA16F} fallback) OpenGL data texture
 * registered into Minecraft's {@code TextureManager} under {@code arcanelight_bridge:dynamic/light_data}.
 *
 * <p>Supports dynamic height switching with zero shader breakage:
 * <ul>
 *   <li>ABI v2.0 packs: {@code 64 x 8} (8,192 B) — Points, Capsules, Spots, Area/Rings, Extended Tiles &amp; 6x6 XZ Grid</li>
 *   <li>Legacy ABI v1.x packs: {@code 64 x 4} (4,096 B) — preserves exact UV scaling for un-upgraded GLSL 120 packs</li>
 *   <li>Double-buffered {@code GL_PIXEL_UNPACK_BUFFER} (PBO) with buffer orphaning to avoid implicit driver stalls</li>
 *   <li>Survives {@code F3+T} Resource Reload via {@link #load(ResourceManager)} and strictly restores all GL unpack state</li>
 * </ul>
 */
public final class AlbFloatDataTexture extends AbstractTexture {

    private final ByteBuffer cachedBuffer;
    private final ByteBuffer emptyClearBuf;
    private final AtomicLong stateGeneration = new AtomicLong(0L);
    private volatile boolean cachedIsEmpty = true;
    private final int[] pboIds = new int[2];
    private int pboIndex = 0;
    private boolean pbosInitialized = false;
    private volatile boolean allocated = false;
    private volatile int allocatedHeight = 0;
    private volatile int allocatedTexId = -1;
    private volatile boolean lastRequestedAbiV20 = true;
    private volatile boolean usingHalfFloatFallback = false;
    private boolean loggedFallbackOnce = false;
    private boolean loggedAllocFailureOnce = false;

    public AlbFloatDataTexture() {
        this.cachedBuffer = LightBufferLayout.allocateReusableDirectBuffer();
        this.emptyClearBuf = LightBufferLayout.allocateReusableDirectBuffer();
        LightBufferLayout.pack(
                this.emptyClearBuf, null, null, 0.0, 0.0, 0.0, 0, LightBufferLayout.PackConfig.DEFAULT, false
        );
        this.emptyClearBuf.position(0);
        this.emptyClearBuf.limit(LightBufferLayout.TOTAL_BYTE_SIZE);
        this.cachedBuffer.clear();
        this.cachedBuffer.put(this.emptyClearBuf);
        this.cachedBuffer.clear();
        this.emptyClearBuf.clear();
    }

    @Override
    public void load(ResourceManager resourceManager) {
        // Called both on initial registration and during F3+T Resource Reload
        Runnable doLoad = () -> {
            allocated = false;
            allocatedHeight = 0;
            allocatedTexId = -1;
            ByteBuffer src = cachedIsEmpty ? this.emptyClearBuf : this.cachedBuffer;
            allocateAndUploadOnRenderThread(src, lastRequestedAbiV20);
        };
        if (RenderSystem.isOnRenderThread()) {
            doLoad.run();
        } else {
            RenderSystem.recordRenderCall(doLoad::run);
        }
    }

    /** Copies the caller's packed direct buffer and updates the live GL texture via async PBO. */
    public void upload(ByteBuffer srcBuffer) {
        boolean isV20 = srcBuffer != null && srcBuffer.capacity() >= LightBufferLayout.TOTAL_BYTE_SIZE;
        upload(srcBuffer, isV20);
    }

    /** Copies either 8,192 B ({@code abiV20=true}) or 4,096 B ({@code abiV20=false}) and uploads via PBO. */
    public void upload(ByteBuffer srcBuffer, boolean abiV20) {
        if (srcBuffer == null || !RenderSystem.isOnRenderThread()) {
            return;
        }
        boolean effectiveV20 = abiV20 && srcBuffer.capacity() >= LightBufferLayout.TOTAL_BYTE_SIZE;
        int copyBytes = effectiveV20 ? LightBufferLayout.TOTAL_BYTE_SIZE : LightBufferLayout.TOTAL_BYTE_SIZE_V1;
        if (srcBuffer.capacity() < copyBytes) {
            return;
        }

        stateGeneration.incrementAndGet();
        this.cachedIsEmpty = false;
        srcBuffer.clear();
        srcBuffer.limit(copyBytes);
        this.cachedBuffer.clear();
        this.cachedBuffer.put(srcBuffer);
        this.cachedBuffer.flip();
        srcBuffer.clear();
        this.lastRequestedAbiV20 = effectiveV20;

        allocateAndUploadOnRenderThread(this.cachedBuffer, effectiveV20);
    }

    /**
     * Thread-safely clears stale GPU light data on level unload without allocating VRAM if unallocated.
     * Off-render-thread callers queue onto the render thread and re-check generation so a newer
     * {@link #upload(ByteBuffer, boolean)} is never clobbered by a queued clear.
     */
    public void clearToEmpty() {
        final long clearGen = stateGeneration.incrementAndGet();
        this.cachedIsEmpty = true;
        if (!isAllocated()) {
            return;
        }
        Runnable doClear = () -> {
            if (stateGeneration.get() != clearGen || !this.cachedIsEmpty || !isAllocated()) {
                return;
            }
            boolean keepV20 = (allocatedHeight != LightBufferLayout.TEX_HEIGHT_V1);
            int clearBytes = keepV20 ? LightBufferLayout.TOTAL_BYTE_SIZE : LightBufferLayout.TOTAL_BYTE_SIZE_V1;
            this.emptyClearBuf.clear();
            this.emptyClearBuf.limit(clearBytes);
            allocateAndUploadOnRenderThread(this.emptyClearBuf, keepV20);
            this.emptyClearBuf.clear();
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

    public int getAllocatedHeight() {
        return allocatedHeight;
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

    public boolean isUsingHalfFloatFallback() {
        return usingHalfFloatFallback;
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

    private void allocateAndUploadOnRenderThread(ByteBuffer data, boolean abiV20) {
        int texId = getId();
        if (texId <= 0) {
            return;
        }

        int targetHeight = abiV20 ? LightBufferLayout.TEX_HEIGHT_V2 : LightBufferLayout.TEX_HEIGHT_V1;
        int targetBytes = abiV20 ? LightBufferLayout.TOTAL_BYTE_SIZE : LightBufferLayout.TOTAL_BYTE_SIZE_V1;
        if (data.capacity() < targetBytes) {
            return;
        }

        ensurePbos();

        int prevBinding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int prevPbo = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        int prevAlign = GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT);
        int prevRowLen = GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH);
        int prevSkipRows = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS);
        int prevSkipPixels = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_PIXELS);

        try {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texId);
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);

            data.position(0);
            data.limit(targetBytes);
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
                        GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA32F,
                        LightBufferLayout.TEX_WIDTH, targetHeight, 0,
                        GL11.GL_RGBA, GL11.GL_FLOAT, data
                );
                int err = GL11.glGetError();
                if (err != GL11.GL_NO_ERROR) {
                    data.position(0);
                    data.limit(targetBytes);
                    GL11.glTexImage2D(
                            GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA16F,
                            LightBufferLayout.TEX_WIDTH, targetHeight, 0,
                            GL11.GL_RGBA, GL11.GL_FLOAT, data
                    );
                    int fallbackErr = GL11.glGetError();
                    if (fallbackErr != GL11.GL_NO_ERROR) {
                        usingHalfFloatFallback = false;
                        allocated = false;
                        allocatedHeight = 0;
                        allocatedTexId = -1;
                        if (!loggedAllocFailureOnce) {
                            loggedAllocFailureOnce = true;
                            System.err.println("[ArcaneLightBridge] Both GL_RGBA32F (0x" + Integer.toHexString(err)
                                    + ") and GL_RGBA16F fallback (0x" + Integer.toHexString(fallbackErr)
                                    + ") failed to allocate albLightTex; keeping allocated=false.");
                        }
                    } else {
                        usingHalfFloatFallback = true;
                        allocated = true;
                        allocatedHeight = targetHeight;
                        allocatedTexId = texId;
                        if (!loggedFallbackOnce) {
                            loggedFallbackOnce = true;
                            System.err.println("[ArcaneLightBridge] GL_RGBA32F allocation returned GL error 0x"
                                    + Integer.toHexString(err) + "; fell back to GL_RGBA16F (tile & XZ grid bitmasks auto-disabled).");
                        }
                    }
                } else {
                    usingHalfFloatFallback = false;
                    allocated = true;
                    allocatedHeight = targetHeight;
                    allocatedTexId = texId;
                }
            } else {
                int pbo = pboIds[pboIndex & 1];
                pboIndex++;
                if (pbo > 0) {
                    GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, pbo);
                    // Orphan PBO backing store so GPU never stalls waiting on prior frame reads
                    GL15.glBufferData(GL21.GL_PIXEL_UNPACK_BUFFER, targetBytes, GL15.GL_STREAM_DRAW);
                    GL15.glBufferSubData(GL21.GL_PIXEL_UNPACK_BUFFER, 0L, data);
                    GL11.glTexSubImage2D(
                            GL11.GL_TEXTURE_2D, 0, 0, 0,
                            LightBufferLayout.TEX_WIDTH, targetHeight,
                            GL11.GL_RGBA, GL11.GL_FLOAT, 0L
                    );
                } else {
                    GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
                    GL11.glTexSubImage2D(
                            GL11.GL_TEXTURE_2D, 0, 0, 0,
                            LightBufferLayout.TEX_WIDTH, targetHeight,
                            GL11.GL_RGBA, GL11.GL_FLOAT, data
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
