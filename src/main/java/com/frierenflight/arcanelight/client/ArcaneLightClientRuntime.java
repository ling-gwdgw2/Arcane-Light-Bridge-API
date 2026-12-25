// Copyright (c) 2026 Aling7788565. All Rights Reserved.
package com.frierenflight.arcanelight.client;

import com.frierenflight.arcanelight.api.ArcaneLightApi;
import com.frierenflight.arcanelight.api.LightBufferLayout;
import com.frierenflight.arcanelight.api.LightStagingBuffer;
import com.frierenflight.arcanelight.backend.LightGpuBackend;
import com.frierenflight.arcanelight.client.backend.gl.GlLightBackend;
import com.frierenflight.arcanelight.compat.ActivePackDetector;
import com.frierenflight.arcanelight.compat.BridgeSelfCheck;
import com.frierenflight.arcanelight.compat.IrisOculusBridge;
import com.frierenflight.arcanelight.compat.ZoltraakLightAdapter;
import com.frierenflight.arcanelight.config.ArcaneLightConfig;
import com.frierenflight.arcanelight.patcher.AutoPatchCoordinator;
import com.frierenflight.arcanelight.patcher.PatchManifest;
import com.frierenflight.arcanelight.platform.Services;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.file.Path;

/**
 * Central client runtime driving ABI v1.2 dual-stage GPU uploads ({@code AFTER_SKY} / {@code AFTER_BLOCK_ENTITIES}),
 * Zero-GC SoA light staging, Idle-Skip GL gating, Toroidal 8-Y-bit-packed {@code 64x64x64} Voxel Occlusion,
 * startup Iris rebind safety, and dual auto-handoff.
 */
public final class ArcaneLightClientRuntime {

    private static final LightGpuBackend BACKEND = new GlLightBackend();
    private static final VoxelOcclusionScanner VOXEL_SCANNER = new VoxelOcclusionScanner();
    private static final ByteBuffer REUSABLE_DIRECT_4KB = LightBufferLayout.allocateReusableDirectBuffer();
    private static final FloatBuffer REUSABLE_FLOAT_VIEW = REUSABLE_DIRECT_4KB.asFloatBuffer();
    private static final LightStagingBuffer STAGING = new LightStagingBuffer();
    private static final LightBufferLayout.FramePackContext FRAME_CTX = new LightBufferLayout.FramePackContext();
    private static final LiveSceneTestProbe TEST_PROBE = new LiveSceneTestProbe();

    private static ActivePackDetector packDetector;
    private static AutoPatchCoordinator autoPatchCoordinator;
    private static boolean initialized = false;
    private static boolean startupReloadChecked = false;
    private static volatile boolean pendingStartupReload = false;
    private static boolean lastUploadedEmpty = false;
    private static boolean warnedLegacyManifest = false;
    private static int frameCounter = 0;
    private static volatile LightBufferLayout.PackResult lastPackResult = LightBufferLayout.PackResult.EMPTY;
    private static volatile BridgeSelfCheck.Report lastSelfCheck = BridgeSelfCheck.Report.INACTIVE;

    private ArcaneLightClientRuntime() {}

    public static void initClient() {
        if (initialized) {
            return;
        }
        initialized = true;

        Path shaderpacksDir = getShaderpacksDirectory();
        packDetector = new ActivePackDetector(shaderpacksDir);
        autoPatchCoordinator = new AutoPatchCoordinator(shaderpacksDir, new AutoPatchCoordinator.Callbacks() {
            @Override
            public boolean selectAndReloadShaderPack(String packName) {
                BACKEND.registerEarly();
                boolean ok = IrisOculusBridge.selectAndReloadShaderPack(packName);
                if (ok) {
                    startupReloadChecked = true;
                    pendingStartupReload = false;
                    System.out.println("[ArcaneLightBridge] Switched Iris/Oculus active shader pack -> '" + packName + "'.");
                }
                return ok;
            }

            @Override
            public boolean reloadShaderPack() {
                BACKEND.registerEarly();
                boolean ok = IrisOculusBridge.reloadShaderPack();
                if (ok) {
                    startupReloadChecked = true;
                    pendingStartupReload = false;
                }
                return ok;
            }

            @Override
            public void invalidatePackCache() {
                ArcaneLightClientRuntime.invalidatePackCache();
            }

            @Override
            public void onAutoPatchStarted(String sourcePackName, String packFamily, boolean isUpgrade) {
                System.out.println("[ArcaneLightBridge] Auto-" + (isUpgrade ? "upgrading" : "patching")
                        + " '" + sourcePackName + "' (family=" + packFamily + ") to ABI " + LightBufferLayout.ABI_VERSION + "...");
                String key = isUpgrade
                        ? "gui.arcanelight_bridge.auto.upgrading"
                        : "gui.arcanelight_bridge.auto.patching";
                sendPlayerNotice(Component.translatable(key, sourcePackName), true);
            }

            @Override
            public void onAutoPatchFailed(String sourcePackName, String reason) {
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
                        + ", vol=" + report.volumetricFogOk()
                        + ", fp32=" + report.fullFloatPrecision());

                if (ArcaneLightConfig.isAutoStatusBannerEnabled()) {
                    sendPlayerNotice(formatSelfCheckBanner(report), false);
                }
                if (freshAutoPatched && report.pipelineHealthy() && ArcaneLightConfig.isAutoTestProbeOnFirstPatchEnabled()) {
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
        if (!isBridgeRunning() || !ArcaneLightConfig.isAutoHandoffTerrain()) {
            return false;
        }
        PatchManifest m = packDetector.getActiveManifest();
        return m != null && m.supportsTerrain && ArcaneLightConfig.getGlobalStrength() > 0.01f;
    }

    public static boolean isNativeVolumetricScatterActive() {
        if (!isBridgeRunning() || !ArcaneLightConfig.isAutoHandoffVolumetric()) {
            return false;
        }
        PatchManifest m = packDetector.getActiveManifest();
        return m != null
                && m.supportsVolumetric
                && ArcaneLightConfig.getGlobalStrength() > 0.01f
                && ArcaneLightConfig.getVolumetricScale() > 0.01f
                && ArcaneLightConfig.getMaxVolumetricLights() > 0;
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
        boolean healthy = m != null && IrisOculusBridge.isPipelineCompiledHealthy();
        BridgeSelfCheck.Report rep = BridgeSelfCheck.evaluate(
                packName,
                m,
                healthy,
                BACKEND.isReady(),
                BACKEND.isVoxelReady(),
                BACKEND.isHalfFloatFallback(),
                ArcaneLightConfig.isEnabled() ? ArcaneLightConfig.getGlobalStrength() : 0.0f,
                ArcaneLightConfig.getShadowSteps(),
                ArcaneLightConfig.getSpecularScale(),
                ArcaneLightConfig.getVolumetricScale(),
                ArcaneLightConfig.getMaxVolumetricLights(),
                ArcaneLightConfig.isMacroVoxelSkipEnabled(),
                ArcaneLightConfig.isSoftVoxelShadowsEnabled(),
                lastPackResult
        );
        lastSelfCheck = rep;
        return rep;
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
            int beforeChecks = packDetector.getDiskCheckCount();
            boolean active = IrisOculusBridge.isShaderPackInUse();
            String packName = active ? IrisOculusBridge.getActiveShaderPackName() : "";
            int pipeId = active ? IrisOculusBridge.getPipelineIdentity() : 0;
            packDetector.refreshIfChanged(active, packName, pipeId);
            if (packDetector.getDiskCheckCount() != beforeChecks) {
                lastUploadedEmpty = false;
                warnedLegacyManifest = false;
                PatchManifest m = packDetector.getActiveManifest();
                System.out.println("[ArcaneLightBridge] Shaderpack changed -> '" + packName + "' (patched="
                        + (m != null)
                        + (m != null ? ", family=" + m.packFamily + ", abi=" + m.abiVersion + ", stage=" + m.uploadStage : "")
                        + ")");
            }
            // Fix Iris startup race safely: NEVER call Iris.reload() inside RenderLevelStageEvent (mid-frame).
            if (!startupReloadChecked) {
                startupReloadChecked = true;
                if (active && packDetector.isPatchedPackActive()) {
                    BACKEND.registerEarly();
                    pendingStartupReload = true;
                }
            }
        }

        if (!isBridgeRunning()) {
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

        boolean hasLights = !STAGING.isEmpty();
        if (!hasLights) {
            // Idle-Skip Gate: once an empty header has been uploaded, skip packing and GL uploads (0 GL calls!)
            if (lastUploadedEmpty && BACKEND.isReady()) {
                lastPackResult = LightBufferLayout.PackResult.EMPTY;
                return;
            }
            FRAME_CTX.resetForFrame(
                    camPos.x, camPos.y, camPos.z, frameCounter,
                    LightBufferLayout.VOXEL_MODE_OFF, 0, 0, 0,
                    false, 0.0f, 0.0f, null, null
            );
            lastPackResult = LightBufferLayout.packSoA(
                    REUSABLE_FLOAT_VIEW, STAGING, ArcaneLightConfig.toPackConfig(), FRAME_CTX
            );
            BACKEND.upload(REUSABLE_DIRECT_4KB);
            lastUploadedEmpty = true;
            return;
        }

        PatchManifest activeManifest = packDetector.getActiveManifest();
        boolean abiV12 = activeManifest != null && activeManifest.isAbiV12OrNewer();
        boolean abiV13 = activeManifest != null && activeManifest.isAbiV13OrNewer();
        if (!abiV12 && !warnedLegacyManifest) {
            warnedLegacyManifest = true;
            System.out.println("[ArcaneLightBridge] Active shader pack '" + packDetector.getCachedPackName()
                    + "' was patched for legacy ABI "
                    + (activeManifest != null ? activeManifest.abiVersion : "1.1")
                    + ". Re-patch in Studio (']') to enable ABI v1.3 Toroidal Voxel Shadows, 4x4x4 Macro-Skip & Soft Penumbra.");
        } else if (abiV12 && !abiV13 && !warnedLegacyManifest) {
            warnedLegacyManifest = true;
            System.out.println("[ArcaneLightBridge] Active shader pack '" + packDetector.getCachedPackName()
                    + "' uses ABI 1.2 (256x128 compatibility mode active). Re-patch in Studio (']') to unlock ABI v1.3 4x4x4 Macro-Empty Skip & Soft Penumbra Voxel Shadows.");
        }

        // Scan/upload the Toroidal 64x64x64 Voxel Grid: 256x130 (with 4x4x4 macro rows) for ABI v1.3+, 256x128 for legacy v1.2
        float voxelMode = LightBufferLayout.VOXEL_MODE_OFF;
        int origX = 0, origY = 0, origZ = 0;
        if (abiV12) {
            ByteBuffer voxelBuf = VOXEL_SCANNER.scanIfNeeded(mc.level, camPos.x, camPos.y, camPos.z, frameCounter);
            if (voxelBuf != null) {
                BACKEND.uploadVoxelGrid(voxelBuf, abiV13);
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
        FRAME_CTX.resetForFrame(
                camPos.x, camPos.y, camPos.z, frameCounter,
                voxelMode, origX, origY, origZ,
                allowTileCulling, invRtW, invRtH,
                modelView16, projection16
        );
        FRAME_CTX.enableSecondaryVoxelTier = true;
        FRAME_CTX.enableMacroVoxelSkip = abiV13 && ArcaneLightConfig.isMacroVoxelSkipEnabled();
        FRAME_CTX.enableSoftVoxelShadows = abiV13 && ArcaneLightConfig.isSoftVoxelShadowsEnabled();
        FRAME_CTX.secondaryVoxelMaxDist = LightBufferLayout.DEFAULT_SECONDARY_VOXEL_MAX_DIST;
        FRAME_CTX.secondaryVoxelCap = LightBufferLayout.DEFAULT_SECONDARY_VOXEL_CAP;

        lastPackResult = LightBufferLayout.packSoA(
                REUSABLE_FLOAT_VIEW,
                STAGING,
                ArcaneLightConfig.toPackConfig(),
                FRAME_CTX
        );
        STAGING.clear();
        BACKEND.upload(REUSABLE_DIRECT_4KB);
        lastUploadedEmpty = (lastPackResult.packedPointCount() == 0 && lastPackResult.packedCapsuleCount() == 0);
    }

    /** Executes deferred Iris/Oculus shader rebind, auto-patch coordinator, and live test probe ticks strictly between frames. */
    public static void onClientTick() {
        IrisOculusBridge.onClientTick();
        if (pendingStartupReload) {
            pendingStartupReload = false;
            if (IrisOculusBridge.isShaderPackInUse() && packDetector != null && packDetector.isPatchedPackActive()) {
                BACKEND.registerEarly();
                System.out.println("[ArcaneLightBridge] Rebinding startup patched pack '"
                        + packDetector.getCachedPackName() + "' to live GL textures (between-frames tick)...");
                invalidatePackCache();
                IrisOculusBridge.reloadShaderPack();
            }
        }

        Minecraft mc = Minecraft.getInstance();
        boolean inWorld = mc != null && mc.level != null && mc.player != null;
        boolean screenOpen = mc != null && mc.screen != null;
        boolean onTitleScreen = mc != null
                && mc.level == null
                && mc.getOverlay() == null
                && mc.screen instanceof TitleScreen;

        if (TEST_PROBE.isActive()) {
            LiveSceneTestProbe.ProbeSummary summary = TEST_PROBE.tickAndObserve(lastPackResult, BACKEND.isVoxelReady());
            if (summary != null && inWorld) {
                if (summary.passed()) {
                    sendPlayerNotice(Component.translatable(
                            "gui.arcanelight_bridge.probe.passed",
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
                packDetector.refreshIfChanged(shadersInUse, activePack, pipeId);
                compiledHealthy = shadersInUse && IrisOculusBridge.isPipelineCompiledHealthy();
                manifest = packDetector.getActiveManifest();
                if (manifest != null) {
                    runLiveSelfCheck();
                } else {
                    lastSelfCheck = BridgeSelfCheck.Report.INACTIVE;
                }
            }

            autoPatchCoordinator.tick(
                    inWorld,
                    onTitleScreen,
                    screenOpen,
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
        pendingStartupReload = false;
        lastUploadedEmpty = false;
        warnedLegacyManifest = false;
        TEST_PROBE.stop();
        STAGING.clear();
        VOXEL_SCANNER.reset();
        lastPackResult = LightBufferLayout.PackResult.EMPTY;
        lastSelfCheck = BridgeSelfCheck.Report.INACTIVE;
        if (autoPatchCoordinator != null) {
            autoPatchCoordinator.onLevelUnload();
        }
        BACKEND.release();
    }

    public static void invalidatePackCache() {
        lastUploadedEmpty = false;
        warnedLegacyManifest = false;
        if (packDetector != null) {
            packDetector.invalidate();
        }
    }
}
