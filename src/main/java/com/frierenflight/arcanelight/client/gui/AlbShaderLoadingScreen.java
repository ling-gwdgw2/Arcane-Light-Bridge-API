// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.client.gui;

import com.frierenflight.arcanelight.client.McClientCompat;
import com.frierenflight.arcanelight.patcher.PatchManifest;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;

import java.util.List;

/**
 * Full-screen AAA-style shader compilation splash screen displayed during background shader patching
 * and immediately BEFORE synchronous Iris/Oculus GPU shader compilation ({@code Iris.reload()}).
 *
 * <p>Renders an opaque full-bleed aspect-ratio-preserving splash illustration with a cinematic bottom
 * gradient scrim, sleek progress bar, and version footer — completely hiding the frozen world/HUD
 * behind it. Tracks {@link #stageRenderedFrames} inside {@link #render(GuiGraphics, int, int, float)}
 * so {@code ArcaneLightClientRuntime} yields at least 2 full render/swap frames before blocking the
 * render thread on GPU driver compilation.
 */
public final class AlbShaderLoadingScreen extends Screen {

    public enum Stage {
        PATCHING,
        COMPILING
    }

    private static final ResourceLocation BG_TEXTURE = McClientCompat.resourceLocation(
            "arcanelight_bridge", "textures/gui/shader_loading_bg.png"
    );
    private static final int BG_TEX_W = 1280;
    private static final int BG_TEX_H = 720;

    private final Screen returnScreen;
    private Stage stage;
    private String packName;
    private boolean isUpgrade;
    private int stageRenderedFrames = 0;
    private long stageStartMs;

    public AlbShaderLoadingScreen(Screen returnScreen, Stage initialStage, String packName, boolean isUpgrade) {
        super(Component.translatable("gui.arcanelight_bridge.loading.title"));
        this.returnScreen = (returnScreen instanceof AlbShaderLoadingScreen nested)
                ? nested.returnScreen
                : returnScreen;
        this.stage = (initialStage != null) ? initialStage : Stage.COMPILING;
        this.packName = (packName != null) ? packName : "";
        this.isUpgrade = isUpgrade;
        this.stageStartMs = System.currentTimeMillis();
    }

    public Screen getReturnScreen() {
        return returnScreen;
    }

    public Stage getStage() {
        return stage;
    }

    public void updateStage(Stage newStage, String newPackName, boolean upgrade) {
        Stage targetStage = (newStage != null) ? newStage : Stage.COMPILING;
        String safePack = (newPackName != null) ? newPackName : "";
        boolean changed = (this.stage != targetStage)
                || !safePack.equals(this.packName)
                || (this.isUpgrade != upgrade);
        this.stage = targetStage;
        this.packName = safePack;
        this.isUpgrade = upgrade;
        if (changed) {
            this.stageRenderedFrames = 0;
            this.stageStartMs = System.currentTimeMillis();
        }
    }

    /** Returns {@code true} once this screen has rendered the current stage at least {@code minFrames} times. */
    public boolean hasRenderedCurrentStage(int minFrames) {
        return this.stageRenderedFrames >= Math.max(1, minFrames);
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    public boolean isPauseScreen() {
        // Avoid triggering a heavy singleplayer chunk-save freeze while showing shader compilation status
        return false;
    }

    /**
     * Cross-loader background hook (MC 1.21.1/1.21.4 no-op override, compiles cleanly on MC 1.20.1).
     */
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // Full-screen artwork and scrim are rendered cleanly once in render()
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.stageRenderedFrames++;

        // 1. 100% opaque obsidian base so the frozen world, hotbar, and HUD are completely hidden
        graphics.fill(0, 0, this.width, this.height, 0xFF060912);

        // 2. Full-bleed aspect-ratio-preserving ("cover") splash artwork
        renderCoverSplashBackground(graphics);

        // 3. Cinematic top vignette + smooth lower-third obsidian fade for crisp AAA readability
        int topVigH = Math.max(20, this.height / 7);
        graphics.fillGradient(0, 0, this.width, topVigH, 0x80040710, 0x00040710);

        int scrimTop = Math.max(0, this.height - Math.max(108, (int) (this.height * 0.38f)));
        int solidEdge = Math.max(scrimTop, this.height - 22);
        graphics.fillGradient(0, scrimTop, this.width, solidEdge, 0x00050914, 0xD8050914);
        graphics.fillGradient(0, solidEdge, this.width, this.height, 0xD8050914, 0xF503060E);

        // 4. Bottom-docked AAA progress cluster
        int centerX = this.width / 2;
        int footerY = this.height - 14;
        int maxTextW = Math.max(160, this.width - 36);
        int barW = Mth.clamp((int) (this.width * 0.44f), 180, 440);
        int barH = 3;
        int barX = centerX - barW / 2;
        int barY = Math.max(56, this.height - Math.max(54, Math.min(72, (int) (this.height * 0.18f))));

        // Primary stage headline
        Component primaryMsg;
        if (stage == Stage.PATCHING) {
            String key = isUpgrade
                    ? "gui.arcanelight_bridge.loading.upgrading"
                    : "gui.arcanelight_bridge.loading.patching";
            primaryMsg = Component.translatable(key, packName);
        } else {
            primaryMsg = (packName != null && !packName.isBlank())
                    ? Component.translatable("gui.arcanelight_bridge.loading.compiling", packName)
                    : Component.translatable("gui.arcanelight_bridge.loading.reloading");
        }
        String primaryClipped = ellipsize(primaryMsg.getString(), maxTextW);
        graphics.drawCenteredString(this.font, primaryClipped, centerX, barY - 26, 0xFFF5FAFF);

        // Step / GPU explanation subtitle directly above the bar
        Component stepMsg = (stage == Stage.PATCHING)
                ? Component.translatable("gui.arcanelight_bridge.loading.patch_detail")
                : Component.translatable("gui.arcanelight_bridge.loading.compile_detail_1");
        String stepClipped = ellipsize(stepMsg.getString(), maxTextW);
        graphics.drawCenteredString(this.font, stepClipped, centerX, barY - 13, 0xFF9DE7FF);

        // Ultra-sleek illuminated AAA progress bar
        renderProgressBar(graphics, barX, barY, barW, barH);

        // Bottom note directly under the bar
        Component noteMsg = (stage == Stage.PATCHING)
                ? Component.translatable("gui.arcanelight_bridge.loading.please_wait")
                : Component.translatable("gui.arcanelight_bridge.loading.compile_detail_2");
        int noteColor = (stage == Stage.COMPILING) ? 0xFFE8CA7E : 0xFFB8D4EE;
        int noteMaxW = Math.min(maxTextW, Math.max(barW + 84, 320));
        int noteY = barY + 10;
        if (noteY + 22 < footerY) {
            drawCenteredWrapped(graphics, noteMsg, centerX, noteY, noteMaxW, noteColor, 2);
        } else if (noteY + 10 < footerY) {
            graphics.drawCenteredString(this.font, ellipsize(noteMsg.getString(), noteMaxW), centerX, noteY, noteColor);
        }

        // 5. Corner version & branding footer
        String versionStr = Component.translatable(
                "gui.arcanelight_bridge.loading.footer_version",
                PatchManifest.CURRENT_BRIDGE_VERSION,
                PatchManifest.CURRENT_ABI_VERSION
        ).getString();
        int leftX = 12;
        int leftW = this.font.width(versionStr);
        graphics.drawString(this.font, versionStr, leftX, footerY, 0xFFA8BCD4);

        String brandStr = this.title.getString();
        int rightW = this.font.width(brandStr);
        int rightX = this.width - 12 - rightW;
        if (leftX + leftW + 18 < rightX) {
            graphics.drawString(this.font, brandStr, rightX, footerY, 0xFF8AA8C8);
        }

        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void renderCoverSplashBackground(GuiGraphics graphics) {
        if (this.width <= 0 || this.height <= 0) {
            return;
        }
        double screenAspect = (double) this.width / (double) this.height;
        double texAspect = (double) BG_TEX_W / (double) BG_TEX_H;

        float u0;
        float v0;
        int uW;
        int vH;
        if (screenAspect > texAspect) {
            // Ultrawide: fit full texture width and crop vertically keeping the prism framed above the bottom bar
            u0 = 0.0f;
            uW = BG_TEX_W;
            vH = Mth.clamp((int) Math.round(BG_TEX_W / screenAspect), 1, BG_TEX_H);
            v0 = (float) Math.max(0.0, (BG_TEX_H - vH) * 0.44);
        } else {
            // Standard / 4:3 / portrait: fit full texture height and crop horizontally centered on the prism
            v0 = 0.0f;
            vH = BG_TEX_H;
            uW = Mth.clamp((int) Math.round(BG_TEX_H * screenAspect), 1, BG_TEX_W);
            u0 = (float) Math.max(0.0, (BG_TEX_W - uW) * 0.5);
        }
        McClientCompat.blitTexture(
                graphics,
                BG_TEXTURE,
                0, 0,
                this.width, this.height,
                u0, v0,
                uW, vH,
                BG_TEX_W, BG_TEX_H
        );
    }

    private void renderProgressBar(GuiGraphics graphics, int barX, int barY, int barW, int barH) {
        // Subtle dark border + translucent slate track
        graphics.fill(barX - 1, barY - 1, barX + barW + 1, barY + barH + 1, 0x66000000);
        graphics.fill(barX, barY, barX + barW, barY + barH, 0x55B8D0EA);

        if (stage == Stage.PATCHING) {
            // Live animated progress during async background patching
            long elapsedMs = Math.max(0L, System.currentTimeMillis() - stageStartMs);
            float baseFrac = Mth.clamp(0.18f + (float) (1.0 - Math.exp(-elapsedMs / 900.0)) * 0.30f, 0.18f, 0.48f);
            int fillW = Math.max(12, (int) (barW * baseFrac));

            graphics.fill(barX, barY - 1, barX + fillW, barY + barH + 1, 0x337CE8FF);
            graphics.fill(barX, barY, barX + fillW, barY + barH, 0xFF7CE8FF);
            graphics.fill(barX, barY, barX + fillW, barY + Math.max(1, barH - 1), 0xFFEAFBFF);

            // Soft animated comet highlight sweeping within the active bar
            float sweep = (float) ((elapsedMs % 1200L) / 1200.0);
            int segW = Math.max(14, fillW / 3);
            int segX = barX + (int) (sweep * Math.max(1, fillW - segW));
            graphics.fill(segX, barY, Math.min(barX + fillW, segX + segW), barY + barH, 0xFFFFFFFF);
        } else {
            // Step 2/2 GPU compilation: crisp illuminated white-cyan bar with soft specular tip
            int fillW = Math.max(24, (int) (barW * 0.68f));
            graphics.fill(barX, barY - 1, barX + fillW, barY + barH + 1, 0x387CE8FF);
            graphics.fill(barX, barY, barX + fillW, barY + barH, 0xFF8BE8FF);
            graphics.fill(barX, barY, barX + fillW, barY + Math.max(1, barH - 1), 0xFFFFFFFF);

            // Radiant leading spark at the tip of the progress fill
            int tipX = barX + fillW - 3;
            graphics.fill(tipX - 1, barY - 1, tipX + 5, barY + barH + 1, 0x887CE8FF);
            graphics.fill(tipX, barY, tipX + 4, barY + barH, 0xFFFFFFFF);
        }
    }

    private int drawCenteredWrapped(
            GuiGraphics graphics, Component msg, int centerX, int startY, int maxWidth, int color, int maxLines
    ) {
        List<FormattedCharSequence> lines = this.font.split(msg, maxWidth);
        int count = Math.min(lines.size(), maxLines);
        int y = startY;
        for (int i = 0; i < count; i++) {
            FormattedCharSequence seq = lines.get(i);
            graphics.drawString(this.font, seq, centerX - this.font.width(seq) / 2, y, color);
            y += 11;
        }
        return y;
    }

    private String ellipsize(String text, int maxWidth) {
        if (text == null || maxWidth <= 0) return "";
        if (this.font.width(text) <= maxWidth) return text;
        int dotsW = this.font.width("...");
        if (maxWidth <= dotsW) return this.font.plainSubstrByWidth(text, maxWidth);
        return this.font.plainSubstrByWidth(text, maxWidth - dotsW) + "...";
    }

    public void dismissSafely() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.screen == this) {
            mc.setScreen(this.returnScreen);
        }
    }
}
