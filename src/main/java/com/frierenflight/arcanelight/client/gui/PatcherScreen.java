// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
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
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;

/**
 * In-game Arcane Light Bridge Studio GUI (opened/toggled via configured Studio keybind or Mods -> Config).
 * Features non-blocking async local patching &amp; pack scanning, cross-loader pagination for both tabs,
 * debounced slider config persistence, Milestone 0 PoC pack generation, and live status diagnostics.
 */
public final class PatcherScreen extends Screen {

    private static final String STUDIO_KEYBIND_NAME = "key.arcanelight_bridge.open_studio";
    private static final AtomicBoolean MANUAL_OP_IN_PROGRESS = new AtomicBoolean(false);

    private final Screen parent;
    private int activeTab = 0; // 0 = Shader Patcher, 1 = Lighting & Budget
    private int currentPage = 0;
    private int settingsPage = 0;
    private int cachedSettingsRowCount = 10;
    private List<ShaderPackDetector.DetectedPack> detectedPacks = Collections.emptyList();
    private Component feedbackLine = Component.empty();
    private int feedbackColor = 0x55FF88;
    private boolean scannedOnce = false;
    private boolean scanningPacks = false;
    private int scanGeneration = 0;
    private boolean configDirty = false;
    private boolean lastObservedBusy = false;
    private boolean lastObservedProbeActive = false;

    @FunctionalInterface
    private interface SettingWidgetFactory {
        AbstractWidget create(int x, int y, int w, int h);
    }

    private record SettingRow(SettingWidgetFactory left, SettingWidgetFactory right) {}

    public PatcherScreen(Screen parent) {
        super(Component.translatable("gui.arcanelight_bridge.title"));
        this.parent = parent;
    }

    @Override
    public boolean isPauseScreen() {
        // Avoid triggering a heavy singleplayer world chunk-save freeze every time Studio opens
        return false;
    }

    @Override
    protected void init() {
        super.init();
        boolean triggerInitialScan = !scannedOnce;
        if (triggerInitialScan) {
            ArcaneLightConfig.reloadIfModified();
            scannedOnce = true;
            scanningPacks = true;
        }
        rebuildWidgetsForTab();
        if (triggerInitialScan) {
            rescanPacksAsync();
        }
    }

    @Override
    public void tick() {
        super.tick();
        boolean busyNow = isPatchBusy();
        boolean probeNow = ArcaneLightClientRuntime.isLiveTestProbeActive();
        if (busyNow != lastObservedBusy || probeNow != lastObservedProbeActive) {
            lastObservedBusy = busyNow;
            lastObservedProbeActive = probeNow;
            rebuildWidgetsForTab();
        }
    }

    private boolean isPatchBusy() {
        return MANUAL_OP_IN_PROGRESS.get()
                || AnchorPatchEngine.isPatchInProgress()
                || ArcaneLightClientRuntime.isManualReloadPending();
    }

    private void markConfigDirty() {
        this.configDirty = true;
    }

    private void flushConfigIfDirty() {
        if (this.configDirty) {
            this.configDirty = false;
            ArcaneLightConfig.saveSafely();
        }
    }

    private void rescanPacksAsync() {
        final int gen = ++this.scanGeneration;
        this.scanningPacks = true;
        if (this.minecraft != null && this.minecraft.screen == this) {
            rebuildWidgetsForTab();
        }
        Path dir = ArcaneLightClientRuntime.getShaderpacksDirectory();
        CompletableFuture.supplyAsync(() -> ShaderPackDetector.scanShaderpacksDir(dir))
                .whenComplete((packs, err) -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc == null) return;
                    mc.execute(() -> {
                        if (gen != this.scanGeneration) return;
                        this.scanningPacks = false;
                        if (err == null && packs != null) {
                            this.detectedPacks = packs;
                        }
                        if (this.minecraft != null && this.minecraft.screen == this) {
                            rebuildWidgetsForTab();
                        }
                    });
                });
    }

    private boolean isCompactHeight() {
        return this.height < 216;
    }

    private int computeFooterY() {
        int margin = isCompactHeight() ? 22 : 26;
        return Math.max(48, this.height - margin);
    }

    private int computeFeedbackY(int footerY) {
        return footerY - (isCompactHeight() ? 12 : 14);
    }

    private int computeTabY() {
        return isCompactHeight() ? 16 : 24;
    }

    private int computeTabHeight() {
        return isCompactHeight() ? 18 : 20;
    }

    private int computePatcherTopBtnY() {
        return isCompactHeight() ? 78 : 92;
    }

    private int computePatcherListTopY() {
        return isCompactHeight() ? 100 : 120;
    }

    private int computePatcherRowStep() {
        return isCompactHeight() ? 22 : 24;
    }

    private int computePatchBtnWidth(int totalW) {
        return Math.min(86, Math.max(64, totalW / 4));
    }

    private int computeInlineNavBtnWidth() {
        return 56;
    }

    private int computeSettingsColWidth() {
        return Math.min(180, Math.max(136, (this.width - 36) / 2));
    }

    private int computeSettingsTopY() {
        return isCompactHeight() ? 38 : 48;
    }

    private void rebuildWidgetsForTab() {
        this.clearWidgets();
        this.lastObservedBusy = isPatchBusy();
        this.lastObservedProbeActive = ArcaneLightClientRuntime.isLiveTestProbeActive();

        int centerX = this.width / 2;
        int tabY = computeTabY();
        int tabH = computeTabHeight();
        int tabW = Math.min(148, Math.max(110, (this.width - 40) / 2));

        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.arcanelight_bridge.tab.patcher"),
                        b -> {
                            flushConfigIfDirty();
                            activeTab = 0;
                            rebuildWidgetsForTab();
                        })
                .bounds(centerX - tabW - 4, tabY, tabW, tabH)
                .build());

        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.arcanelight_bridge.tab.settings"),
                        b -> {
                            activeTab = 1;
                            rebuildWidgetsForTab();
                        })
                .bounds(centerX + 4, tabY, tabW, tabH)
                .build());

        int footerY = computeFooterY();
        if (activeTab == 0) {
            buildPatcherTab(centerX, footerY);
        } else {
            buildSettingsTab(centerX, footerY);
        }

        boolean inlineNav = (activeTab == 0)
                ? isPatcherNavInline(footerY)
                : isSettingsNavInline(footerY);
        int doneW;
        if (inlineNav) {
            int spanW = (activeTab == 0) ? computeRowWidth() : (computeSettingsColWidth() * 2 + 10);
            doneW = Math.min(130, Math.max(60, spanW - computeInlineNavBtnWidth() * 2 - 12));
        } else {
            doneW = Math.min(150, Math.max(80, this.width - 28));
        }

        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.arcanelight_bridge.button.done"),
                        b -> onClose())
                .bounds(centerX - doneW / 2, footerY, doneW, 20)
                .build());
    }

    private int computeRowLeft(int centerX) {
        int totalW = computeRowWidth();
        return centerX - totalW / 2;
    }

    private int computeRowWidth() {
        return Math.min(this.width - 28, 430);
    }

    private int computeRowsPerPage(int footerY) {
        int listTopY = computePatcherListTopY();
        int step = computePatcherRowStep();
        int feedbackY = computeFeedbackY(footerY);
        int listBottomLimit = feedbackY - 3;
        int listAvailH = Math.max(20, listBottomLimit - listTopY);
        int unpagedMax = Math.max(1, (listAvailH + (step - 20)) / step);
        if (detectedPacks.size() <= unpagedMax) {
            return unpagedMax;
        }
        // Keep a dedicated 20px pagination bar (+2px gap) above feedbackY when vertical space allows
        if (listAvailH >= 20 + 2 + 20) {
            int availForRows = listAvailH - 22;
            return Math.max(1, (availForRows + (step - 20)) / step);
        }
        // Ultra-compact heights move < Prev / Next > inline onto footerY flanking Done
        return unpagedMax;
    }

    private boolean isPatcherNavInline(int footerY) {
        int rowsPerPage = computeRowsPerPage(footerY);
        int totalPages = computeTotalPages(rowsPerPage);
        if (totalPages <= 1) {
            return false;
        }
        int listTopY = computePatcherListTopY();
        int step = computePatcherRowStep();
        int feedbackY = computeFeedbackY(footerY);
        int navY = listTopY + (rowsPerPage - 1) * step + 20 + 2;
        return (navY + 20) > (feedbackY - 3);
    }

    private int computeTotalPages(int rowsPerPage) {
        if (detectedPacks.isEmpty()) return 1;
        return Math.max(1, (detectedPacks.size() + rowsPerPage - 1) / rowsPerPage);
    }

    private void buildPatcherTab(int centerX, int footerY) {
        boolean busy = isPatchBusy();
        int topBtnY = computePatcherTopBtnY();
        int topBtnH = computeTabHeight();
        int totalW = computeRowWidth();
        int rowLeft = computeRowLeft(centerX);
        int gap = 5;
        int btnW = (totalW - gap * 3) / 4;
        int lastW = totalW - btnW * 3 - gap * 3;

        Button scanBtn = Button.builder(
                        Component.translatable("gui.arcanelight_bridge.button.scan"),
                        b -> rescanPacksAsync())
                .bounds(rowLeft, topBtnY, btnW, topBtnH)
                .build();
        scanBtn.active = !busy && !scanningPacks;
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
                            } else {
                                feedbackColor = 0xFFCC66;
                                feedbackLine = Component.translatable("gui.arcanelight_bridge.probe.need_world");
                            }
                        })
                .bounds(rowLeft + (btnW + gap), topBtnY, btnW, topBtnH)
                .build();
        probeBtn.active = !busy;
        this.addRenderableWidget(probeBtn);

        Button pocBtn = Button.builder(
                        Component.translatable("gui.arcanelight_bridge.button.poc"),
                        b -> handleGeneratePocAsync())
                .bounds(rowLeft + (btnW + gap) * 2, topBtnY, btnW, topBtnH)
                .build();
        pocBtn.active = !busy;
        this.addRenderableWidget(pocBtn);

        Button reloadBtn = Button.builder(
                        Component.translatable("gui.arcanelight_bridge.button.reload"),
                        b -> ArcaneLightClientRuntime.requestManualReloadWithLoadingScreen(this))
                .bounds(rowLeft + (btnW + gap) * 3, topBtnY, lastW, topBtnH)
                .build();
        reloadBtn.active = !busy;
        this.addRenderableWidget(reloadBtn);

        int rowY = computePatcherListTopY();
        int rowStep = computePatcherRowStep();
        int patchBtnW = computePatchBtnWidth(totalW);
        int btnX = rowLeft + totalW - patchBtnW;
        int rowsPerPage = computeRowsPerPage(footerY);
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
                    .bounds(btnX, rowY + row * rowStep, patchBtnW, 20)
                    .build();
            patchBtn.active = !busy;
            this.addRenderableWidget(patchBtn);
        }

        if (totalPages > 1) {
            boolean inline = isPatcherNavInline(footerY);
            int navY = inline ? footerY : (rowY + (rowsPerPage - 1) * rowStep + 20 + 2);
            int navBtnW = inline ? computeInlineNavBtnWidth() : 72;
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
            prevBtn.active = !busy && currentPage > 0;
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
            nextBtn.active = !busy && (currentPage + 1 < totalPages);
            this.addRenderableWidget(nextBtn);
        }
    }

    private List<SettingRow> buildSettingsRows() {
        return List.of(
                new SettingRow(
                        (x, y, w, h) -> Button.builder(
                                        toggleLabel("gui.arcanelight_bridge.opt.enabled", ArcaneLightConfig.isEnabled()),
                                        b -> {
                                            ArcaneLightConfig.setEnabled(!ArcaneLightConfig.isEnabled());
                                            ArcaneLightConfig.saveSafely();
                                            b.setMessage(toggleLabel("gui.arcanelight_bridge.opt.enabled", ArcaneLightConfig.isEnabled()));
                                        })
                                .bounds(x, y, w, h).build(),
                        (x, y, w, h) -> new PercentSlider(
                                x, y, w, h, "gui.arcanelight_bridge.opt.global_strength",
                                0.0, 2.0, ArcaneLightConfig.getGlobalStrength(),
                                v -> { ArcaneLightConfig.setGlobalStrength(v); markConfigDirty(); },
                                this::flushConfigIfDirty
                        )
                ),
                new SettingRow(
                        (x, y, w, h) -> new IntBudgetSlider(
                                x, y, w, h, "gui.arcanelight_bridge.opt.max_points",
                                0, LightBufferLayout.MAX_POINT_LIGHTS_ABI, ArcaneLightConfig.getMaxActivePoints(),
                                v -> { ArcaneLightConfig.setMaxActivePoints(v); markConfigDirty(); },
                                this::flushConfigIfDirty
                        ),
                        (x, y, w, h) -> new PercentSlider(
                                x, y, w, h, "gui.arcanelight_bridge.opt.volumetric_scale",
                                0.0, 2.0, ArcaneLightConfig.getVolumetricScale(),
                                v -> { ArcaneLightConfig.setVolumetricScale(v); markConfigDirty(); },
                                this::flushConfigIfDirty
                        )
                ),
                new SettingRow(
                        (x, y, w, h) -> new IntBudgetSlider(
                                x, y, w, h, "gui.arcanelight_bridge.opt.max_capsules",
                                0, LightBufferLayout.MAX_CAPSULE_LIGHTS_ABI, ArcaneLightConfig.getMaxActiveCapsules(),
                                v -> { ArcaneLightConfig.setMaxActiveCapsules(v); markConfigDirty(); },
                                this::flushConfigIfDirty
                        ),
                        (x, y, w, h) -> new PercentSlider(
                                x, y, w, h, "gui.arcanelight_bridge.opt.specular_scale",
                                0.0, 2.0, ArcaneLightConfig.getSpecularScale(),
                                v -> { ArcaneLightConfig.setSpecularScale(v); markConfigDirty(); },
                                this::flushConfigIfDirty
                        )
                ),
                new SettingRow(
                        (x, y, w, h) -> new IntBudgetSlider(
                                x, y, w, h, "gui.arcanelight_bridge.opt.max_spots",
                                0, LightBufferLayout.MAX_SPOT_LIGHTS_ABI, ArcaneLightConfig.getMaxActiveSpots(),
                                v -> { ArcaneLightConfig.setMaxActiveSpots(v); markConfigDirty(); },
                                this::flushConfigIfDirty
                        ),
                        (x, y, w, h) -> new IntBudgetSlider(
                                x, y, w, h, "gui.arcanelight_bridge.opt.max_areas",
                                0, LightBufferLayout.MAX_AREA_LIGHTS_ABI, ArcaneLightConfig.getMaxActiveAreas(),
                                v -> { ArcaneLightConfig.setMaxActiveAreas(v); markConfigDirty(); },
                                this::flushConfigIfDirty
                        )
                ),
                new SettingRow(
                        (x, y, w, h) -> new IntBudgetSlider(
                                x, y, w, h, "gui.arcanelight_bridge.opt.max_shadows",
                                0, 16, ArcaneLightConfig.getMaxShadowLights(),
                                v -> { ArcaneLightConfig.setMaxShadowLights(v); markConfigDirty(); },
                                this::flushConfigIfDirty
                        ),
                        (x, y, w, h) -> Button.builder(
                                        Component.translatable("gui.arcanelight_bridge.opt.texture_syntax", ArcaneLightConfig.getTextureSyntax().name()),
                                        b -> {
                                            AnchorPatchEngine.TextureSyntax next =
                                                    ArcaneLightConfig.getTextureSyntax() == AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE
                                                            ? AnchorPatchEngine.TextureSyntax.TEXTURE_STAGE
                                                            : AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE;
                                            ArcaneLightConfig.setTextureSyntax(next);
                                            ArcaneLightConfig.saveSafely();
                                            b.setMessage(Component.translatable("gui.arcanelight_bridge.opt.texture_syntax", next.name()));
                                        })
                                .bounds(x, y, w, h).build()
                ),
                new SettingRow(
                        (x, y, w, h) -> new IntBudgetSlider(
                                x, y, w, h, "gui.arcanelight_bridge.opt.shadow_steps",
                                0, 16, ArcaneLightConfig.getShadowSteps(),
                                v -> { ArcaneLightConfig.setShadowSteps(v); markConfigDirty(); },
                                this::flushConfigIfDirty
                        ),
                        (x, y, w, h) -> Button.builder(
                                        toggleLabel("gui.arcanelight_bridge.opt.terrain_handoff", ArcaneLightConfig.isAutoHandoffTerrain()),
                                        b -> {
                                            ArcaneLightConfig.setAutoHandoffTerrain(!ArcaneLightConfig.isAutoHandoffTerrain());
                                            ArcaneLightConfig.saveSafely();
                                            b.setMessage(toggleLabel("gui.arcanelight_bridge.opt.terrain_handoff", ArcaneLightConfig.isAutoHandoffTerrain()));
                                        })
                                .bounds(x, y, w, h).build()
                ),
                new SettingRow(
                        (x, y, w, h) -> new IntBudgetSlider(
                                x, y, w, h, "gui.arcanelight_bridge.opt.max_volumetric",
                                0, 16, ArcaneLightConfig.getMaxVolumetricLights(),
                                v -> { ArcaneLightConfig.setMaxVolumetricLights(v); markConfigDirty(); },
                                this::flushConfigIfDirty
                        ),
                        (x, y, w, h) -> Button.builder(
                                        toggleLabel("gui.arcanelight_bridge.opt.volumetric_handoff", ArcaneLightConfig.isAutoHandoffVolumetric()),
                                        b -> {
                                            ArcaneLightConfig.setAutoHandoffVolumetric(!ArcaneLightConfig.isAutoHandoffVolumetric());
                                            ArcaneLightConfig.saveSafely();
                                            b.setMessage(toggleLabel("gui.arcanelight_bridge.opt.volumetric_handoff", ArcaneLightConfig.isAutoHandoffVolumetric()));
                                        })
                                .bounds(x, y, w, h).build()
                ),
                new SettingRow(
                        (x, y, w, h) -> Button.builder(
                                        toggleLabel("gui.arcanelight_bridge.opt.soft_voxel_shadows", ArcaneLightConfig.isSoftVoxelShadowsEnabled()),
                                        b -> {
                                            ArcaneLightConfig.setSoftVoxelShadowsEnabled(!ArcaneLightConfig.isSoftVoxelShadowsEnabled());
                                            ArcaneLightConfig.saveSafely();
                                            b.setMessage(toggleLabel("gui.arcanelight_bridge.opt.soft_voxel_shadows", ArcaneLightConfig.isSoftVoxelShadowsEnabled()));
                                        })
                                .bounds(x, y, w, h).build(),
                        (x, y, w, h) -> Button.builder(
                                        toggleLabel("gui.arcanelight_bridge.opt.macro_voxel_skip", ArcaneLightConfig.isMacroVoxelSkipEnabled()),
                                        b -> {
                                            ArcaneLightConfig.setMacroVoxelSkipEnabled(!ArcaneLightConfig.isMacroVoxelSkipEnabled());
                                            ArcaneLightConfig.saveSafely();
                                            b.setMessage(toggleLabel("gui.arcanelight_bridge.opt.macro_voxel_skip", ArcaneLightConfig.isMacroVoxelSkipEnabled()));
                                        })
                                .bounds(x, y, w, h).build()
                ),
                new SettingRow(
                        (x, y, w, h) -> Button.builder(
                                        toggleLabel("gui.arcanelight_bridge.opt.auto_patch", ArcaneLightConfig.isAutoPatchAndSwitchEnabled()),
                                        b -> {
                                            ArcaneLightConfig.setAutoPatchAndSwitchEnabled(!ArcaneLightConfig.isAutoPatchAndSwitchEnabled());
                                            ArcaneLightConfig.saveSafely();
                                            b.setMessage(toggleLabel("gui.arcanelight_bridge.opt.auto_patch", ArcaneLightConfig.isAutoPatchAndSwitchEnabled()));
                                        })
                                .bounds(x, y, w, h).build(),
                        (x, y, w, h) -> Button.builder(
                                        toggleLabel("gui.arcanelight_bridge.opt.auto_banner", ArcaneLightConfig.isAutoStatusBannerEnabled()),
                                        b -> {
                                            ArcaneLightConfig.setAutoStatusBannerEnabled(!ArcaneLightConfig.isAutoStatusBannerEnabled());
                                            ArcaneLightConfig.saveSafely();
                                            b.setMessage(toggleLabel("gui.arcanelight_bridge.opt.auto_banner", ArcaneLightConfig.isAutoStatusBannerEnabled()));
                                        })
                                .bounds(x, y, w, h).build()
                ),
                new SettingRow(
                        (x, y, w, h) -> Button.builder(
                                        toggleLabel("gui.arcanelight_bridge.opt.auto_test_probe", ArcaneLightConfig.isAutoTestProbeOnFirstPatchEnabled()),
                                        b -> {
                                            ArcaneLightConfig.setAutoTestProbeOnFirstPatchEnabled(!ArcaneLightConfig.isAutoTestProbeOnFirstPatchEnabled());
                                            ArcaneLightConfig.saveSafely();
                                            b.setMessage(toggleLabel("gui.arcanelight_bridge.opt.auto_test_probe", ArcaneLightConfig.isAutoTestProbeOnFirstPatchEnabled()));
                                        })
                                .bounds(x, y, w, h).build(),
                        (x, y, w, h) -> Button.builder(
                                        toggleLabel("gui.arcanelight_bridge.opt.xz_reflection_culling", ArcaneLightConfig.isXzReflectionCullingEnabled()),
                                        b -> {
                                            ArcaneLightConfig.setXzReflectionCullingEnabled(!ArcaneLightConfig.isXzReflectionCullingEnabled());
                                            ArcaneLightConfig.saveSafely();
                                            b.setMessage(toggleLabel("gui.arcanelight_bridge.opt.xz_reflection_culling", ArcaneLightConfig.isXzReflectionCullingEnabled()));
                                        })
                                .bounds(x, y, w, h).build()
                )
        );
    }

    private int computeSettingsStep() {
        return (this.height >= 280) ? 22 : 20;
    }

    private int computeSettingsBtnHeight() {
        return (this.height >= 280) ? 19 : 18;
    }

    private int computeSettingsRowsPerPage(int totalRows, int footerY) {
        int y0 = computeSettingsTopY();
        int step = computeSettingsStep();
        int btnH = computeSettingsBtnHeight();
        int feedbackY = computeFeedbackY(footerY);
        int availH = Math.max(btnH, (feedbackY - 3) - y0);
        int unpagedMax = Math.max(1, (availH + (step - btnH)) / step);
        if (totalRows <= unpagedMax) {
            return totalRows;
        }
        if (availH >= btnH + 2 + 20) {
            int availForRows = availH - 22;
            return Math.max(1, (availForRows + (step - btnH)) / step);
        }
        return unpagedMax;
    }

    private boolean isSettingsNavInline(int footerY) {
        int totalRows = cachedSettingsRowCount;
        int rowsPerPage = computeSettingsRowsPerPage(totalRows, footerY);
        int totalPages = computeSettingsTotalPages(totalRows, rowsPerPage);
        if (totalPages <= 1) {
            return false;
        }
        int y0 = computeSettingsTopY();
        int step = computeSettingsStep();
        int btnH = computeSettingsBtnHeight();
        int feedbackY = computeFeedbackY(footerY);
        int navY = y0 + (rowsPerPage - 1) * step + btnH + 2;
        return (navY + 20) > (feedbackY - 3);
    }

    private int computeSettingsTotalPages(int totalRows, int rowsPerPage) {
        if (totalRows <= 0) return 1;
        return Math.max(1, (totalRows + rowsPerPage - 1) / rowsPerPage);
    }

    private void buildSettingsTab(int centerX, int footerY) {
        List<SettingRow> rows = buildSettingsRows();
        cachedSettingsRowCount = rows.size();
        int colW = computeSettingsColWidth();
        int leftX = centerX - colW - 5;
        int rightX = centerX + 5;
        int y0 = computeSettingsTopY();
        int step = computeSettingsStep();
        int btnH = computeSettingsBtnHeight();

        int rowsPerPage = computeSettingsRowsPerPage(rows.size(), footerY);
        int totalPages = computeSettingsTotalPages(rows.size(), rowsPerPage);
        settingsPage = Mth.clamp(settingsPage, 0, totalPages - 1);

        int startIdx = settingsPage * rowsPerPage;
        int endIdx = Math.min(rows.size(), startIdx + rowsPerPage);
        for (int i = startIdx; i < endIdx; i++) {
            int rowIdx = i - startIdx;
            int y = y0 + rowIdx * step;
            SettingRow row = rows.get(i);
            if (row.left() != null) {
                this.addRenderableWidget(row.left().create(leftX, y, colW, btnH));
            }
            if (row.right() != null) {
                this.addRenderableWidget(row.right().create(rightX, y, colW, btnH));
            }
        }

        if (totalPages > 1) {
            boolean inline = isSettingsNavInline(footerY);
            int navY = inline ? footerY : (y0 + (rowsPerPage - 1) * step + btnH + 2);
            int navBtnW = inline ? computeInlineNavBtnWidth() : 72;
            Button prevBtn = Button.builder(
                            Component.translatable("gui.arcanelight_bridge.button.prev"),
                            b -> {
                                if (settingsPage > 0) {
                                    flushConfigIfDirty();
                                    settingsPage--;
                                    rebuildWidgetsForTab();
                                }
                            })
                    .bounds(leftX, navY, navBtnW, 20)
                    .build();
            prevBtn.active = settingsPage > 0;
            this.addRenderableWidget(prevBtn);

            Button nextBtn = Button.builder(
                            Component.translatable("gui.arcanelight_bridge.button.next"),
                            b -> {
                                if (settingsPage + 1 < totalPages) {
                                    flushConfigIfDirty();
                                    settingsPage++;
                                    rebuildWidgetsForTab();
                                }
                            })
                    .bounds(rightX + colW - navBtnW, navY, navBtnW, 20)
                    .build();
            nextBtn.active = settingsPage + 1 < totalPages;
            this.addRenderableWidget(nextBtn);
        }
    }

    private void handlePatchPackAsync(ShaderPackDetector.DetectedPack pack) {
        if (AnchorPatchEngine.isPatchInProgress() || !MANUAL_OP_IN_PROGRESS.compareAndSet(false, true)) {
            return;
        }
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
            if (mc == null) {
                MANUAL_OP_IN_PROGRESS.set(false);
                return;
            }
            mc.execute(() -> {
                MANUAL_OP_IN_PROGRESS.set(false);
                boolean succeeded = false;
                if (err != null) {
                    Throwable cause = err.getCause() != null ? err.getCause() : err;
                    System.err.println("[ArcaneLightBridge] Async patch error: " + cause.getMessage());
                    feedbackColor = 0xFF5555;
                    feedbackLine = Component.translatable("gui.arcanelight_bridge.result.failed", String.valueOf(cause.getMessage()));
                } else if (report != null && report.success()) {
                    succeeded = true;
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
                } else {
                    String errMsg = report != null ? report.summaryError() : "Unknown error";
                    System.err.println("[ArcaneLightBridge] Failed patching '" + pack.displayName() + "': " + errMsg);
                    feedbackColor = 0xFF5555;
                    feedbackLine = Component.translatable("gui.arcanelight_bridge.result.failed", errMsg);
                }
                if (this.minecraft != null && this.minecraft.screen == this) {
                    if (succeeded) {
                        rescanPacksAsync();
                    } else {
                        rebuildWidgetsForTab();
                    }
                }
            });
        });
    }

    private void handleGeneratePocAsync() {
        if (AnchorPatchEngine.isPatchInProgress() || !MANUAL_OP_IN_PROGRESS.compareAndSet(false, true)) {
            return;
        }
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
            if (mc == null) {
                MANUAL_OP_IN_PROGRESS.set(false);
                return;
            }
            mc.execute(() -> {
                MANUAL_OP_IN_PROGRESS.set(false);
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
                if (this.minecraft != null && this.minecraft.screen == this) {
                    rebuildWidgetsForTab();
                }
            });
        });
    }

    private static Component toggleLabel(String key, boolean enabled) {
        return Component.translatable(key,
                Component.translatable(enabled ? "gui.arcanelight_bridge.on" : "gui.arcanelight_bridge.off"));
    }

    private boolean matchesStudioKeybind(int keyCode, int scanCode) {
        Minecraft mc = this.minecraft != null ? this.minecraft : Minecraft.getInstance();
        if (mc != null && mc.options != null && mc.options.keyMappings != null) {
            for (KeyMapping mapping : mc.options.keyMappings) {
                if (mapping != null && STUDIO_KEYBIND_NAME.equals(mapping.getName())) {
                    return !mapping.isUnbound() && mapping.matches(keyCode, scanCode);
                }
            }
        }
        return keyCode == InputConstants.KEY_RBRACKET;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (matchesStudioKeybind(keyCode, scanCode)) {
            onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    /**
     * Cross-loader background hook: overrides MC 1.21.1 {@code Screen.renderBackground(GuiGraphics, int, int, float)}
     * as a no-op so {@code super.render(...)} does not blur or overwrite our custom translucent backdrop, while
     * compiling cleanly on MC 1.20.1 Forge (where {@code Screen} only has the 1-arg overload).
     */
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // Backdrop is rendered cleanly once in render() before super.render() on both MC 1.20.1 and 1.21.1.
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int bgColor = (this.minecraft == null || this.minecraft.level == null) ? 0xFF0D111A : 0xBB0D111A;
        graphics.fill(0, 0, this.width, this.height, bgColor);
        super.render(graphics, mouseX, mouseY, partialTick);

        int titleY = isCompactHeight() ? 5 : 10;
        graphics.drawCenteredString(this.font, this.title, this.width / 2, titleY, 0x7CE8FF);

        int footerY = computeFooterY();
        if (activeTab == 0) {
            renderStatusBanner(graphics);
            renderDetectedPacksList(graphics, footerY);
        } else {
            renderSettingsPageIndicator(graphics, footerY);
        }

        if (!feedbackLine.getString().isEmpty()) {
            String trimmedFb = ellipsize(feedbackLine.getString(), Math.max(120, this.width - 24));
            graphics.drawCenteredString(this.font, trimmedFb, this.width / 2, computeFeedbackY(footerY), feedbackColor);
        } else if (activeTab == 0 && !isPatcherNavInline(footerY)) {
            String tip = ellipsize(
                    Component.translatable("gui.arcanelight_bridge.tip.direct_select").getString(),
                    Math.max(120, this.width - 24)
            );
            graphics.drawCenteredString(this.font, tip, this.width / 2, computeFeedbackY(footerY), 0x88AACC);
        }
    }

    private void renderSettingsPageIndicator(GuiGraphics graphics, int footerY) {
        int totalRows = cachedSettingsRowCount;
        int rowsPerPage = computeSettingsRowsPerPage(totalRows, footerY);
        int totalPages = computeSettingsTotalPages(totalRows, rowsPerPage);
        if (totalPages > 1) {
            int page = Mth.clamp(settingsPage, 0, totalPages - 1);
            boolean inline = isSettingsNavInline(footerY);
            if (inline) {
                if (feedbackLine.getString().isEmpty()) {
                    graphics.drawCenteredString(
                            this.font,
                            Component.translatable("gui.arcanelight_bridge.page_info", page + 1, totalPages),
                            this.width / 2, computeFeedbackY(footerY), 0x99BBDD
                    );
                }
            } else {
                int navY = computeSettingsTopY() + (rowsPerPage - 1) * computeSettingsStep() + computeSettingsBtnHeight() + 8;
                graphics.drawCenteredString(
                        this.font,
                        Component.translatable("gui.arcanelight_bridge.page_info", page + 1, totalPages),
                        this.width / 2, navY, 0x99BBDD
                );
            }
        }
    }

    private void renderStatusBanner(GuiGraphics graphics) {
        int centerX = this.width / 2;
        boolean compact = isCompactHeight();
        int line1Y = compact ? 37 : 49;
        int line2Y = compact ? 47 : 61;
        int line3Y = compact ? 57 : 72;
        int line4Y = compact ? 67 : 82;

        String activeName;
        if (IrisOculusBridge.isShaderPackInUse()) {
            activeName = IrisOculusBridge.getActiveShaderPackName();
        } else if (IrisOculusBridge.areShadersEnabledInConfig()) {
            activeName = IrisOculusBridge.getConfiguredShaderPackName();
        } else {
            activeName = "";
        }
        if (activeName == null || activeName.isBlank()) {
            activeName = Component.translatable("gui.arcanelight_bridge.status.vanilla").getString();
        }

        int maxBannerW = Math.max(120, this.width - 24);
        graphics.drawCenteredString(
                this.font,
                ellipsize(Component.translatable("gui.arcanelight_bridge.status.active_pack", activeName).getString(), maxBannerW),
                centerX, line1Y, 0xDDEEFF
        );

        ActivePackDetector det = ArcaneLightClientRuntime.getPackDetector();
        PatchManifest m = det != null ? det.getActiveManifest() : null;
        if (ArcaneLightClientRuntime.isBridgeRunning() && m != null) {
            LightBufferLayout.PackResult res = ArcaneLightClientRuntime.getLastPackResult();
            String bridgeOnStr = Component.translatable(
                    "gui.arcanelight_bridge.status.bridge_on",
                    m.packFamily, m.uploadStage,
                    res.packedPointCount(), res.packedCapsuleCount(),
                    res.packedSpotCount(), res.packedAreaCount()
            ).getString();
            graphics.drawCenteredString(
                    this.font,
                    ellipsize(bridgeOnStr, maxBannerW),
                    centerX, line2Y, 0x55FF88
            );
        } else {
            graphics.drawCenteredString(
                    this.font,
                    ellipsize(Component.translatable("gui.arcanelight_bridge.status.bridge_off").getString(), maxBannerW),
                    centerX, line2Y, 0xFFCC66
            );
        }

        String tStr = Component.translatable(
                ArcaneLightClientRuntime.isNativeTerrainLightingActive()
                        ? "gui.arcanelight_bridge.on"
                        : "gui.arcanelight_bridge.off"
        ).getString();
        String vStr = Component.translatable(
                ArcaneLightClientRuntime.isNativeVolumetricScatterActive()
                        ? "gui.arcanelight_bridge.on"
                        : "gui.arcanelight_bridge.off"
        ).getString();
        String handoffStr = Component.translatable("gui.arcanelight_bridge.status.handoff",
                tStr, vStr, ArcaneLightClientRuntime.getBackendName()).getString();
        graphics.drawCenteredString(
                this.font,
                ellipsize(handoffStr, maxBannerW),
                centerX, line3Y, 0x99BBDD
        );

        BridgeSelfCheck.Report sc = ArcaneLightClientRuntime.getLastSelfCheck();
        if (sc != null && sc.pipelineHealthy() && !"poc_diagnostic".equals(sc.packFamily())) {
            String subsysStr = Component.translatable(
                    "gui.arcanelight_bridge.status.subsystems",
                    sc.magicLightOk() ? "✓" : "✗",
                    sc.voxelShadowOk() ? "✓" : "✗",
                    sc.waterReflectionOk() ? "✓" : "✗",
                    sc.volumetricFogOk() ? "✓" : "✗"
            ).getString();
            graphics.drawCenteredString(
                    this.font,
                    ellipsize(subsysStr, maxBannerW),
                    centerX, line4Y, sc.allFourVisualSystemsOk() ? 0x66FFAA : 0xFFDD66
            );
        }
    }

    private void renderDetectedPacksList(GuiGraphics graphics, int footerY) {
        int centerX = this.width / 2;
        int rowLeft = computeRowLeft(centerX);
        int totalW = computeRowWidth();
        int patchBtnW = computePatchBtnWidth(totalW);
        int boxRight = rowLeft + totalW - patchBtnW - 6;
        int rowY = computePatcherListTopY();
        int rowStep = computePatcherRowStep();

        if (detectedPacks.isEmpty()) {
            String emptyKey = scanningPacks
                    ? "gui.arcanelight_bridge.status.scanning"
                    : "gui.arcanelight_bridge.no_packs";
            graphics.drawCenteredString(
                    this.font,
                    ellipsize(Component.translatable(emptyKey).getString(), Math.max(120, totalW)),
                    centerX, rowY + 6, scanningPacks ? 0x99BBDD : 0xAAAAAA
            );
            return;
        }

        int rowsPerPage = computeRowsPerPage(footerY);
        int totalPages = computeTotalPages(rowsPerPage);
        int page = Mth.clamp(currentPage, 0, totalPages - 1);
        int startIdx = page * rowsPerPage;
        int endIdx = Math.min(detectedPacks.size(), startIdx + rowsPerPage);

        for (int i = startIdx; i < endIdx; i++) {
            int row = i - startIdx;
            ShaderPackDetector.DetectedPack pack = detectedPacks.get(i);
            int y = rowY + row * rowStep;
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
            int badgeX = boxRight - innerPad - badgeW;
            int maxNameW = Math.max(0, (boxRight - rowLeft) - innerPad * 2 - tagW - badgeW - 6);

            if (rowLeft + innerPad + tagW <= badgeX - 2) {
                graphics.drawString(this.font, tag, rowLeft + innerPad, y + 6, tagColor);
            }
            if (maxNameW > 8) {
                String clippedName = ellipsize(pack.displayName(), maxNameW);
                graphics.drawString(this.font, clippedName, rowLeft + innerPad + tagW, y + 6, pack.alreadyPatched() ? 0xCCFFDD : 0xFFFFFF);
            }
            graphics.drawString(this.font, badge, badgeX, y + 6, badgeColor);
        }

        if (totalPages > 1) {
            boolean inline = isPatcherNavInline(footerY);
            if (inline) {
                if (feedbackLine.getString().isEmpty()) {
                    graphics.drawCenteredString(
                            this.font,
                            Component.translatable("gui.arcanelight_bridge.page_info", page + 1, totalPages),
                            centerX, computeFeedbackY(footerY), 0x99BBDD
                    );
                }
            } else {
                int navY = rowY + (rowsPerPage - 1) * rowStep + 20 + 8;
                graphics.drawCenteredString(
                        this.font,
                        Component.translatable("gui.arcanelight_bridge.page_info", page + 1, totalPages),
                        centerX, navY, 0x99BBDD
                );
            }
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
        if (maxWidth <= dotsW) return this.font.plainSubstrByWidth(text, maxWidth);
        return this.font.plainSubstrByWidth(text, maxWidth - dotsW) + "...";
    }

    @Override
    public void removed() {
        flushConfigIfDirty();
        super.removed();
    }

    @Override
    public void onClose() {
        flushConfigIfDirty();
        Minecraft.getInstance().setScreen(this.parent);
    }

    private static final class IntBudgetSlider extends AbstractSliderButton {
        private final String langKey;
        private final int min;
        private final int max;
        private final IntConsumer onChanged;
        private final Runnable onReleaseSave;

        IntBudgetSlider(
                int x, int y, int w, int h, String langKey, int min, int max, int initial,
                IntConsumer onChanged, Runnable onReleaseSave
        ) {
            super(x, y, w, h, Component.empty(), (max > min) ? (double) (initial - min) / (max - min) : 0.0);
            this.langKey = langKey;
            this.min = min;
            this.max = max;
            this.onChanged = onChanged;
            this.onReleaseSave = onReleaseSave;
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

        @Override
        public void onRelease(double mouseX, double mouseY) {
            super.onRelease(mouseX, mouseY);
            if (onReleaseSave != null) {
                onReleaseSave.run();
            }
        }
    }

    private static final class PercentSlider extends AbstractSliderButton {
        private final String langKey;
        private final double min;
        private final double max;
        private final DoubleConsumer onChanged;
        private final Runnable onReleaseSave;

        PercentSlider(
                int x, int y, int w, int h, String langKey, double min, double max, double initial,
                DoubleConsumer onChanged, Runnable onReleaseSave
        ) {
            super(x, y, w, h, Component.empty(), (max > min) ? (initial - min) / (max - min) : 0.0);
            this.langKey = langKey;
            this.min = min;
            this.max = max;
            this.onChanged = onChanged;
            this.onReleaseSave = onReleaseSave;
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

        @Override
        public void onRelease(double mouseX, double mouseY) {
            super.onRelease(mouseX, mouseY);
            if (onReleaseSave != null) {
                onReleaseSave.run();
            }
        }
    }
}
