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
    private List<ShaderPackDetector.DetectedPack> detectedPacks = Collections.emptyList();
    private Component feedbackLine = Component.empty();
    private int feedbackColor = 0x55FF88;
    private boolean scannedOnce = false;
    private boolean scanningPacks = false;
    private int scanGeneration = 0;
    private boolean configDirty = false;
    private boolean lastObservedBusy = false;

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
        if (busyNow != lastObservedBusy) {
            lastObservedBusy = busyNow;
            rebuildWidgetsForTab();
        }
    }

    private boolean isPatchBusy() {
        return MANUAL_OP_IN_PROGRESS.get() || AnchorPatchEngine.isPatchInProgress();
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

    private int computeFooterY() {
        return Math.max(168, this.height - 26);
    }

    private int computeFeedbackY(int footerY) {
        return footerY - 14;
    }

    private void rebuildWidgetsForTab() {
        this.clearWidgets();
        this.lastObservedBusy = isPatchBusy();

        int centerX = this.width / 2;
        int tabY = 24;
        int tabW = Math.min(148, Math.max(110, (this.width - 40) / 2));

        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.arcanelight_bridge.tab.patcher"),
                        b -> {
                            flushConfigIfDirty();
                            activeTab = 0;
                            rebuildWidgetsForTab();
                        })
                .bounds(centerX - tabW - 4, tabY, tabW, 20)
                .build());

        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.arcanelight_bridge.tab.settings"),
                        b -> {
                            activeTab = 1;
                            rebuildWidgetsForTab();
                        })
                .bounds(centerX + 4, tabY, tabW, 20)
                .build());

        int footerY = computeFooterY();
        if (activeTab == 0) {
            buildPatcherTab(centerX, footerY);
        } else {
            buildSettingsTab(centerX, footerY);
        }

        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.arcanelight_bridge.button.done"),
                        b -> onClose())
                .bounds(centerX - 75, footerY, 150, 20)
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
        int feedbackY = computeFeedbackY(footerY);
        int listAvailH = Math.max(24, (feedbackY - 4) - 120);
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

    private void buildPatcherTab(int centerX, int footerY) {
        boolean busy = isPatchBusy();
        int topBtnY = 92;
        int totalW = computeRowWidth();
        int rowLeft = computeRowLeft(centerX);
        int gap = 5;
        int btnW = (totalW - gap * 3) / 4;
        int lastW = totalW - btnW * 3 - gap * 3;

        Button scanBtn = Button.builder(
                        Component.translatable("gui.arcanelight_bridge.button.scan"),
                        b -> rescanPacksAsync())
                .bounds(rowLeft, topBtnY, btnW, 20)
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
                .bounds(rowLeft + (btnW + gap), topBtnY, btnW, 20)
                .build();
        probeBtn.active = !busy;
        this.addRenderableWidget(probeBtn);

        Button pocBtn = Button.builder(
                        Component.translatable("gui.arcanelight_bridge.button.poc"),
                        b -> handleGeneratePocAsync())
                .bounds(rowLeft + (btnW + gap) * 2, topBtnY, btnW, 20)
                .build();
        pocBtn.active = !busy;
        this.addRenderableWidget(pocBtn);

        Button reloadBtn = Button.builder(
                        Component.translatable("gui.arcanelight_bridge.button.reload"),
                        b -> {
                            ArcaneLightClientRuntime.invalidatePackCache();
                            IrisOculusBridge.reloadShaderPack();
                        })
                .bounds(rowLeft + (btnW + gap) * 3, topBtnY, lastW, 20)
                .build();
        reloadBtn.active = !busy;
        this.addRenderableWidget(reloadBtn);

        int rowY = 120;
        int patchBtnW = 86;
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
                    .bounds(btnX, rowY + row * 24, patchBtnW, 20)
                    .build();
            patchBtn.active = !busy;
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
                                            ArcaneLightConfig.ENABLED.set(!ArcaneLightConfig.isEnabled());
                                            ArcaneLightConfig.saveSafely();
                                            b.setMessage(toggleLabel("gui.arcanelight_bridge.opt.enabled", ArcaneLightConfig.isEnabled()));
                                        })
                                .bounds(x, y, w, h).build(),
                        (x, y, w, h) -> new PercentSlider(
                                x, y, w, h, "gui.arcanelight_bridge.opt.global_strength",
                                0.0, 2.0, ArcaneLightConfig.getGlobalStrength(),
                                v -> { ArcaneLightConfig.GLOBAL_STRENGTH.set(v); markConfigDirty(); },
                                this::flushConfigIfDirty
                        )
                ),
                new SettingRow(
                        (x, y, w, h) -> new IntBudgetSlider(
                                x, y, w, h, "gui.arcanelight_bridge.opt.max_points",
                                0, LightBufferLayout.MAX_POINT_LIGHTS_ABI, ArcaneLightConfig.getMaxActivePoints(),
                                v -> { ArcaneLightConfig.MAX_ACTIVE_POINTS.set(v); markConfigDirty(); },
                                this::flushConfigIfDirty
                        ),
                        (x, y, w, h) -> new PercentSlider(
                                x, y, w, h, "gui.arcanelight_bridge.opt.volumetric_scale",
                                0.0, 2.0, ArcaneLightConfig.getVolumetricScale(),
                                v -> { ArcaneLightConfig.VOLUMETRIC_SCALE.set(v); markConfigDirty(); },
                                this::flushConfigIfDirty
                        )
                ),
                new SettingRow(
                        (x, y, w, h) -> new IntBudgetSlider(
                                x, y, w, h, "gui.arcanelight_bridge.opt.max_capsules",
                                0, LightBufferLayout.MAX_CAPSULE_LIGHTS_ABI, ArcaneLightConfig.getMaxActiveCapsules(),
                                v -> { ArcaneLightConfig.MAX_ACTIVE_CAPSULES.set(v); markConfigDirty(); },
                                this::flushConfigIfDirty
                        ),
                        (x, y, w, h) -> new PercentSlider(
                                x, y, w, h, "gui.arcanelight_bridge.opt.specular_scale",
                                0.0, 2.0, ArcaneLightConfig.getSpecularScale(),
                                v -> { ArcaneLightConfig.SPECULAR_SCALE.set(v); markConfigDirty(); },
                                this::flushConfigIfDirty
                        )
                ),
                new SettingRow(
                        (x, y, w, h) -> new IntBudgetSlider(
                                x, y, w, h, "gui.arcanelight_bridge.opt.max_shadows",
                                0, 16, ArcaneLightConfig.getMaxShadowLights(),
                                v -> { ArcaneLightConfig.MAX_SHADOW_LIGHTS.set(v); markConfigDirty(); },
                                this::flushConfigIfDirty
                        ),
                        (x, y, w, h) -> Button.builder(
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
                                .bounds(x, y, w, h).build()
                ),
                new SettingRow(
                        (x, y, w, h) -> new IntBudgetSlider(
                                x, y, w, h, "gui.arcanelight_bridge.opt.shadow_steps",
                                0, 16, ArcaneLightConfig.getShadowSteps(),
                                v -> { ArcaneLightConfig.SHADOW_STEPS.set(v); markConfigDirty(); },
                                this::flushConfigIfDirty
                        ),
                        (x, y, w, h) -> Button.builder(
                                        toggleLabel("gui.arcanelight_bridge.opt.terrain_handoff", ArcaneLightConfig.isAutoHandoffTerrain()),
                                        b -> {
                                            ArcaneLightConfig.AUTO_HANDOFF_TERRAIN.set(!ArcaneLightConfig.isAutoHandoffTerrain());
                                            ArcaneLightConfig.saveSafely();
                                            b.setMessage(toggleLabel("gui.arcanelight_bridge.opt.terrain_handoff", ArcaneLightConfig.isAutoHandoffTerrain()));
                                        })
                                .bounds(x, y, w, h).build()
                ),
                new SettingRow(
                        (x, y, w, h) -> new IntBudgetSlider(
                                x, y, w, h, "gui.arcanelight_bridge.opt.max_volumetric",
                                0, 16, ArcaneLightConfig.getMaxVolumetricLights(),
                                v -> { ArcaneLightConfig.MAX_VOLUMETRIC_LIGHTS.set(v); markConfigDirty(); },
                                this::flushConfigIfDirty
                        ),
                        (x, y, w, h) -> Button.builder(
                                        toggleLabel("gui.arcanelight_bridge.opt.volumetric_handoff", ArcaneLightConfig.isAutoHandoffVolumetric()),
                                        b -> {
                                            ArcaneLightConfig.AUTO_HANDOFF_VOLUMETRIC.set(!ArcaneLightConfig.isAutoHandoffVolumetric());
                                            ArcaneLightConfig.saveSafely();
                                            b.setMessage(toggleLabel("gui.arcanelight_bridge.opt.volumetric_handoff", ArcaneLightConfig.isAutoHandoffVolumetric()));
                                        })
                                .bounds(x, y, w, h).build()
                ),
                new SettingRow(
                        (x, y, w, h) -> Button.builder(
                                        toggleLabel("gui.arcanelight_bridge.opt.soft_voxel_shadows", ArcaneLightConfig.isSoftVoxelShadowsEnabled()),
                                        b -> {
                                            ArcaneLightConfig.SOFT_VOXEL_SHADOWS.set(!ArcaneLightConfig.isSoftVoxelShadowsEnabled());
                                            ArcaneLightConfig.saveSafely();
                                            b.setMessage(toggleLabel("gui.arcanelight_bridge.opt.soft_voxel_shadows", ArcaneLightConfig.isSoftVoxelShadowsEnabled()));
                                        })
                                .bounds(x, y, w, h).build(),
                        (x, y, w, h) -> Button.builder(
                                        toggleLabel("gui.arcanelight_bridge.opt.macro_voxel_skip", ArcaneLightConfig.isMacroVoxelSkipEnabled()),
                                        b -> {
                                            ArcaneLightConfig.MACRO_VOXEL_SKIP.set(!ArcaneLightConfig.isMacroVoxelSkipEnabled());
                                            ArcaneLightConfig.saveSafely();
                                            b.setMessage(toggleLabel("gui.arcanelight_bridge.opt.macro_voxel_skip", ArcaneLightConfig.isMacroVoxelSkipEnabled()));
                                        })
                                .bounds(x, y, w, h).build()
                ),
                new SettingRow(
                        (x, y, w, h) -> Button.builder(
                                        toggleLabel("gui.arcanelight_bridge.opt.auto_patch", ArcaneLightConfig.isAutoPatchAndSwitchEnabled()),
                                        b -> {
                                            ArcaneLightConfig.AUTO_PATCH_AND_SWITCH.set(!ArcaneLightConfig.isAutoPatchAndSwitchEnabled());
                                            ArcaneLightConfig.saveSafely();
                                            b.setMessage(toggleLabel("gui.arcanelight_bridge.opt.auto_patch", ArcaneLightConfig.isAutoPatchAndSwitchEnabled()));
                                        })
                                .bounds(x, y, w, h).build(),
                        (x, y, w, h) -> Button.builder(
                                        toggleLabel("gui.arcanelight_bridge.opt.auto_banner", ArcaneLightConfig.isAutoStatusBannerEnabled()),
                                        b -> {
                                            ArcaneLightConfig.AUTO_STATUS_BANNER.set(!ArcaneLightConfig.isAutoStatusBannerEnabled());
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
                        null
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
        int y0 = 48;
        int step = computeSettingsStep();
        int feedbackY = computeFeedbackY(footerY);
        int availH = Math.max(step, (feedbackY - 4) - y0);
        int unpagedMax = Math.max(1, availH / step);
        if (totalRows <= unpagedMax) {
            return totalRows;
        }
        return Math.max(1, (availH - 22) / step);
    }

    private int computeSettingsTotalPages(int totalRows, int rowsPerPage) {
        if (totalRows <= 0) return 1;
        return Math.max(1, (totalRows + rowsPerPage - 1) / rowsPerPage);
    }

    private void buildSettingsTab(int centerX, int footerY) {
        List<SettingRow> rows = buildSettingsRows();
        int colW = Math.min(180, Math.max(136, (this.width - 36) / 2));
        int leftX = centerX - colW - 5;
        int rightX = centerX + 5;
        int y0 = 48;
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
            int navY = y0 + rowsPerPage * step + 2;
            int navBtnW = 72;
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

        graphics.drawCenteredString(this.font, this.title, this.width / 2, 10, 0x7CE8FF);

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
        }
    }

    private void renderSettingsPageIndicator(GuiGraphics graphics, int footerY) {
        int totalRows = 9;
        int rowsPerPage = computeSettingsRowsPerPage(totalRows, footerY);
        int totalPages = computeSettingsTotalPages(totalRows, rowsPerPage);
        if (totalPages > 1) {
            int page = Mth.clamp(settingsPage, 0, totalPages - 1);
            int navY = 48 + rowsPerPage * computeSettingsStep() + 8;
            graphics.drawCenteredString(
                    this.font,
                    Component.translatable("gui.arcanelight_bridge.page_info", page + 1, totalPages),
                    this.width / 2, navY, 0x99BBDD
            );
        }
    }

    private void renderStatusBanner(GuiGraphics graphics) {
        int centerX = this.width / 2;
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

    private void renderDetectedPacksList(GuiGraphics graphics, int footerY) {
        int centerX = this.width / 2;
        int rowLeft = computeRowLeft(centerX);
        int totalW = computeRowWidth();
        int patchBtnW = 86;
        int boxRight = rowLeft + totalW - patchBtnW - 6;
        int rowY = 120;

        if (detectedPacks.isEmpty()) {
            String emptyKey = scanningPacks
                    ? "gui.arcanelight_bridge.status.scanning"
                    : "gui.arcanelight_bridge.no_packs";
            graphics.drawCenteredString(
                    this.font,
                    Component.translatable(emptyKey),
                    centerX, rowY + 8, scanningPacks ? 0x99BBDD : 0xAAAAAA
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
