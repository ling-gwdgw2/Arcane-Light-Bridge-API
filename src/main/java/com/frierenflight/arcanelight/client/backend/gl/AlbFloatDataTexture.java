// Copyright (c) 2026 Aling7788565. All Rights Reserved.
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

/**
 * Dynamic {@code 64 x 4} {@code GL_RGBA32F} (with {@code GL_RGBA16F} fallback) OpenGL texture
 * registered into Minecraft's {@code TextureManager} under {@code arcanelight_bridge:dynamic/light_data}.
 *
 * <p>ABI v1.2 optimizations:
 * <ul>
 *   <li>Double-buffered {@code GL_PIXEL_UNPACK_BUFFER} (PBO) with buffer orphaning to avoid
 *       implicit OpenGL driver stalls against in-flight fragment shaders.</li>
 *   <li>Survives {@code F3+T} Resource Reload by overriding {@link #load(ResourceManager)} cleanly.</li>
 *   <li>Strictly saves and restores {@code GL_TEXTURE_BINDING_2D}, {@code GL_PIXEL_UNPACK_BUFFER_BINDING},
 *       and {@code GL_UNPACK_*} pixel store state so vanilla atlas/font uploads are never corrupted.</li>
 * </ul>
 */
public final class AlbFloatDataTexture extends AbstractTexture {

    private final ByteBuffer cached4Kb;
    private final int[] pboIds = new int[2];
    private int pboIndex = 0;
    private boolean pbosInitialized = false;
    private volatile boolean allocated = false;
    private volatile boolean usingHalfFloatFallback = false;
    private boolean loggedFallbackOnce = false;
    private boolean loggedAllocFailureOnce = false;

    public AlbFloatDataTexture() {
        this.cached4Kb = LightBufferLayout.allocateReusableDirectBuffer();
        LightBufferLayout.pack(
                this.cached4Kb, null, null, 0.0, 0.0, 0.0, 0, LightBufferLayout.PackConfig.DEFAULT
        );
    }

    @Override
    public void load(ResourceManager resourceManager) {
        // Called both on initial registration and during F3+T Resource Reload
        if (RenderSystem.isOnRenderThreadOrInit()) {
            allocated = false; // Force texture parameter/storage check on reload
            allocateAndUploadOnRenderThread(this.cached4Kb);
        } else {
            RenderSystem.recordRenderCall(() -> {
                allocated = false;
                allocateAndUploadOnRenderThread(this.cached4Kb);
            });
        }
    }

    /** Copies the caller's packed 4 KB direct buffer and updates the live GL texture via async PBO. */
    public void upload(ByteBuffer src4Kb) {
        if (src4Kb == null || src4Kb.capacity() < LightBufferLayout.TOTAL_BYTE_SIZE) {
            return;
        }
        src4Kb.clear();
        src4Kb.limit(LightBufferLayout.TOTAL_BYTE_SIZE);
        this.cached4Kb.clear();
        this.cached4Kb.put(src4Kb);
        this.cached4Kb.flip();
        src4Kb.clear();

        if (!RenderSystem.isOnRenderThread()) {
            return;
        }
        allocateAndUploadOnRenderThread(this.cached4Kb);
    }

    public boolean isAllocated() {
        return allocated && this.id > 0;
    }

    @Override
    public void releaseId() {
        allocated = false;
        super.releaseId();
    }

    public boolean isUsingHalfFloatFallback() {
        return usingHalfFloatFallback;
    }

    private void ensurePbos() {
        if (pbosInitialized) return;
        pbosInitialized = true;
        try {
            pboIds[0] = GL15.glGenBuffers();
            pboIds[1] = GL15.glGenBuffers();
        } catch (Throwable ignored) {
            pboIds[0] = 0;
            pboIds[1] = 0;
        }
    }

    private void allocateAndUploadOnRenderThread(ByteBuffer data) {
        int texId = getId();
        if (texId <= 0) {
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

            data.rewind();
            if (!allocated) {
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
                        LightBufferLayout.TEX_WIDTH, LightBufferLayout.TEX_HEIGHT, 0,
                        GL11.GL_RGBA, GL11.GL_FLOAT, data
                );
                int err = GL11.glGetError();
                if (err != GL11.GL_NO_ERROR) {
                    usingHalfFloatFallback = true;
                    data.rewind();
                    GL11.glTexImage2D(
                            GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA16F,
                            LightBufferLayout.TEX_WIDTH, LightBufferLayout.TEX_HEIGHT, 0,
                            GL11.GL_RGBA, GL11.GL_FLOAT, data
                    );
                    int fallbackErr = GL11.glGetError();
                    if (fallbackErr != GL11.GL_NO_ERROR) {
                        allocated = false;
                        if (!loggedAllocFailureOnce) {
                            loggedAllocFailureOnce = true;
                            System.err.println("[ArcaneLightBridge] Both GL_RGBA32F (0x" + Integer.toHexString(err)
                                    + ") and GL_RGBA16F fallback (0x" + Integer.toHexString(fallbackErr)
                                    + ") failed to allocate albLightTex; keeping allocated=false.");
                        }
                    } else {
                        allocated = true;
                        if (!loggedFallbackOnce) {
                            loggedFallbackOnce = true;
                            System.err.println("[ArcaneLightBridge] GL_RGBA32F allocation returned GL error 0x"
                                    + Integer.toHexString(err) + "; fell back to GL_RGBA16F (screen-tile bitmasks auto-disabled).");
                        }
                    }
                } else {
                    usingHalfFloatFallback = false;
                    allocated = true;
                }
            } else {
                int pbo = pboIds[pboIndex & 1];
                pboIndex++;
                if (pbo > 0) {
                    GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, pbo);
                    // Orphan PBO backing store so GPU never stalls waiting on prior frame reads
                    GL15.glBufferData(GL21.GL_PIXEL_UNPACK_BUFFER, LightBufferLayout.TOTAL_BYTE_SIZE, GL15.GL_STREAM_DRAW);
                    GL15.glBufferSubData(GL21.GL_PIXEL_UNPACK_BUFFER, 0L, data);
                    GL11.glTexSubImage2D(
                            GL11.GL_TEXTURE_2D, 0, 0, 0,
                            LightBufferLayout.TEX_WIDTH, LightBufferLayout.TEX_HEIGHT,
                            GL11.GL_RGBA, GL11.GL_FLOAT, 0L
                    );
                } else {
                    GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
                    GL11.glTexSubImage2D(
                            GL11.GL_TEXTURE_2D, 0, 0, 0,
                            LightBufferLayout.TEX_WIDTH, LightBufferLayout.TEX_HEIGHT,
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
        Runnable cleanup = () -> {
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
            if (this.id != -1) {
                TextureUtil.releaseTextureId(this.id);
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
