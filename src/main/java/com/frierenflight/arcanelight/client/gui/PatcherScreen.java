// Copyright (c) 2026 Aling7788565. All Rights Reserved.
package com.frierenflight.arcanelight.client.gui;

import com.frierenflight.arcanelight.api.LightBufferLayout;
import com.frierenflight.arcanelight.client.ArcaneLightClientRuntime;
import com.frierenflight.arcanelight.compat.ActivePackDetector;
import com.frierenflight.arcanelight.compat.BridgeSelfCheck;
import com.frierenflight.arcanelight.compat.IrisOculusBridge;
import com.frierenflight.arcanelight.config.ArcaneLightConfig;
import com.frierenflight.arcanelight.patcher.AnchorPatchEngine;
import com.frierenflight.arcanelight.patcher.PatchManifest;
import com.frierenflight.arcanelight.patcher.PatchRecipe;
import com.frierenflight.arcanelight.patcher.PocShaderPackGenerator;
import com.frierenflight.arcanelight.patcher.ShaderPackDetector;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;

/**
 * In-game Arcane Light Bridge Studio GUI (opened/toggled via ']' keybind or Mods -> Config).
 * Features non-blocking async local patching, clipped pack row text with ellipsis (zero overlap),
 * Milestone 0 PoC pack generation, live status diagnostics, and real-time GPU budget sliders.
 */
public final class PatcherScreen extends Screen {

    private final Screen parent;
    private int activeTab = 0; // 0 = Shader Patcher, 1 = Lighting & Budget
    private int currentPage = 0;
    private List<ShaderPackDetector.DetectedPack> detectedPacks = Collections.emptyList();
    private Component feedbackLine = Component.empty();
    private int feedbackColor = 0x55FF88;
    private boolean busyPatching = false;
    private boolean scannedOnce = false;

    public PatcherScreen(Screen parent) {
        super(Component.translatable("gui.arcanelight_bridge.title"));
        this.parent = parent;
    }

    @Override
    public boolean isPauseScreen() {
        // Avoid triggering a heavy singleplayer world chunk-save freeze every time ']' opens Studio
        return false;
    }

    @Override
    protected void init() {
        super.init();
        if (!scannedOnce) {
            scannedOnce = true;
            rescanPacks();
        }
        rebuildWidgetsForTab();
    }

    private void rescanPacks() {
        Path dir = ArcaneLightClientRuntime.getShaderpacksDirectory();
        detectedPacks = ShaderPackDetector.scanShaderpacksDir(dir);
    }

    private void rebuildWidgetsForTab() {
        this.clearWidgets();

        int centerX = this.width / 2;
        int tabY = 24;
        int tabW = Math.min(148, Math.max(110, (this.width - 40) / 2));

        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.arcanelight_bridge.tab.patcher"),
                        b -> { activeTab = 0; rebuildWidgetsForTab(); })
                .bounds(centerX - tabW - 4, tabY, tabW, 20)
                .build());

        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.arcanelight_bridge.tab.settings"),
                        b -> { activeTab = 1; rebuildWidgetsForTab(); })
                .bounds(centerX + 4, tabY, tabW, 20)
                .build());

        if (activeTab == 0) {
            buildPatcherTab(centerX);
        } else {
            buildSettingsTab(centerX);
        }

        int footerY = Math.max(this.height - 26, 190);
        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.arcanelight_bridge.button.done"),
                        b -> onClose())
                .bounds(centerX - 75, footerY, 150, 20)
                .build());
    }

    private int computeRowLeft(int centerX) {
        int totalW = Math.min(this.width - 28, 430);
        return centerX - totalW / 2;
    }

    private int computeRowWidth() {
        return Math.min(this.width - 28, 430);
    }

    private int computeRowsPerPage() {
        int listAvailH = Math.max(24, this.height - 166);
        int unpagedMax = Math.max(1, listAvailH / 24);
        if (detectedPacks.size() <= unpagedMax) {
            return unpagedMax;
        }
        return Math.max(1, (listAvailH - 24) / 24);
    }

    private int computeTotalPages(int rowsPerPage) {
        if (detectedPacks.isEmpty()) return 1;
        return Math.max(1, (detectedPacks.size() + rowsPerPage - 1) / rowsPerPage);
    }

    private void buildPatcherTab(int centerX) {
        int topBtnY = 92;
        int totalW = computeRowWidth();
        int rowLeft = computeRowLeft(centerX);
        int gap = 5;
        int btnW = (totalW - gap * 3) / 4;
        int lastW = totalW - btnW * 3 - gap * 3;

        Button scanBtn = Button.builder(
                        Component.translatable("gui.arcanelight_bridge.button.scan"),
                        b -> { rescanPacks(); rebuildWidgetsForTab(); })
                .bounds(rowLeft, topBtnY, btnW, 20)
                .build();
        scanBtn.active = !busyPatching;
        this.addRenderableWidget(scanBtn);

        String probeKey = ArcaneLightClientRuntime.isLiveTestProbeActive()
                ? "gui.arcanelight_bridge.button.stop_probe"
                : "gui.arcanelight_bridge.button.test_scene";
        Button probeBtn = Button.builder(
                        Component.translatable(probeKey),
                        b -> {
                            if (ArcaneLightClientRuntime.isLiveTestProbeActive()) {
                                ArcaneLightClientRuntime.stopLiveTestProbe();
                                rebuildWidgetsForTab();
                            } else if (ArcaneLightClientRuntime.triggerLiveTestProbe()) {
                                onClose();
                            }
                        })
                .bounds(rowLeft + (btnW + gap), topBtnY, btnW, 20)
                .build();
        probeBtn.active = !busyPatching;
        this.addRenderableWidget(probeBtn);

        Button pocBtn = Button.builder(
                        Component.translatable("gui.arcanelight_bridge.button.poc"),
                        b -> handleGeneratePocAsync())
                .bounds(rowLeft + (btnW + gap) * 2, topBtnY, btnW, 20)
                .build();
        pocBtn.active = !busyPatching;
        this.addRenderableWidget(pocBtn);

        Button reloadBtn = Button.builder(
                        Component.translatable("gui.arcanelight_bridge.button.reload"),
                        b -> {
                            ArcaneLightClientRuntime.invalidatePackCache();
                            IrisOculusBridge.reloadShaderPack();
                        })
                .bounds(rowLeft + (btnW + gap) * 3, topBtnY, lastW, 20)
                .build();
        reloadBtn.active = !busyPatching;
        this.addRenderableWidget(reloadBtn);

        int rowY = 120;
        int patchBtnW = 86;
        int btnX = rowLeft + totalW - patchBtnW;
        int rowsPerPage = computeRowsPerPage();
        int totalPages = computeTotalPages(rowsPerPage);
        currentPage = Mth.clamp(currentPage, 0, totalPages - 1);

        int startIdx = currentPage * rowsPerPage;
        int endIdx = Math.min(detectedPacks.size(), startIdx + rowsPerPage);
        for (int i = startIdx; i < endIdx; i++) {
            int row = i - startIdx;
            ShaderPackDetector.DetectedPack pack = detectedPacks.get(i);
            String labelKey = pack.alreadyPatched()
                    ? "gui.arcanelight_bridge.button.repatch"
                    : "gui.arcanelight_bridge.button.patch";
            Button patchBtn = Button.builder(
                            Component.translatable(labelKey),
                            b -> handlePatchPackAsync(pack))
                    .bounds(btnX, rowY + row * 24, patchBtnW, 20)
                    .build();
            patchBtn.active = !busyPatching;
            this.addRenderableWidget(patchBtn);
        }

        if (totalPages > 1) {
            int navY = rowY + rowsPerPage * 24 + 2;
            int navBtnW = 72;
            Button prevBtn = Button.builder(
                            Component.translatable("gui.arcanelight_bridge.button.prev"),
                            b -> {
                                if (currentPage > 0) {
                                    currentPage--;
                                    rebuildWidgetsForTab();
                                }
                            })
                    .bounds(rowLeft, navY, navBtnW, 20)
                    .build();
            prevBtn.active = !busyPatching && currentPage > 0;
            this.addRenderableWidget(prevBtn);

            Button nextBtn = Button.builder(
                            Component.translatable("gui.arcanelight_bridge.button.next"),
                            b -> {
                                if (currentPage + 1 < totalPages) {
                                    currentPage++;
                                    rebuildWidgetsForTab();
                                }
                            })
                    .bounds(rowLeft + totalW - navBtnW, navY, navBtnW, 20)
                    .build();
            nextBtn.active = !busyPatching && (currentPage + 1 < totalPages);
            this.addRenderableWidget(nextBtn);
        }
    }

    private void buildSettingsTab(int centerX) {
        int colW = Math.min(180, Math.max(136, (this.width - 36) / 2));
        int leftX = centerX - colW - 5;
        int rightX = centerX + 5;
        int y0 = 46;
        int step = (this.height >= 260) ? 22 : 20;
        int btnH = (this.height >= 260) ? 19 : 17;

        this.addRenderableWidget(Button.builder(
                        toggleLabel("gui.arcanelight_bridge.opt.enabled", ArcaneLightConfig.isEnabled()),
                        b -> {
                            ArcaneLightConfig.ENABLED.set(!ArcaneLightConfig.isEnabled());
                            ArcaneLightConfig.saveSafely();
                            b.setMessage(toggleLabel("gui.arcanelight_bridge.opt.enabled", ArcaneLightConfig.isEnabled()));
                        })
                .bounds(leftX, y0, colW, btnH).build());

        this.addRenderableWidget(new IntBudgetSlider(
                leftX, y0 + step, colW, btnH, "gui.arcanelight_bridge.opt.max_points",
                0, LightBufferLayout.MAX_POINT_LIGHTS_ABI, ArcaneLightConfig.getMaxActivePoints(),
                v -> { ArcaneLightConfig.MAX_ACTIVE_POINTS.set(v); ArcaneLightConfig.saveSafely(); }
        ));

        this.addRenderableWidget(new IntBudgetSlider(
                leftX, y0 + step * 2, colW, btnH, "gui.arcanelight_bridge.opt.max_capsules",
                0, LightBufferLayout.MAX_CAPSULE_LIGHTS_ABI, ArcaneLightConfig.getMaxActiveCapsules(),
                v -> { ArcaneLightConfig.MAX_ACTIVE_CAPSULES.set(v); ArcaneLightConfig.saveSafely(); }
        ));

        this.addRenderableWidget(new IntBudgetSlider(
                leftX, y0 + step * 3, colW, btnH, "gui.arcanelight_bridge.opt.max_shadows",
                0, 16, ArcaneLightConfig.getMaxShadowLights(),
                v -> { ArcaneLightConfig.MAX_SHADOW_LIGHTS.set(v); ArcaneLightConfig.saveSafely(); }
        ));

        this.addRenderableWidget(new IntBudgetSlider(
                leftX, y0 + step * 4, colW, btnH, "gui.arcanelight_bridge.opt.shadow_steps",
                0, 16, ArcaneLightConfig.getShadowSteps(),
                v -> { ArcaneLightConfig.SHADOW_STEPS.set(v); ArcaneLightConfig.saveSafely(); }
        ));

        this.addRenderableWidget(new IntBudgetSlider(
                leftX, y0 + step * 5, colW, btnH, "gui.arcanelight_bridge.opt.max_volumetric",
                0, 16, ArcaneLightConfig.getMaxVolumetricLights(),
                v -> { ArcaneLightConfig.MAX_VOLUMETRIC_LIGHTS.set(v); ArcaneLightConfig.saveSafely(); }
        ));

        this.addRenderableWidget(Button.builder(
                        toggleLabel("gui.arcanelight_bridge.opt.soft_voxel_shadows", ArcaneLightConfig.isSoftVoxelShadowsEnabled()),
                        b -> {
                            ArcaneLightConfig.SOFT_VOXEL_SHADOWS.set(!ArcaneLightConfig.isSoftVoxelShadowsEnabled());
                            ArcaneLightConfig.saveSafely();
                            b.setMessage(toggleLabel("gui.arcanelight_bridge.opt.soft_voxel_shadows", ArcaneLightConfig.isSoftVoxelShadowsEnabled()));
                        })
                .bounds(leftX, y0 + step * 6, colW, btnH).build());

        this.addRenderableWidget(Button.builder(
                        toggleLabel("gui.arcanelight_bridge.opt.auto_patch", ArcaneLightConfig.isAutoPatchAndSwitchEnabled()),
                        b -> {
                            ArcaneLightConfig.AUTO_PATCH_AND_SWITCH.set(!ArcaneLightConfig.isAutoPatchAndSwitchEnabled());
                            ArcaneLightConfig.saveSafely();
                            b.setMessage(toggleLabel("gui.arcanelight_bridge.opt.auto_patch", ArcaneLightConfig.isAutoPatchAndSwitchEnabled()));
                        })
                .bounds(leftX, y0 + step * 7, colW, btnH).build());

        this.addRenderableWidget(new PercentSlider(
                rightX, y0, colW, btnH, "gui.arcanelight_bridge.opt.global_strength",
                0.0, 2.0, ArcaneLightConfig.getGlobalStrength(),
                v -> { ArcaneLightConfig.GLOBAL_STRENGTH.set(v); ArcaneLightConfig.saveSafely(); }
        ));

        this.addRenderableWidget(new PercentSlider(
                rightX, y0 + step, colW, btnH, "gui.arcanelight_bridge.opt.volumetric_scale",
                0.0, 2.0, ArcaneLightConfig.getVolumetricScale(),
                v -> { ArcaneLightConfig.VOLUMETRIC_SCALE.set(v); ArcaneLightConfig.saveSafely(); }
        ));

        this.addRenderableWidget(new PercentSlider(
                rightX, y0 + step * 2, colW, btnH, "gui.arcanelight_bridge.opt.specular_scale",
                0.0, 2.0, ArcaneLightConfig.getSpecularScale(),
                v -> { ArcaneLightConfig.SPECULAR_SCALE.set(v); ArcaneLightConfig.saveSafely(); }
        ));

        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.arcanelight_bridge.opt.texture_syntax", ArcaneLightConfig.getTextureSyntax().name()),
                        b -> {
                            AnchorPatchEngine.TextureSyntax next =
                                    ArcaneLightConfig.getTextureSyntax() == AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE
                                            ? AnchorPatchEngine.TextureSyntax.TEXTURE_STAGE
                                            : AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE;
                            ArcaneLightConfig.TEXTURE_SYNTAX.set(next.name());
                            ArcaneLightConfig.saveSafely();
                            b.setMessage(Component.translatable("gui.arcanelight_bridge.opt.texture_syntax", next.name()));
                        })
                .bounds(rightX, y0 + step * 3, colW, btnH).build());

        this.addRenderableWidget(Button.builder(
                        toggleLabel("gui.arcanelight_bridge.opt.terrain_handoff", ArcaneLightConfig.isAutoHandoffTerrain()),
                        b -> {
                            ArcaneLightConfig.AUTO_HANDOFF_TERRAIN.set(!ArcaneLightConfig.isAutoHandoffTerrain());
                            ArcaneLightConfig.saveSafely();
                            b.setMessage(toggleLabel("gui.arcanelight_bridge.opt.terrain_handoff", ArcaneLightConfig.isAutoHandoffTerrain()));
                        })
                .bounds(rightX, y0 + step * 4, colW, btnH).build());

        this.addRenderableWidget(Button.builder(
                        toggleLabel("gui.arcanelight_bridge.opt.volumetric_handoff", ArcaneLightConfig.isAutoHandoffVolumetric()),
                        b -> {
                            ArcaneLightConfig.AUTO_HANDOFF_VOLUMETRIC.set(!ArcaneLightConfig.isAutoHandoffVolumetric());
                            ArcaneLightConfig.saveSafely();
                            b.setMessage(toggleLabel("gui.arcanelight_bridge.opt.volumetric_handoff", ArcaneLightConfig.isAutoHandoffVolumetric()));
                        })
                .bounds(rightX, y0 + step * 5, colW, btnH).build());

        this.addRenderableWidget(Button.builder(
                        toggleLabel("gui.arcanelight_bridge.opt.macro_voxel_skip", ArcaneLightConfig.isMacroVoxelSkipEnabled()),
                        b -> {
                            ArcaneLightConfig.MACRO_VOXEL_SKIP.set(!ArcaneLightConfig.isMacroVoxelSkipEnabled());
                            ArcaneLightConfig.saveSafely();
                            b.setMessage(toggleLabel("gui.arcanelight_bridge.opt.macro_voxel_skip", ArcaneLightConfig.isMacroVoxelSkipEnabled()));
                        })
                .bounds(rightX, y0 + step * 6, colW, btnH).build());

        this.addRenderableWidget(Button.builder(
                        toggleLabel("gui.arcanelight_bridge.opt.auto_banner", ArcaneLightConfig.isAutoStatusBannerEnabled()),
                        b -> {
                            ArcaneLightConfig.AUTO_STATUS_BANNER.set(!ArcaneLightConfig.isAutoStatusBannerEnabled());
                            ArcaneLightConfig.saveSafely();
                            b.setMessage(toggleLabel("gui.arcanelight_bridge.opt.auto_banner", ArcaneLightConfig.isAutoStatusBannerEnabled()));
                        })
                .bounds(rightX, y0 + step * 7, colW, btnH).build());
    }

    private void handlePatchPackAsync(ShaderPackDetector.DetectedPack pack) {
        if (busyPatching) return;
        busyPatching = true;
        ArcaneLightClientRuntime.onManualPatchRequested(pack.displayName());
        feedbackColor = 0xFFDD66;
        feedbackLine = Component.translatable("gui.arcanelight_bridge.status.patching", pack.displayName());
        rebuildWidgetsForTab();

        AnchorPatchEngine.TextureSyntax syntax = ArcaneLightConfig.getTextureSyntax();
        CompletableFuture.supplyAsync(() -> {
            PatchRecipe recipe = PatchRecipe.loadWithExternalOverride(
                    pack.packFamily(), ArcaneLightClientRuntime.getExternalRecipesDirectory()
            );
            return AnchorPatchEngine.patch(pack.sourcePath(), pack.expectedPatchedDir(), recipe, syntax, false);
        }).whenComplete((report, err) -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) return;
            mc.execute(() -> {
                busyPatching = false;
                if (err != null) {
                    Throwable cause = err.getCause() != null ? err.getCause() : err;
                    System.err.println("[ArcaneLightBridge] Async patch error: " + cause.getMessage());
                    feedbackColor = 0xFF5555;
                    feedbackLine = Component.translatable("gui.arcanelight_bridge.result.failed", String.valueOf(cause.getMessage()));
                } else if (report != null && report.success()) {
                    System.out.println("[ArcaneLightBridge] Patched '" + pack.displayName() + "' -> '"
                            + pack.expectedPatchedDir().getFileName() + "' (" + report.appliedRuleCount()
                            + " rules, warnings=" + report.warnings().size() + ")");
                    feedbackColor = 0x55FF88;
                    feedbackLine = Component.translatable(
                            "gui.arcanelight_bridge.result.success",
                            pack.displayName(),
                            pack.expectedPatchedDir().getFileName().toString(),
                            report.appliedRuleCount()
                    );
                    ArcaneLightClientRuntime.invalidatePackCache();
                    rescanPacks();
                } else {
                    String errMsg = report != null ? report.summaryError() : "Unknown error";
                    System.err.println("[ArcaneLightBridge] Failed patching '" + pack.displayName() + "': " + errMsg);
                    feedbackColor = 0xFF5555;
                    feedbackLine = Component.translatable("gui.arcanelight_bridge.result.failed", errMsg);
                }
                rebuildWidgetsForTab();
            });
        });
    }

    private void handleGeneratePocAsync() {
        if (busyPatching) return;
        busyPatching = true;
        feedbackColor = 0xFFDD66;
        feedbackLine = Component.translatable("gui.arcanelight_bridge.status.patching", PocShaderPackGenerator.POC_PACK_NAME);
        rebuildWidgetsForTab();

        Path spDir = ArcaneLightClientRuntime.getShaderpacksDirectory();
        AnchorPatchEngine.TextureSyntax syntax = ArcaneLightConfig.getTextureSyntax();
        CompletableFuture.supplyAsync(() -> {
            try {
                return PocShaderPackGenerator.generate(spDir, syntax);
            } catch (Throwable t) {
                throw new RuntimeException(t);
            }
        }).whenComplete((out, err) -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) return;
            mc.execute(() -> {
                busyPatching = false;
                if (err != null) {
                    Throwable cause = err.getCause() != null ? err.getCause() : err;
                    feedbackColor = 0xFF5555;
                    feedbackLine = Component.translatable("gui.arcanelight_bridge.result.failed", String.valueOf(cause.getMessage()));
                } else {
                    System.out.println("[ArcaneLightBridge] Generated Milestone 0 PoC pack at: " + out);
                    feedbackColor = 0x55DDFF;
                    feedbackLine = Component.translatable("gui.arcanelight_bridge.result.poc_ok", out.getFileName().toString());
                    ArcaneLightClientRuntime.invalidatePackCache();
                }
                rebuildWidgetsForTab();
            });
        });
    }

    private static Component toggleLabel(String key, boolean enabled) {
        return Component.translatable(key,
                Component.translatable(enabled ? "gui.arcanelight_bridge.on" : "gui.arcanelight_bridge.off"));
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == InputConstants.KEY_RBRACKET) {
            onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, this.width, this.height, 0xBB0D111A);
        super.render(graphics, mouseX, mouseY, partialTick);

        graphics.drawCenteredString(this.font, this.title, this.width / 2, 10, 0x7CE8FF);

        if (activeTab == 0) {
            renderStatusBanner(graphics);
            renderDetectedPacksList(graphics);
        }

        if (!feedbackLine.getString().isEmpty()) {
            String trimmedFb = ellipsize(feedbackLine.getString(), Math.max(120, this.width - 24));
            graphics.drawCenteredString(this.font, trimmedFb, this.width / 2, Math.max(this.height - 42, 174), feedbackColor);
        }
    }

    private void renderStatusBanner(GuiGraphics graphics) {
        int centerX = this.width / 2;
        String activeName = IrisOculusBridge.isShaderPackInUse()
                ? IrisOculusBridge.getActiveShaderPackName()
                : Component.translatable("gui.arcanelight_bridge.status.vanilla").getString();
        graphics.drawCenteredString(
                this.font,
                ellipsize(Component.translatable("gui.arcanelight_bridge.status.active_pack", activeName).getString(), this.width - 24),
                centerX, 49, 0xDDEEFF
        );

        ActivePackDetector det = ArcaneLightClientRuntime.getPackDetector();
        PatchManifest m = det != null ? det.getActiveManifest() : null;
        if (ArcaneLightClientRuntime.isBridgeRunning() && m != null) {
            LightBufferLayout.PackResult res = ArcaneLightClientRuntime.getLastPackResult();
            graphics.drawCenteredString(
                    this.font,
                    Component.translatable(
                            "gui.arcanelight_bridge.status.bridge_on",
                            m.packFamily, m.uploadStage, res.packedPointCount(), res.packedCapsuleCount()
                    ),
                    centerX, 61, 0x55FF88
            );
        } else {
            graphics.drawCenteredString(
                    this.font,
                    Component.translatable("gui.arcanelight_bridge.status.bridge_off"),
                    centerX, 61, 0xFFCC66
            );
        }

        String tStr = ArcaneLightClientRuntime.isNativeTerrainLightingActive() ? "ON" : "OFF";
        String vStr = ArcaneLightClientRuntime.isNativeVolumetricScatterActive() ? "ON" : "OFF";
        graphics.drawCenteredString(
                this.font,
                Component.translatable("gui.arcanelight_bridge.status.handoff",
                        tStr, vStr, ArcaneLightClientRuntime.getBackendName()),
                centerX, 72, 0x99BBDD
        );

        BridgeSelfCheck.Report sc = ArcaneLightClientRuntime.getLastSelfCheck();
        if (sc != null && sc.pipelineHealthy()) {
            graphics.drawCenteredString(
                    this.font,
                    Component.translatable(
                            "gui.arcanelight_bridge.status.subsystems",
                            sc.magicLightOk() ? "✓" : "✗",
                            sc.voxelShadowOk() ? "✓" : "✗",
                            sc.waterReflectionOk() ? "✓" : "✗",
                            sc.volumetricFogOk() ? "✓" : "✗"
                    ),
                    centerX, 82, sc.allFourVisualSystemsOk() ? 0x66FFAA : 0xFFDD66
            );
        }
    }

    private void renderDetectedPacksList(GuiGraphics graphics) {
        int centerX = this.width / 2;
        int rowLeft = computeRowLeft(centerX);
        int totalW = computeRowWidth();
        int patchBtnW = 86;
        int boxRight = rowLeft + totalW - patchBtnW - 6;
        int rowY = 120;

        if (detectedPacks.isEmpty()) {
            graphics.drawCenteredString(
                    this.font,
                    Component.translatable("gui.arcanelight_bridge.no_packs"),
                    centerX, rowY + 8, 0xAAAAAA
            );
            return;
        }

        int rowsPerPage = computeRowsPerPage();
        int totalPages = computeTotalPages(rowsPerPage);
        int page = Mth.clamp(currentPage, 0, totalPages - 1);
        int startIdx = page * rowsPerPage;
        int endIdx = Math.min(detectedPacks.size(), startIdx + rowsPerPage);

        for (int i = startIdx; i < endIdx; i++) {
            int row = i - startIdx;
            ShaderPackDetector.DetectedPack pack = detectedPacks.get(i);
            int y = rowY + row * 24;
            graphics.fill(rowLeft, y, boxRight, y + 20, 0x77192334);

            String tag = familyTag(pack.packFamily());
            int tagColor = familyColor(pack.packFamily());
            String badge = Component.translatable(
                    pack.alreadyPatched() ? "gui.arcanelight_bridge.pack.patched" : "gui.arcanelight_bridge.pack.ready"
            ).getString();
            int badgeColor = pack.alreadyPatched() ? 0x55FF88 : 0x99BBCC;

            int tagW = this.font.width(tag);
            int badgeW = this.font.width(badge);
            int innerPad = 6;
            int maxNameW = Math.max(40, (boxRight - rowLeft) - innerPad * 2 - tagW - badgeW - 6);
            String clippedName = ellipsize(pack.displayName(), maxNameW);

            graphics.drawString(this.font, tag, rowLeft + innerPad, y + 6, tagColor);
            graphics.drawString(this.font, clippedName, rowLeft + innerPad + tagW, y + 6, pack.alreadyPatched() ? 0xCCFFDD : 0xFFFFFF);
            graphics.drawString(this.font, badge, boxRight - innerPad - badgeW, y + 6, badgeColor);
        }

        if (totalPages > 1) {
            int navY = rowY + rowsPerPage * 24 + 8;
            graphics.drawCenteredString(
                    this.font,
                    Component.translatable("gui.arcanelight_bridge.page_info", page + 1, totalPages),
                    centerX, navY, 0x99BBDD
            );
        }
    }

    private static String familyTag(String family) {
        if (family == null) return "[Pack] ";
        return switch (family) {
            case "bliss" -> "[Bliss] ";
            case "complementary" -> "[Comp] ";
            case "bsl" -> "[BSL] ";
            case "photon" -> "[Photon] ";
            case "solas" -> "[Solas] ";
            case "makeup" -> "[MakeUp] ";
            default -> "[" + family + "] ";
        };
    }

    private static int familyColor(String family) {
        if (family == null) return 0xCCCCCC;
        return switch (family) {
            case "bliss" -> 0x77DDFF;
            case "complementary" -> 0xFFCC77;
            case "bsl" -> 0x88EE99;
            case "photon" -> 0xCC99FF;
            case "solas" -> 0xFF99CC;
            case "makeup" -> 0xFFEE66;
            default -> 0xCCCCCC;
        };
    }

    private String ellipsize(String text, int maxWidth) {
        if (text == null || maxWidth <= 0) return "";
        if (this.font.width(text) <= maxWidth) return text;
        int dotsW = this.font.width("...");
        if (maxWidth <= dotsW) return "...";
        return this.font.plainSubstrByWidth(text, maxWidth - dotsW) + "...";
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(this.parent);
    }

    private static final class IntBudgetSlider extends AbstractSliderButton {
        private final String langKey;
        private final int min;
        private final int max;
        private final IntConsumer onChanged;

        IntBudgetSlider(int x, int y, int w, int h, String langKey, int min, int max, int initial, IntConsumer onChanged) {
            super(x, y, w, h, Component.empty(), (max > min) ? (double) (initial - min) / (max - min) : 0.0);
            this.langKey = langKey;
            this.min = min;
            this.max = max;
            this.onChanged = onChanged;
            updateMessage();
        }

        private int currentInt() {
            return Mth.clamp((int) Math.round(min + this.value * (max - min)), min, max);
        }

        @Override
        protected void updateMessage() {
            this.setMessage(Component.translatable(langKey, currentInt()));
        }

        @Override
        protected void applyValue() {
            onChanged.accept(currentInt());
        }
    }

    private static final class PercentSlider extends AbstractSliderButton {
        private final String langKey;
        private final double min;
        private final double max;
        private final DoubleConsumer onChanged;

        PercentSlider(int x, int y, int w, int h, String langKey, double min, double max, double initial, DoubleConsumer onChanged) {
            super(x, y, w, h, Component.empty(), (max > min) ? (initial - min) / (max - min) : 0.0);
            this.langKey = langKey;
            this.min = min;
            this.max = max;
            this.onChanged = onChanged;
            updateMessage();
        }

        private double currentVal() {
            double raw = min + this.value * (max - min);
            return Math.round(Mth.clamp(raw, min, max) * 20.0) / 20.0;
        }

        @Override
        protected void updateMessage() {
            this.setMessage(Component.translatable(langKey, (int) Math.round(currentVal() * 100.0)));
        }

        @Override
        protected void applyValue() {
            onChanged.accept(currentVal());
        }
    }
}
