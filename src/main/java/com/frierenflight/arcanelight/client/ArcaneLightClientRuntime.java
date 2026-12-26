// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.client;

import com.frierenflight.arcanelight.api.ArcaneLightApi;
import com.frierenflight.arcanelight.api.LightBufferLayout;
import com.frierenflight.arcanelight.api.LightStagingBuffer;
import com.frierenflight.arcanelight.backend.LightGpuBackend;
import com.frierenflight.arcanelight.client.backend.gl.GlLightBackend;
import com.frierenflight.arcanelight.client.gui.AlbShaderLoadingScreen;
import com.frierenflight.arcanelight.client.gui.PatcherScreen;
import com.frierenflight.arcanelight.compat.ActivePackDetector;
import com.frierenflight.arcanelight.compat.BridgeSelfCheck;
import com.frierenflight.arcanelight.compat.IrisOculusBridge;
import com.frierenflight.arcanelight.compat.ZoltraakLightAdapter;
import com.frierenflight.arcanelight.config.ArcaneLightConfig;
import com.frierenflight.arcanelight.patcher.AnchorPatchEngine;
import com.frierenflight.arcanelight.patcher.AutoPatchCoordinator;
import com.frierenflight.arcanelight.patcher.PatchManifest;
import com.frierenflight.arcanelight.platform.Services;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Central client runtime driving ABI v1.2 dual-stage GPU uploads ({@code AFTER_SKY} / {@code AFTER_BLOCK_ENTITIES}),
 * Zero-GC SoA light staging, Idle-Skip GL gating, Toroidal 8-Y-bit-packed {@code 64x64x64} Voxel Occlusion,
 * startup Iris rebind safety, and dual auto-handoff.
 */
public final class ArcaneLightClientRuntime {

    private static final LightGpuBackend BACKEND = new GlLightBackend();
    private static final VoxelOcclusionScanner VOXEL_SCANNER = new VoxelOcclusionScanner();
    private static final ByteBuffer REUSABLE_DIRECT_BUF = LightBufferLayout.allocateReusableDirectBuffer();
    private static final FloatBuffer REUSABLE_FLOAT_VIEW = REUSABLE_DIRECT_BUF.asFloatBuffer();
    private static final LightStagingBuffer STAGING = new LightStagingBuffer();
    private static final LightBufferLayout.FramePackContext FRAME_CTX = new LightBufferLayout.FramePackContext();
    private static final LiveSceneTestProbe TEST_PROBE = new LiveSceneTestProbe();

    private static ActivePackDetector packDetector;
    private static AutoPatchCoordinator autoPatchCoordinator;
    private static AlbShaderLoadingScreen activeLoadingScreen = null;
    private static boolean manualReloadPending = false;
    private static int manualReloadMinTicks = 0;
    private static int manualReloadMaxTicks = 0;
    private static boolean initialized = false;
    private static boolean lastUploadedEmpty = false;
    private static boolean warnedLegacyManifest = false;
    private static Boolean lastUploadedVoxelAbi13 = null;
    private static boolean wasConnectedToWorld = false;
    private static boolean pendingDisconnectNotify = false;
    private static int frameCounter = 0;
    private static volatile LightBufferLayout.PackResult lastPackResult = LightBufferLayout.PackResult.EMPTY;
    private static volatile BridgeSelfCheck.Report lastSelfCheck = BridgeSelfCheck.Report.INACTIVE;

    // Cached inputs for BridgeSelfCheck to avoid allocating a new Report 20x/sec when unchanged
    private static boolean selfCheckDirty = true;
    private static PatchManifest lastScManifest = null;
    private static String lastScPackName = "";
    private static int lastScPipeId = Integer.MIN_VALUE;
    private static boolean lastScHealthy = false;
    private static boolean lastScLightReady = false;
    private static boolean lastScVoxelReady = false;
    private static boolean lastScHalfFloat = false;
    private static float lastScStrength = -1.0f;
    private static int lastScShadowSteps = -1;
    private static float lastScSpecScale = -1.0f;
    private static float lastScVolScale = -1.0f;
    private static int lastScMaxVol = -1;
    private static boolean lastScMacroSkip = false;
    private static boolean lastScSoftShadows = false;
    private static boolean lastScXzGrid = false;
    private static int lastScPoints = -1;
    private static int lastScCapsules = -1;
    private static int lastScSpots = -1;
    private static int lastScAreas = -1;

    private ArcaneLightClientRuntime() {}

    public static void initClient() {
        if (initialized) {
            // Retry idempotent GL texture registration in case TextureManager was not yet ready earlier
            BACKEND.registerEarly();
            return;
        }
        initialized = true;
        ArcaneLightConfig.load();

        Path shaderpacksDir = getShaderpacksDirectory();
        packDetector = new ActivePackDetector(shaderpacksDir);
        autoPatchCoordinator = new AutoPatchCoordinator(shaderpacksDir, new AutoPatchCoordinator.Callbacks() {
            @Override
            public boolean selectAndReloadShaderPack(String packName) {
                BACKEND.registerEarly();
                boolean ok = IrisOculusBridge.selectAndReloadShaderPack(packName);
                if (ok) {
                    System.out.println("[ArcaneLightBridge] Switched Iris/Oculus active shader pack -> '" + packName + "'.");
                }
                return ok;
            }

            @Override
            public boolean reloadShaderPack() {
                BACKEND.registerEarly();
                return IrisOculusBridge.reloadShaderPack();
            }

            @Override
            public void invalidatePackCache() {
                ArcaneLightClientRuntime.invalidatePackCache();
            }

            @Override
            public void onAutoPatchStarted(String sourcePackName, String packFamily, boolean isUpgrade) {
                System.out.println("[ArcaneLightBridge] Auto-" + (isUpgrade ? "upgrading" : "patching")
                        + " '" + sourcePackName + "' (family=" + packFamily + ") to ABI " + LightBufferLayout.ABI_VERSION + "...");
                boolean overlayShown = showOrUpdateLoadingScreen(
                        AlbShaderLoadingScreen.Stage.PATCHING, sourcePackName, isUpgrade
                );
                if (!overlayShown) {
                    String key = isUpgrade
                            ? "gui.arcanelight_bridge.auto.upgrading"
                            : "gui.arcanelight_bridge.auto.patching";
                    sendPlayerNotice(Component.translatable(key, sourcePackName), true);
                }
            }

            @Override
            public void onPrepareShaderReload(String targetPackName, String packFamily, boolean isUpgrade, boolean freshPatch) {
                showOrUpdateLoadingScreen(AlbShaderLoadingScreen.Stage.COMPILING, targetPackName, isUpgrade);
            }

            @Override
            public boolean isReloadOverlayRendered() {
                Minecraft mc = Minecraft.getInstance();
                if (activeLoadingScreen == null || mc == null || mc.screen != activeLoadingScreen) {
                    return true;
                }
                return activeLoadingScreen.hasRenderedCurrentStage(2);
            }

            @Override
            public void onShaderReloadFinished(boolean succeeded) {
                dismissLoadingScreen();
            }

            @Override
            public void onAutoPatchFailed(String sourcePackName, String reason) {
                dismissLoadingScreen();
                System.err.println("[ArcaneLightBridge] Auto-patch failed for '" + sourcePackName + "': " + reason);
                sendPlayerNotice(Component.translatable("gui.arcanelight_bridge.auto.failed", sourcePackName, reason), false);
            }

            @Override
            public void onAutoRollback(String restoredPackName, String failedPatchedName) {
                System.err.println("[ArcaneLightBridge] Patched pack '" + failedPatchedName
                        + "' failed shader compile health check; auto-rolled back to '" + restoredPackName + "'.");
                sendPlayerNotice(Component.translatable("gui.arcanelight_bridge.auto.rollback", restoredPackName), false);
            }

            @Override
            public void onPackReadyForSelfCheck(String activePackName, PatchManifest manifest, boolean freshAutoPatched) {
                BridgeSelfCheck.Report report = runLiveSelfCheck();
                System.out.println("[ArcaneLightBridge] Live Self-Check (" + report.packFamily() + " ABI "
                        + report.abiVersion() + "): pipeline=" + report.pipelineHealthy()
                        + ", magic=" + report.magicLightOk()
                        + ", voxel=" + report.voxelShadowOk()
                        + " (macro=" + report.macroSkipActive() + ", soft=" + report.softShadowsActive() + ")"
                        + ", water=" + report.waterReflectionOk()
                        + " (xzGrid=" + report.xzGridActive() + ")"
                        + ", vol=" + report.volumetricFogOk()
                        + ", fp32=" + report.fullFloatPrecision());

                boolean isPocPack = (manifest != null && "poc_diagnostic".equals(manifest.packFamily))
                        || "poc_diagnostic".equals(report.packFamily());
                if (!isPocPack && ArcaneLightConfig.isAutoStatusBannerEnabled()) {
                    sendPlayerNotice(formatSelfCheckBanner(report), false);
                }
                if (!isPocPack && freshAutoPatched && report.pipelineHealthy() && ArcaneLightConfig.isAutoTestProbeOnFirstPatchEnabled()) {
                    triggerLiveTestProbe();
                }
            }
        });

        // 1. Register albLightTex & albVoxelTex into TextureManager
        BACKEND.registerEarly();

        // 1b. Register client-only zero-GC Virtual Test Scene Probe (0.00 ms when inactive)
        ArcaneLightApi.registerProvider(TEST_PROBE);

        // 2. Expose live status via public ArcaneLightApi
        ArcaneLightApi.bindStatusSource(new ArcaneLightApi.StatusSource() {
            @Override
            public boolean isTerrainLightingActive() {
                return isNativeTerrainLightingActive();
            }

            @Override
            public boolean isVolumetricScatterActive() {
                return isNativeVolumetricScatterActive();
            }

            @Override
            public LightBufferLayout.UploadStage getActiveUploadStage() {
                return getUploadStage();
            }

            @Override
            public boolean isAbiV20Active() {
                if (!isBridgeRunning() || packDetector == null) {
                    return false;
                }
                PatchManifest m = packDetector.getActiveManifest();
                return m != null && m.isAbiV20OrNewer();
            }
        });

        // 3. Soft-depend attach to Zoltraak: Cinematic Edition (zero split packages)
        boolean zolLoaded = Services.PLATFORM.isModLoaded("zoltraak_cinematic");
        if (zolLoaded) {
            try {
                ZoltraakLightAdapter.attach(
                        ArcaneLightClientRuntime::isNativeTerrainLightingActive,
                        ArcaneLightClientRuntime::isNativeVolumetricScatterActive
                );
            } catch (Throwable t) {
                System.err.println("[ArcaneLightBridge] Optional Zoltraak adapter skipped: " + t.getMessage());
            }
        }
        System.out.println("[ArcaneLightBridge] Client initialized (ABI=" + LightBufferLayout.ABI_VERSION
                + ", platform=" + Services.PLATFORM.getPlatformName()
                + ", backend=" + BACKEND.backendName()
                + ", zoltraakAttached=" + zolLoaded + ", shaderpacks=" + shaderpacksDir + ")");
    }

    public static Path getShaderpacksDirectory() {
        Path gameDir = Services.PLATFORM.getGameDirectory();
        return gameDir.resolve("shaderpacks");
    }

    public static Path getExternalRecipesDirectory() {
        Path gameDir = Services.PLATFORM.getGameDirectory();
        return gameDir.resolve("config").resolve("arcanelight_bridge").resolve("patches");
    }

    public static boolean isBridgeRunning() {
        if (!ArcaneLightConfig.isEnabled() || packDetector == null) {
            return false;
        }
        return IrisOculusBridge.isShaderPackInUse() && packDetector.isPatchedPackActive();
    }

    public static boolean isNativeTerrainLightingActive() {
        if (!isBridgeRunning() || !ArcaneLightConfig.isAutoHandoffTerrain() || !BACKEND.isReady()) {
            return false;
        }
        PatchManifest m = packDetector.getActiveManifest();
        if (m == null || !m.supportsTerrain || ArcaneLightConfig.getGlobalStrength() <= 0.01f) {
            return false;
        }
        boolean legacyUnrecorded = !m.isAbiV13OrNewer()
                && (m.appliedRuleIds == null || m.appliedRuleIds.isEmpty())
                && (m.patchedFiles == null || m.patchedFiles.isEmpty());
        return m.hookedTerrainPbr || legacyUnrecorded;
    }

    public static boolean isNativeVolumetricScatterActive() {
        if (!isBridgeRunning() || !ArcaneLightConfig.isAutoHandoffVolumetric() || !BACKEND.isReady()) {
            return false;
        }
        PatchManifest m = packDetector.getActiveManifest();
        if (m == null
                || !m.supportsVolumetric
                || ArcaneLightConfig.getGlobalStrength() <= 0.01f
                || ArcaneLightConfig.getVolumetricScale() <= 0.01f
                || ArcaneLightConfig.getMaxVolumetricLights() <= 0) {
            return false;
        }
        boolean legacyUnrecorded = !m.isAbiV13OrNewer()
                && (m.appliedRuleIds == null || m.appliedRuleIds.isEmpty())
                && (m.patchedFiles == null || m.patchedFiles.isEmpty());
        return m.hookedVolumetricFog || legacyUnrecorded;
    }

    public static LightBufferLayout.UploadStage getUploadStage() {
        return packDetector != null
                ? packDetector.getUploadStage()
                : LightBufferLayout.UploadStage.AFTER_BLOCK_ENTITIES;
    }

    public static ActivePackDetector getPackDetector() {
        return packDetector;
    }

    public static String getBackendName() {
        return BACKEND.backendName();
    }

    public static LightBufferLayout.PackResult getLastPackResult() {
        return lastPackResult;
    }

    public static BridgeSelfCheck.Report getLastSelfCheck() {
        return lastSelfCheck;
    }

    public static BridgeSelfCheck.Report runLiveSelfCheck() {
        PatchManifest m = packDetector != null ? packDetector.getActiveManifest() : null;
        String packName = packDetector != null ? packDetector.getCachedPackName() : "";
        int pipeId = IrisOculusBridge.isShaderPackInUse() ? IrisOculusBridge.getPipelineIdentity() : 0;
        boolean healthy = m != null && IrisOculusBridge.isPipelineCompiledHealthy();
        return evaluateAndCacheSelfCheck(packName, m, pipeId, healthy, true);
    }

    private static void refreshSelfCheckIfChanged(PatchManifest m, int pipeId, boolean healthy) {
        String packName = packDetector != null ? packDetector.getCachedPackName() : "";
        evaluateAndCacheSelfCheck(packName, m, pipeId, healthy, false);
    }

    private static BridgeSelfCheck.Report evaluateAndCacheSelfCheck(
            String packName,
            PatchManifest m,
            int pipeId,
            boolean healthy,
            boolean force
    ) {
        if (m == null) {
            lastSelfCheck = BridgeSelfCheck.Report.INACTIVE;
            lastScManifest = null;
            lastScPackName = "";
            lastScPipeId = Integer.MIN_VALUE;
            selfCheckDirty = false;
            return lastSelfCheck;
        }
        boolean lightReady = BACKEND.isReady();
        boolean voxelReady = BACKEND.isVoxelReady();
        boolean halfFloat = BACKEND.isHalfFloatFallback();
        float strength = ArcaneLightConfig.isEnabled() ? ArcaneLightConfig.getGlobalStrength() : 0.0f;
        int shadowSteps = ArcaneLightConfig.getShadowSteps();
        float specScale = ArcaneLightConfig.getSpecularScale();
        float volScale = ArcaneLightConfig.getVolumetricScale();
        int maxVol = ArcaneLightConfig.getMaxVolumetricLights();
        boolean macroSkip = ArcaneLightConfig.isMacroVoxelSkipEnabled();
        boolean softShadows = ArcaneLightConfig.isSoftVoxelShadowsEnabled();
        boolean xzGrid = ArcaneLightConfig.isXzReflectionCullingEnabled();
        LightBufferLayout.PackResult packRes = lastPackResult;
        int pts = packRes != null ? packRes.packedPointCount() : 0;
        int caps = packRes != null ? packRes.packedCapsuleCount() : 0;
        int spots = packRes != null ? packRes.packedSpotCount() : 0;
        int areas = packRes != null ? packRes.packedAreaCount() : 0;

        if (!force && !selfCheckDirty
                && lastScManifest == m
                && Objects.equals(lastScPackName, packName)
                && lastScPipeId == pipeId
                && lastScHealthy == healthy
                && lastScLightReady == lightReady
                && lastScVoxelReady == voxelReady
                && lastScHalfFloat == halfFloat
                && Float.compare(lastScStrength, strength) == 0
                && lastScShadowSteps == shadowSteps
                && Float.compare(lastScSpecScale, specScale) == 0
                && Float.compare(lastScVolScale, volScale) == 0
                && lastScMaxVol == maxVol
                && lastScMacroSkip == macroSkip
                && lastScSoftShadows == softShadows
                && lastScXzGrid == xzGrid
                && lastScPoints == pts
                && lastScCapsules == caps
                && lastScSpots == spots
                && lastScAreas == areas) {
            return lastSelfCheck;
        }

        BridgeSelfCheck.Report rep = BridgeSelfCheck.evaluate(
                packName,
                m,
                healthy,
                lightReady,
                voxelReady,
                halfFloat,
                strength,
                shadowSteps,
                specScale,
                volScale,
                maxVol,
                macroSkip,
                softShadows,
                xzGrid,
                packRes
        );
        lastSelfCheck = rep;
        lastScManifest = m;
        lastScPackName = packName != null ? packName : "";
        lastScPipeId = pipeId;
        lastScHealthy = healthy;
        lastScLightReady = lightReady;
        lastScVoxelReady = voxelReady;
        lastScHalfFloat = halfFloat;
        lastScStrength = strength;
        lastScShadowSteps = shadowSteps;
        lastScSpecScale = specScale;
        lastScVolScale = volScale;
        lastScMaxVol = maxVol;
        lastScMacroSkip = macroSkip;
        lastScSoftShadows = softShadows;
        lastScXzGrid = xzGrid;
        lastScPoints = pts;
        lastScCapsules = caps;
        lastScSpots = spots;
        lastScAreas = areas;
        selfCheckDirty = false;
        return rep;
    }

    /**
     * Single unified entry point for refreshing {@link ActivePackDetector} so {@code onClientTick()}
     * and {@code onRenderStage(AFTER_SKY)} never steal pack-change notifications from one another.
     */
    private static void syncActiveShaderPackState(boolean active, String packName, int pipeId) {
        if (packDetector == null) {
            return;
        }
        int beforeChecks = packDetector.getDiskCheckCount();
        boolean wasPatched = packDetector.isPatchedPackActive();
        String prevPackName = packDetector.getCachedPackName();

        packDetector.refreshIfChanged(active, packName, pipeId);

        boolean changed = (packDetector.getDiskCheckCount() != beforeChecks)
                || (wasPatched != packDetector.isPatchedPackActive())
                || (!prevPackName.equals(packDetector.getCachedPackName()));
        if (changed) {
            lastUploadedEmpty = false;
            warnedLegacyManifest = false;
            lastUploadedVoxelAbi13 = null;
            selfCheckDirty = true;
            PatchManifest m = packDetector.getActiveManifest();
            System.out.println("[ArcaneLightBridge] Shaderpack changed -> '"
                    + (active && packName != null ? packName : "") + "' (patched="
                    + (m != null)
                    + (m != null ? ", family=" + m.packFamily + ", abi=" + m.abiVersion + ", stage=" + m.uploadStage : "")
                    + ")");
        }
    }

    public static boolean isLiveTestProbeActive() {
        return TEST_PROBE.isActive();
    }

    public static void stopLiveTestProbe() {
        TEST_PROBE.stop();
    }

    public static boolean triggerLiveTestProbe() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.player == null) {
            return false;
        }
        Camera cam = mc.gameRenderer != null ? mc.gameRenderer.getMainCamera() : null;
        Vec3 origin = cam != null ? cam.getPosition() : mc.player.getEyePosition();
        Vec3 look = mc.player.getLookAngle();
        TEST_PROBE.start(origin.x, origin.y, origin.z, look.x, look.y, look.z, LiveSceneTestProbe.DEFAULT_DURATION_TICKS);
        sendPlayerNotice(Component.translatable("gui.arcanelight_bridge.probe.started"), true);
        return true;
    }

    public static void onManualPatchRequested(String sourcePackName) {
        if (autoPatchCoordinator != null) {
            autoPatchCoordinator.resetManualOptOut(sourcePackName);
        }
    }

    public static boolean isManualReloadPending() {
        return manualReloadPending;
    }

    /**
     * Shows {@link AlbShaderLoadingScreen} for at least 2 rendered frames before invoking
     * synchronous {@link IrisOculusBridge#reloadShaderPack()}, then returns to {@code returnScreen}.
     */
    public static void requestManualReloadWithLoadingScreen(Screen returnScreen) {
        if (manualReloadPending || AnchorPatchEngine.isPatchInProgress()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            invalidatePackCache();
            IrisOculusBridge.reloadShaderPack();
            return;
        }
        String packName = "";
        if (IrisOculusBridge.isShaderPackInUse()) {
            packName = IrisOculusBridge.getActiveShaderPackName();
        } else if (IrisOculusBridge.areShadersEnabledInConfig()) {
            packName = IrisOculusBridge.getConfiguredShaderPackName();
        }
        AlbShaderLoadingScreen screen = new AlbShaderLoadingScreen(
                returnScreen,
                AlbShaderLoadingScreen.Stage.COMPILING,
                packName,
                false
        );
        activeLoadingScreen = screen;
        manualReloadPending = true;
        manualReloadMinTicks = 2;
        manualReloadMaxTicks = 12;
        mc.setScreen(screen);
    }

    private static boolean showOrUpdateLoadingScreen(
            AlbShaderLoadingScreen.Stage stage,
            String packName,
            boolean isUpgrade
    ) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return false;
        }
        if (activeLoadingScreen != null && mc.screen == activeLoadingScreen) {
            activeLoadingScreen.updateStage(stage, packName, isUpgrade);
            return true;
        }
        Screen current = mc.screen;
        if (current != null && !(current instanceof TitleScreen) && !(current instanceof AlbShaderLoadingScreen)) {
            return false;
        }
        AlbShaderLoadingScreen screen = new AlbShaderLoadingScreen(current, stage, packName, isUpgrade);
        activeLoadingScreen = screen;
        mc.setScreen(screen);
        return true;
    }

    private static void dismissLoadingScreen() {
        AlbShaderLoadingScreen screen = activeLoadingScreen;
        activeLoadingScreen = null;
        if (screen != null) {
            screen.dismissSafely();
        }
    }

    private static void tickManualReload(Minecraft mc) {
        if (!manualReloadPending) {
            return;
        }
        if (mc == null || activeLoadingScreen == null || mc.screen != activeLoadingScreen) {
            manualReloadPending = false;
            manualReloadMinTicks = 0;
            manualReloadMaxTicks = 0;
            activeLoadingScreen = null;
            return;
        }
        if (manualReloadMinTicks > 0) {
            manualReloadMinTicks--;
        }
        if (manualReloadMaxTicks > 0) {
            manualReloadMaxTicks--;
        }
        boolean ready = (manualReloadMinTicks <= 0 && activeLoadingScreen.hasRenderedCurrentStage(2))
                || manualReloadMaxTicks <= 0;
        if (!ready) {
            return;
        }
        manualReloadPending = false;
        manualReloadMinTicks = 0;
        manualReloadMaxTicks = 0;
        try {
            BACKEND.registerEarly();
            invalidatePackCache();
            IrisOculusBridge.reloadShaderPack();
        } finally {
            dismissLoadingScreen();
        }
    }

    private static Component formatSelfCheckBanner(BridgeSelfCheck.Report r) {
        String ok = "✓";
        String warn = "✗";
        String bannerKey = r.fullFloatPrecision()
                ? "gui.arcanelight_bridge.check.banner"
                : "gui.arcanelight_bridge.check.banner_fp16";
        return Component.translatable(
                bannerKey,
                r.packFamily(),
                r.abiVersion(),
                r.magicLightOk() ? ok : warn,
                r.voxelShadowOk() ? ok : warn,
                r.waterReflectionOk() ? ok : warn,
                r.volumetricFogOk() ? ok : warn
        );
    }

    private static void sendPlayerNotice(Component msg, boolean actionBar) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || msg == null) {
            return;
        }
        mc.player.displayClientMessage(msg, actionBar);
    }

    public static void onRenderStage(LightBufferLayout.UploadStage stage, Camera camera, float partialTick) {
        onRenderStage(stage, camera, partialTick, null, null);
    }

    public static void onRenderStage(
            LightBufferLayout.UploadStage stage,
            Camera camera,
            float partialTick,
            float[] modelView16,
            float[] projection16
    ) {
        if (IrisOculusBridge.isRenderingShadowPass()) {
            return;
        }
        if (!initialized) {
            initClient();
        }
        if (packDetector == null) {
            return;
        }

        if (stage == LightBufferLayout.UploadStage.AFTER_SKY) {
            boolean active = IrisOculusBridge.isShaderPackInUse();
            String packName = active ? IrisOculusBridge.getActiveShaderPackName() : "";
            int pipeId = active ? IrisOculusBridge.getPipelineIdentity() : 0;
            syncActiveShaderPackState(active, packName, pipeId);
        }

        if (!isBridgeRunning()) {
            // C-1: Flush zeroed header once when disabled while a patched pack is active so lights never freeze on GPU
            if (!lastUploadedEmpty
                    && BACKEND.isReady()
                    && packDetector.isPatchedPackActive()
                    && IrisOculusBridge.isShaderPackInUse()) {
                PatchManifest m = packDetector.getActiveManifest();
                boolean flushV20 = m != null && m.isAbiV20OrNewer();
                STAGING.clear();
                FRAME_CTX.resetForFrame(
                        0.0, 0.0, 0.0, ++frameCounter,
                        LightBufferLayout.VOXEL_MODE_OFF, 0, 0, 0,
                        false, 0.0f, 0.0f, null, null
                );
                FRAME_CTX.abiV20Enabled = flushV20;
                FRAME_CTX.allowXzGridCulling = false;
                LightBufferLayout.packSoA(
                        REUSABLE_FLOAT_VIEW, STAGING, ArcaneLightConfig.toPackConfig(), FRAME_CTX
                );
                BACKEND.upload(REUSABLE_DIRECT_BUF, flushV20);
                lastUploadedEmpty = true;
            }
            lastPackResult = LightBufferLayout.PackResult.EMPTY;
            return;
        }
        if (stage != packDetector.getUploadStage()) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) {
            return;
        }
        Camera activeCam = (camera != null) ? camera
                : (mc.gameRenderer != null ? mc.gameRenderer.getMainCamera() : null);
        if (activeCam == null) {
            return;
        }

        Vec3 camPos = activeCam.getPosition();
        STAGING.clear();
        ArcaneLightApi.collectAll(camPos.x, camPos.y, camPos.z, partialTick, STAGING);

        frameCounter++;

        PatchManifest activeManifest = packDetector.getActiveManifest();
        boolean abiV12 = activeManifest != null && activeManifest.isAbiV12OrNewer();
        boolean abiV13 = activeManifest != null && activeManifest.isAbiV13OrNewer();
        boolean abiV20 = activeManifest != null && activeManifest.isAbiV20OrNewer();
        boolean isPocPack = activeManifest != null && "poc_diagnostic".equals(activeManifest.packFamily);

        LightBufferLayout.PackConfig packCfg = ArcaneLightConfig.toPackConfig();
        boolean hasPotentialLights = packCfg.globalStrength() > 1.0e-4f
                && ((STAGING.pointCount() > 0 && packCfg.maxActivePoints() > 0)
                || (STAGING.capsuleCount() > 0 && packCfg.maxActiveCapsules() > 0)
                || (abiV20 && STAGING.spotCount() > 0 && packCfg.maxActiveSpots() > 0)
                || (abiV20 && STAGING.areaCount() > 0 && packCfg.maxActiveAreas() > 0));
        if (!hasPotentialLights && !isPocPack) {
            STAGING.clear();
            // Idle-Skip Gate: once an empty header has been uploaded, skip packing, voxel scans, and GL uploads (0 GL calls!)
            if (lastUploadedEmpty && BACKEND.isReady()) {
                lastPackResult = LightBufferLayout.PackResult.EMPTY;
                return;
            }
            FRAME_CTX.resetForFrame(
                    camPos.x, camPos.y, camPos.z, frameCounter,
                    LightBufferLayout.VOXEL_MODE_OFF, 0, 0, 0,
                    false, 0.0f, 0.0f, null, null
            );
            FRAME_CTX.abiV20Enabled = abiV20;
            FRAME_CTX.allowXzGridCulling = false;
            lastPackResult = LightBufferLayout.packSoA(
                    REUSABLE_FLOAT_VIEW, STAGING, packCfg, FRAME_CTX
            );
            BACKEND.upload(REUSABLE_DIRECT_BUF, abiV20);
            lastUploadedEmpty = true;
            return;
        }

        if (!abiV12 && !warnedLegacyManifest) {
            warnedLegacyManifest = true;
            System.out.println("[ArcaneLightBridge] Active shader pack '" + packDetector.getCachedPackName()
                    + "' was patched for legacy ABI "
                    + (activeManifest != null ? activeManifest.abiVersion : "1.1")
                    + ". Re-patch in Studio (']') to enable ABI v2.0 Spot/Area/Ring Lights, 6x6 XZ Reflection Grid, Macro-Skip & Soft Penumbra.");
        } else if (abiV12 && !abiV20 && !warnedLegacyManifest) {
            warnedLegacyManifest = true;
            System.out.println("[ArcaneLightBridge] Active shader pack '" + packDetector.getCachedPackName()
                    + "' uses legacy ABI " + activeManifest.abiVersion
                    + " (64x4 compatibility mode active). Re-patch in Studio (']') to unlock ABI v2.0 Spot/Area/Ring Lights & 6x6 XZ Reflection Culling.");
        }

        // Scan/upload the Toroidal 64x64x64 Voxel Grid: 256x130 (with 4x4x4 macro rows) for ABI v1.3+, 256x128 for legacy v1.2
        float voxelMode = LightBufferLayout.VOXEL_MODE_OFF;
        int origX = 0, origY = 0, origZ = 0;
        if (abiV12 && hasPotentialLights) {
            boolean voxelAbiChanged = (lastUploadedVoxelAbi13 == null || lastUploadedVoxelAbi13.booleanValue() != abiV13);
            if (voxelAbiChanged) {
                VOXEL_SCANNER.reset();
            }
            ByteBuffer voxelBuf = VOXEL_SCANNER.scanIfNeeded(mc.level, camPos.x, camPos.y, camPos.z, frameCounter);
            if (voxelBuf != null) {
                BACKEND.uploadVoxelGrid(voxelBuf, abiV13);
                lastUploadedVoxelAbi13 = abiV13;
            }
            if (VOXEL_SCANNER.hasValidGrid() && BACKEND.isVoxelReady()) {
                voxelMode = LightBufferLayout.VOXEL_MODE_TOROIDAL_Y8_64;
                origX = VOXEL_SCANNER.getLastOriginX();
                origY = VOXEL_SCANNER.getLastOriginY();
                origZ = VOXEL_SCANNER.getLastOriginZ();
            }
        }

        float invRtW = 0.0f;
        float invRtH = 0.0f;
        if (mc.getMainRenderTarget() != null) {
            int rw = mc.getMainRenderTarget().width;
            int rh = mc.getMainRenderTarget().height;
            if (rw > 0 && rh > 0) {
                invRtW = 1.0f / (float) rw;
                invRtH = 1.0f / (float) rh;
            }
        }

        boolean allowTileCulling = abiV12 && !BACKEND.isHalfFloatFallback();
        boolean allowXzGrid = abiV20 && !BACKEND.isHalfFloatFallback() && ArcaneLightConfig.isXzReflectionCullingEnabled();
        FRAME_CTX.resetForFrame(
                camPos.x, camPos.y, camPos.z, frameCounter,
                voxelMode, origX, origY, origZ,
                allowTileCulling, invRtW, invRtH,
                modelView16, projection16
        );
        FRAME_CTX.abiV20Enabled = abiV20;
        FRAME_CTX.allowXzGridCulling = allowXzGrid;
        FRAME_CTX.enableSecondaryVoxelTier = true;
        FRAME_CTX.enableMacroVoxelSkip = abiV13 && ArcaneLightConfig.isMacroVoxelSkipEnabled();
        FRAME_CTX.enableSoftVoxelShadows = abiV13 && ArcaneLightConfig.isSoftVoxelShadowsEnabled();
        FRAME_CTX.secondaryVoxelMaxDist = LightBufferLayout.DEFAULT_SECONDARY_VOXEL_MAX_DIST;
        FRAME_CTX.secondaryVoxelCap = LightBufferLayout.DEFAULT_SECONDARY_VOXEL_CAP;

        lastPackResult = LightBufferLayout.packSoA(
                REUSABLE_FLOAT_VIEW,
                STAGING,
                packCfg,
                FRAME_CTX
        );
        STAGING.clear();
        boolean emptyResult = (lastPackResult.totalActiveLights() == 0);
        if (!isPocPack && emptyResult && lastUploadedEmpty && BACKEND.isReady()) {
            return;
        }
        BACKEND.upload(REUSABLE_DIRECT_BUF, abiV20);
        lastUploadedEmpty = emptyResult;
    }

    /** Executes auto-patch coordinator, disconnect detection, and live test probe ticks strictly between frames. */
    public static void onClientTick() {
        IrisOculusBridge.onClientTick();

        Minecraft mc = Minecraft.getInstance();
        boolean showingLoadingOverlay = (mc != null && activeLoadingScreen != null && mc.screen == activeLoadingScreen);
        if (activeLoadingScreen != null && !showingLoadingOverlay) {
            activeLoadingScreen = null;
        }

        if (manualReloadPending) {
            tickManualReload(mc);
            return;
        }

        boolean inWorld = mc != null && mc.level != null && mc.player != null;
        boolean screenOpen = mc != null && mc.screen != null && !showingLoadingOverlay;
        boolean allowBackgroundPrePatch = !(mc != null && mc.screen instanceof PatcherScreen);
        boolean onTitleScreen = mc != null
                && mc.level == null
                && mc.getOverlay() == null
                && (mc.screen instanceof TitleScreen
                        || (showingLoadingOverlay && activeLoadingScreen.getReturnScreen() instanceof TitleScreen));

        // L-2: Notify AutoPatchCoordinator only on true world/server disconnect (NOT Nether/End dimension switches)
        boolean disconnected = (mc == null) || (mc.level == null && mc.getConnection() == null);
        if (disconnected && (pendingDisconnectNotify || wasConnectedToWorld)) {
            pendingDisconnectNotify = false;
            wasConnectedToWorld = false;
            lastSelfCheck = BridgeSelfCheck.Report.INACTIVE;
            selfCheckDirty = true;
            dismissLoadingScreen();
            if (autoPatchCoordinator != null) {
                autoPatchCoordinator.onLevelUnload();
            }
        } else if (inWorld) {
            wasConnectedToWorld = true;
            pendingDisconnectNotify = false;
        }

        if (TEST_PROBE.isActive()) {
            LiveSceneTestProbe.ProbeSummary summary = TEST_PROBE.tickAndObserve(lastPackResult, BACKEND.isVoxelReady());
            if (summary != null && inWorld) {
                if (summary.passed()) {
                    String key = summary.allFourTypesPacked()
                            ? "gui.arcanelight_bridge.probe.passed_v2"
                            : "gui.arcanelight_bridge.probe.passed";
                    sendPlayerNotice(Component.translatable(
                            key,
                            summary.verifiedFrames(),
                            summary.sawVoxelReady() ? "✓" : "✗"
                    ), false);
                } else {
                    sendPlayerNotice(Component.translatable("gui.arcanelight_bridge.probe.inactive"), false);
                }
            }
        }

        if (packDetector != null && autoPatchCoordinator != null) {
            boolean autoEnabled = ArcaneLightConfig.isEnabled() && ArcaneLightConfig.isAutoPatchAndSwitchEnabled();
            boolean shadersInUse = inWorld && IrisOculusBridge.isShaderPackInUse();
            boolean shadersEnabledInConfig = IrisOculusBridge.areShadersEnabledInConfig();
            String configuredPack = shadersEnabledInConfig ? IrisOculusBridge.getConfiguredShaderPackName() : "";
            String activePack = shadersInUse ? IrisOculusBridge.getActiveShaderPackName() : "";
            int pipeId = shadersInUse ? IrisOculusBridge.getPipelineIdentity() : 0;

            PatchManifest manifest = null;
            boolean compiledHealthy = false;
            if (inWorld) {
                syncActiveShaderPackState(shadersInUse, activePack, pipeId);
                compiledHealthy = shadersInUse && IrisOculusBridge.isPipelineCompiledHealthy();
                manifest = packDetector.getActiveManifest();
                refreshSelfCheckIfChanged(manifest, pipeId, compiledHealthy);
            }

            autoPatchCoordinator.tick(
                    inWorld,
                    onTitleScreen,
                    screenOpen,
                    allowBackgroundPrePatch,
                    autoEnabled,
                    shadersInUse,
                    shadersEnabledInConfig,
                    activePack,
                    configuredPack,
                    pipeId,
                    compiledHealthy,
                    manifest,
                    ArcaneLightConfig.getTextureSyntax(),
                    getExternalRecipesDirectory()
            );
        }
    }

    public static void onLevelUnload() {
        manualReloadPending = false;
        manualReloadMinTicks = 0;
        manualReloadMaxTicks = 0;
        dismissLoadingScreen();
        lastUploadedEmpty = false;
        warnedLegacyManifest = false;
        lastUploadedVoxelAbi13 = null;
        selfCheckDirty = true;
        TEST_PROBE.stop();
        STAGING.clear();
        VOXEL_SCANNER.reset();
        lastPackResult = LightBufferLayout.PackResult.EMPTY;
        BACKEND.release();

        Minecraft mc = Minecraft.getInstance();
        boolean stillConnected = mc != null && mc.getConnection() != null;
        if (!stillConnected) {
            wasConnectedToWorld = false;
            pendingDisconnectNotify = false;
            lastSelfCheck = BridgeSelfCheck.Report.INACTIVE;
            if (autoPatchCoordinator != null) {
                autoPatchCoordinator.onLevelUnload();
            }
        } else {
            // Likely a dimension switch (Nether/End portal) or pre-disconnect clearLevel;
            // defer AutoPatchCoordinator.onLevelUnload() until onClientTick confirms full disconnect.
            pendingDisconnectNotify = true;
        }
    }

    public static void onResourceReload() {
        initClient();
        BACKEND.onResourceReload();
        invalidatePackCache();
    }

    public static void invalidatePackCache() {
        lastUploadedEmpty = false;
        warnedLegacyManifest = false;
        lastUploadedVoxelAbi13 = null;
        selfCheckDirty = true;
        VOXEL_SCANNER.reset();
        if (packDetector != null) {
            packDetector.invalidate();
        }
    }
}
