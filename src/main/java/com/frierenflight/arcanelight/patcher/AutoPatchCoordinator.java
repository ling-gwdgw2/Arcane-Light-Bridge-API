// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.patcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;

/**
 * Pure-Java zero-setup state machine coordinating automatic shader pack detection,
 * non-blocking background patching, {@code .txt} user-settings preservation, ABI v2.0 auto-upgrade,
 * safe between-frames Iris/Oculus switching, post-reload compile health verification, and
 * automatic rollback on failure (with strict anti-loop &amp; manual-revert respect).
 */
public final class AutoPatchCoordinator {

    public enum State {
        IDLE,
        SETTLING,
        PATCHING_ASYNC,
        VERIFYING_RELOAD
    }

    public interface Callbacks {
        boolean selectAndReloadShaderPack(String packName);
        boolean reloadShaderPack();
        void invalidatePackCache();
        default void onAutoPatchStarted(String sourcePackName, String packFamily, boolean isUpgrade) {}
        default void onAutoPatchFailed(String sourcePackName, String reason) {}
        default void onAutoRollback(String restoredPackName, String failedPatchedName) {}
        default void onPackReadyForSelfCheck(String activePackName, PatchManifest manifest, boolean freshAutoPatched) {}
    }

    public static final int DEFAULT_SETTLE_TICKS = 15;
    public static final int DEFAULT_VERIFY_TICKS = 25;

    private final Path shaderpacksDir;
    private final Callbacks callbacks;
    private final Executor executor;
    private final int settleDelayTicks;
    private final int verifyDelayTicks;

    private final Set<String> userOptedOutPacks = new HashSet<>();
    private final Set<String> failedSessionPacks = new HashSet<>();
    private final Set<String> unsupportedSessionPacks = new HashSet<>();
    private final Set<String> announcedReadyKeys = new HashSet<>();

    private State state = State.IDLE;
    private String lastObservedPack = null;

    // Settling context
    private String settlingPackName = null;
    private int settleCountdown = 0;

    private enum AsyncJobMode {
        PATCH_OR_CACHE,
        UPGRADE,
        RECOVER
    }

    private enum AsyncOutcomeKind {
        PATCHED,
        FAST_CACHE_HIT,
        UNSUPPORTED,
        FAILED
    }

    private record AsyncTaskResult(
            AsyncOutcomeKind kind,
            String family,
            AnchorPatchEngine.PatchReport report,
            String errorMessage
    ) {}

    // Async patch context
    private CompletableFuture<AsyncTaskResult> pendingPatchFuture = null;
    private String pendingSourceName = null;
    private String pendingTargetName = null;
    private String pendingExpectedCurrentPack = null;
    private boolean pendingIsUpgrade = false;
    private AsyncJobMode pendingJobMode = null;
    private volatile String pendingStartedFamily = null;
    private boolean pendingStartedNotified = false;

    // Post-reload verification context
    private String verifyExpectedPack = null;
    private String verifyRollbackPack = null;
    private boolean verifyWasFreshPatch = false;
    private boolean verifyWasUpgrade = false;
    private int verifyCountdown = 0;

    // Zero-I/O Title-Screen manifest cache
    private String cachedMenuPackName = null;
    private PatchManifest cachedMenuManifest = null;

    public AutoPatchCoordinator(Path shaderpacksDir, Callbacks callbacks) {
        this(shaderpacksDir, callbacks, ForkJoinPool.commonPool(), DEFAULT_SETTLE_TICKS, DEFAULT_VERIFY_TICKS);
    }

    public AutoPatchCoordinator(
            Path shaderpacksDir,
            Callbacks callbacks,
            Executor executor,
            int settleDelayTicks,
            int verifyDelayTicks
    ) {
        this.shaderpacksDir = shaderpacksDir;
        this.callbacks = Objects.requireNonNull(callbacks, "callbacks");
        this.executor = executor != null ? executor : Runnable::run;
        this.settleDelayTicks = Math.max(0, settleDelayTicks);
        this.verifyDelayTicks = Math.max(0, verifyDelayTicks);
    }

    public State getState() {
        return state;
    }

    public void onLevelUnload() {
        if (state == State.SETTLING) {
            state = State.IDLE;
            settlingPackName = null;
        }
        // Keep session opt-outs / rollback blocks intact, but allow re-announcing status when entering a new world
        announcedReadyKeys.clear();
    }

    public void resetManualOptOut(String packName) {
        String normalized = normalizePackName(packName);
        if (!normalized.isEmpty()) {
            clearSessionTracking(normalized);
            if (normalized.endsWith(ShaderPackDetector.PATCHED_SUFFIX)) {
                String base = normalized.substring(0, normalized.length() - ShaderPackDetector.PATCHED_SUFFIX.length());
                if (!base.isBlank()) {
                    clearSessionTracking(base);
                    clearSessionTracking(base + ".zip");
                }
            } else {
                String base = normalized.toLowerCase(Locale.ROOT).endsWith(".zip")
                        ? normalized.substring(0, normalized.length() - 4)
                        : normalized;
                if (!base.isBlank()) {
                    clearSessionTracking(base + ShaderPackDetector.PATCHED_SUFFIX);
                }
            }
        }
        invalidateMenuCache();
    }

    private void clearSessionTracking(String name) {
        userOptedOutPacks.remove(name);
        failedSessionPacks.remove(name);
        unsupportedSessionPacks.remove(name);
    }

    private void invalidateMenuCache() {
        cachedMenuPackName = null;
        cachedMenuManifest = null;
    }

    public void tick(
            boolean inWorld,
            boolean screenOpen,
            boolean autoPatchEnabled,
            boolean shadersInUse,
            String activePackName,
            int pipelineId,
            boolean pipelineCompiledHealthy,
            PatchManifest activeManifest,
            AnchorPatchEngine.TextureSyntax syntax,
            Path externalRecipesDir
    ) {
        tick(
                inWorld,
                false,
                screenOpen,
                autoPatchEnabled,
                shadersInUse,
                shadersInUse,
                activePackName,
                activePackName,
                pipelineId,
                pipelineCompiledHealthy,
                activeManifest,
                syntax,
                externalRecipesDir
        );
    }

    public void tick(
            boolean inWorld,
            boolean canOperateOnMenu,
            boolean screenOpen,
            boolean autoPatchEnabled,
            boolean shadersInUse,
            boolean shadersEnabledInConfig,
            String activePackName,
            String configuredPackName,
            int pipelineId,
            boolean pipelineCompiledHealthy,
            PatchManifest activeManifest,
            AnchorPatchEngine.TextureSyntax syntax,
            Path externalRecipesDir
    ) {
        String activePack = normalizePackName(activePackName);
        String configuredPack = normalizePackName(configuredPackName);
        boolean canAct = inWorld ? !screenOpen : canOperateOnMenu;

        // 1. Handle active post-reload compile health check & auto-rollback
        if (state == State.VERIFYING_RELOAD) {
            if (!inWorld) {
                // On Title Screen Iris/Oculus has no WorldRenderingPipeline yet; wait until a world loads.
                // However, if the player manually changed or disabled packs on the Title Screen, respect it!
                if (canOperateOnMenu) {
                    String menuPack = shadersEnabledInConfig ? configuredPack : "";
                    if (!Objects.equals(verifyExpectedPack, menuPack)) {
                        if (isManualRevertToOriginal(verifyExpectedPack, menuPack)) {
                            userOptedOutPacks.add(menuPack);
                        }
                        verifyExpectedPack = null;
                        verifyRollbackPack = null;
                        verifyWasFreshPatch = false;
                        verifyWasUpgrade = false;
                        state = State.IDLE;
                        lastObservedPack = menuPack;
                    }
                }
                return;
            }
            if (screenOpen) {
                return;
            }
            // H-9: If player disabled shaders (K) or manually switched to another shader pack
            // during verification countdown, abort cleanly without rolling back or banning!
            if (!shadersEnabledInConfig || !Objects.equals(verifyExpectedPack, configuredPack)) {
                String currentPack = shadersEnabledInConfig ? configuredPack : "";
                if (isManualRevertToOriginal(verifyExpectedPack, currentPack)) {
                    userOptedOutPacks.add(currentPack);
                }
                verifyExpectedPack = null;
                verifyRollbackPack = null;
                verifyWasFreshPatch = false;
                verifyWasUpgrade = false;
                verifyCountdown = 0;
                state = State.IDLE;
                lastObservedPack = currentPack;
                return;
            }
            if (verifyCountdown > 0) {
                verifyCountdown--;
                return;
            }
            boolean matchExpected = shadersInUse
                    && pipelineCompiledHealthy
                    && Objects.equals(verifyExpectedPack, activePack)
                    && activeManifest != null;

            String expected = verifyExpectedPack;
            String rollbackTo = verifyRollbackPack;
            boolean fresh = verifyWasFreshPatch;
            boolean wasUpgrade = verifyWasUpgrade;
            verifyExpectedPack = null;
            verifyRollbackPack = null;
            verifyWasFreshPatch = false;
            verifyWasUpgrade = false;
            state = State.IDLE;
            lastObservedPack = activePack;

            if (matchExpected) {
                announcedReadyKeys.add(activePack + "#" + pipelineId);
                callbacks.onPackReadyForSelfCheck(activePack, activeManifest, fresh);
            } else {
                if (expected != null) failedSessionPacks.add(expected);
                if (rollbackTo != null) failedSessionPacks.add(rollbackTo);
                if (wasUpgrade && expected != null && !expected.isBlank()) {
                    invalidateBrokenManifestCache(expected);
                }
                boolean rolled = false;
                if (rollbackTo != null && !rollbackTo.isBlank() && !Objects.equals(rollbackTo, expected)) {
                    invalidateMenuCache();
                    callbacks.invalidatePackCache();
                    rolled = callbacks.selectAndReloadShaderPack(rollbackTo);
                }
                if (rolled) {
                    callbacks.onAutoRollback(rollbackTo, expected != null ? expected : "");
                } else {
                    callbacks.onAutoPatchFailed(
                            expected != null && !expected.isBlank() ? expected : (rollbackTo != null ? rollbackTo : ""),
                            "Patched pack failed shader compile health check and automatic rollback failed"
                    );
                }
            }
            return;
        }

        // 2. Handle in-flight background async patch/check completion (works on BOTH Title Screen & In-World)
        if (state == State.PATCHING_ASYNC) {
            if (pendingPatchFuture == null || !pendingPatchFuture.isDone()) {
                drainPendingStartedNotice();
                return;
            }
            if (!canAct) {
                drainPendingStartedNotice();
                return; // Wait until player closes GUI / returns to TitleScreen or gameplay before reloading shaders
            }
            AsyncTaskResult result = null;
            Throwable err = null;
            try {
                result = pendingPatchFuture.getNow(null);
            } catch (Throwable t) {
                err = t.getCause() != null ? t.getCause() : t;
            }
            String srcName = pendingSourceName;
            String targetName = pendingTargetName;
            String expectedCurrent = pendingExpectedCurrentPack;
            boolean isUpgrade = pendingIsUpgrade;
            AsyncJobMode mode = pendingJobMode;
            boolean alreadyNotifiedStarted = pendingStartedNotified;
            pendingPatchFuture = null;
            pendingSourceName = null;
            pendingTargetName = null;
            pendingExpectedCurrentPack = null;
            pendingIsUpgrade = false;
            pendingJobMode = null;
            pendingStartedFamily = null;
            pendingStartedNotified = false;

            if (err == null && result != null && result.kind() == AsyncOutcomeKind.UNSUPPORTED) {
                if (expectedCurrent != null && !expectedCurrent.isBlank()) {
                    unsupportedSessionPacks.add(expectedCurrent);
                }
                state = State.IDLE;
                return;
            }

            if (err != null || result == null || result.kind() == AsyncOutcomeKind.FAILED) {
                if (srcName != null) failedSessionPacks.add(srcName);
                if (targetName != null) failedSessionPacks.add(targetName);
                state = State.IDLE;
                String reason = err != null ? String.valueOf(err.getMessage())
                        : (result != null && result.errorMessage() != null ? result.errorMessage() : "Unknown patch error");
                callbacks.onAutoPatchFailed(srcName != null ? srcName : "", reason);
                return;
            }

            // H-9: Verify player is STILL on the same source/target pack and shaders are still enabled
            // before calling selectAndReloadShaderPack / reloadShaderPack (never hijack a pack switch!).
            String currentPackNow = inWorld
                    ? (shadersInUse ? activePack : (shadersEnabledInConfig ? configuredPack : ""))
                    : (shadersEnabledInConfig ? configuredPack : "");
            if (!shadersEnabledInConfig || !Objects.equals(expectedCurrent, currentPackNow)) {
                state = State.IDLE;
                lastObservedPack = currentPackNow;
                return;
            }

            boolean wasFreshPatch = (result.kind() == AsyncOutcomeKind.PATCHED);
            if (wasFreshPatch && !alreadyNotifiedStarted) {
                callbacks.onAutoPatchStarted(
                        srcName != null ? srcName : "",
                        result.family() != null ? result.family() : "",
                        isUpgrade
                );
            }

            invalidateMenuCache();
            callbacks.invalidatePackCache();
            boolean switched = isUpgrade
                    ? callbacks.reloadShaderPack()
                    : callbacks.selectAndReloadShaderPack(targetName);
            if (!switched) {
                if (srcName != null) failedSessionPacks.add(srcName);
                if (targetName != null) failedSessionPacks.add(targetName);
                state = State.IDLE;
                if (mode != AsyncJobMode.PATCH_OR_CACHE || wasFreshPatch) {
                    callbacks.onAutoPatchFailed(srcName != null ? srcName : "", "Unable to switch Iris/Oculus shader pack");
                }
                return;
            }

            verifyExpectedPack = targetName;
            verifyRollbackPack = srcName;
            verifyWasFreshPatch = wasFreshPatch;
            verifyWasUpgrade = isUpgrade;
            verifyCountdown = verifyDelayTicks;
            state = State.VERIFYING_RELOAD;
            return;
        }

        if (!canAct) {
            if (!inWorld && state == State.SETTLING) {
                state = State.IDLE;
                settlingPackName = null;
            }
            return;
        }

        // Determine the observed pack for the current environment (Title Screen uses IrisConfig; In-World uses active pack)
        String observedPack = inWorld
                ? (shadersInUse ? activePack : "")
                : (shadersEnabledInConfig ? configuredPack : "");

        // 3. Detect deliberate manual revert: "<Base> + ArcaneLightBridge" -> "<Base>" or "<Base>.zip"
        if (lastObservedPack != null && !lastObservedPack.equals(observedPack)) {
            if (isManualRevertToOriginal(lastObservedPack, observedPack)) {
                userOptedOutPacks.add(observedPack);
            }
            if (state == State.SETTLING) {
                state = State.IDLE;
                settlingPackName = null;
            }
        }
        lastObservedPack = observedPack;

        // 3b. Auto-Recover deleted "<Base> + ArcaneLightBridge" left stale in iris.properties / oculus.properties
        if (autoPatchEnabled
                && !shadersInUse
                && activeManifest == null
                && shadersEnabledInConfig
                && !configuredPack.isBlank()
                && configuredPack.endsWith(ShaderPackDetector.PATCHED_SUFFIX)
                && !failedSessionPacks.contains(configuredPack)
                && !userOptedOutPacks.contains(configuredPack)
                && !unsupportedSessionPacks.contains(configuredPack)) {
            Path configuredPath = resolveSafe(configuredPack);
            if (configuredPath != null && !Files.exists(configuredPath)) {
                String recoveredSrcName = findOriginalSourceForPatchedName(configuredPack);
                if (recoveredSrcName == null) {
                    unsupportedSessionPacks.add(configuredPack);
                    return;
                }
                Path srcPath = resolveSafe(recoveredSrcName);
                if (srcPath == null) {
                    unsupportedSessionPacks.add(configuredPack);
                    return;
                }
                // M-10: Settle BEFORE scanning ZIP / launching async worker so ticks never spam ZIP I/O!
                if (advanceSettle(configuredPack)) {
                    if (AnchorPatchEngine.isPatchInProgress()) {
                        return;
                    }
                    System.out.println("[ArcaneLightBridge] Auto-recovering deleted patched pack '"
                            + configuredPack + "' from '" + recoveredSrcName + "'...");
                    launchAsyncJob(
                            AsyncJobMode.RECOVER,
                            srcPath,
                            configuredPath,
                            recoveredSrcName,
                            configuredPack,
                            configuredPack,
                            false,
                            "",
                            syntax,
                            externalRecipesDir
                    );
                }
                return;
            }
        }

        if (observedPack.isBlank()) {
            return;
        }

        PatchManifest effectiveManifest = inWorld ? activeManifest : getCachedMenuManifest(observedPack);

        // 4. Active/configured pack is ALREADY patched
        if (effectiveManifest != null) {
            // Check ABI v1.1 / v1.2 / v1.3 -> v2.0 Auto-Upgrade if original source pack still exists
            if (autoPatchEnabled
                    && !effectiveManifest.isAbiV20OrNewer()
                    && !observedPack.equals(PocShaderPackGenerator.POC_PACK_NAME)
                    && !failedSessionPacks.contains(observedPack)
                    && !unsupportedSessionPacks.contains(observedPack)
                    && effectiveManifest.sourcePackName != null
                    && !effectiveManifest.sourcePackName.isBlank()) {
                Path srcPath = resolveSafe(effectiveManifest.sourcePackName);
                Path outDir = resolveSafe(observedPack);
                if (srcPath != null && outDir != null && Files.exists(srcPath) && Files.isDirectory(outDir)) {
                    if (advanceSettle(observedPack)) {
                        if (AnchorPatchEngine.isPatchInProgress()) {
                            return;
                        }
                        launchAsyncJob(
                                AsyncJobMode.UPGRADE,
                                srcPath,
                                outDir,
                                effectiveManifest.sourcePackName,
                                observedPack,
                                observedPack,
                                true,
                                effectiveManifest.packFamily,
                                syntax,
                                externalRecipesDir
                        );
                        return;
                    } else {
                        return;
                    }
                }
            }

            // Healthy patched pack active in-world -> emit 4-subsystem Self-Check once per load/pipeline
            if (inWorld && shadersInUse && pipelineCompiledHealthy) {
                String readyKey = observedPack + "#" + pipelineId;
                if (announcedReadyKeys.add(readyKey)) {
                    callbacks.onPackReadyForSelfCheck(observedPack, effectiveManifest, false);
                }
            }
            return;
        }

        // 5. Active/configured pack is UNPATCHED -> Async Detect, Cache Check, Patch, .txt Sync & Auto-Switch
        if (!autoPatchEnabled
                || userOptedOutPacks.contains(observedPack)
                || failedSessionPacks.contains(observedPack)
                || unsupportedSessionPacks.contains(observedPack)
                || observedPack.equals(PocShaderPackGenerator.POC_PACK_NAME)) {
            return;
        }

        if (!advanceSettle(observedPack)) {
            return;
        }

        if (AnchorPatchEngine.isPatchInProgress()) {
            return;
        }

        Path srcPath = resolveSafe(observedPack);
        if (srcPath == null || !Files.exists(srcPath)) {
            unsupportedSessionPacks.add(observedPack);
            return;
        }

        boolean isZip = Files.isRegularFile(srcPath) && observedPack.toLowerCase(Locale.ROOT).endsWith(".zip");
        String baseName = isZip ? observedPack.substring(0, observedPack.length() - 4) : observedPack;
        String targetName = baseName + ShaderPackDetector.PATCHED_SUFFIX;
        Path outDir = resolveSafe(targetName);
        if (outDir == null) {
            failedSessionPacks.add(observedPack);
            return;
        }

        launchAsyncJob(
                AsyncJobMode.PATCH_OR_CACHE,
                srcPath,
                outDir,
                observedPack,
                targetName,
                observedPack,
                false,
                "",
                syntax,
                externalRecipesDir
        );
    }

    private PatchManifest getCachedMenuManifest(String packName) {
        if (Objects.equals(cachedMenuPackName, packName)) {
            return cachedMenuManifest;
        }
        cachedMenuPackName = packName;
        Path p = resolveSafe(packName);
        cachedMenuManifest = ShaderPackDetector.readManifestFromPack(p);
        return cachedMenuManifest;
    }

    private String findOriginalSourceForPatchedName(String patchedPackName) {
        if (patchedPackName == null || !patchedPackName.endsWith(ShaderPackDetector.PATCHED_SUFFIX)) {
            return null;
        }
        String base = patchedPackName.substring(0, patchedPackName.length() - ShaderPackDetector.PATCHED_SUFFIX.length());
        if (base.isBlank()) {
            return null;
        }
        String zipCandidate = base + ".zip";
        Path zipPath = resolveSafe(zipCandidate);
        if (zipPath != null && Files.isRegularFile(zipPath)) {
            return zipCandidate;
        }
        Path dirPath = resolveSafe(base);
        if (dirPath != null && Files.isDirectory(dirPath)) {
            return base;
        }
        return null;
    }

    private static String normalizePackName(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.equalsIgnoreCase("(internal)") || trimmed.equalsIgnoreCase("OFF")) {
            return "";
        }
        return trimmed;
    }

    private boolean advanceSettle(String pack) {
        if (state != State.SETTLING || !Objects.equals(settlingPackName, pack)) {
            if (settleDelayTicks <= 0) {
                state = State.IDLE;
                settlingPackName = null;
                return true;
            }
            state = State.SETTLING;
            settlingPackName = pack;
            settleCountdown = settleDelayTicks;
            return false;
        }
        if (settleCountdown > 0) {
            settleCountdown--;
            return false;
        }
        state = State.IDLE;
        settlingPackName = null;
        return true;
    }

    private void drainPendingStartedNotice() {
        String fam = pendingStartedFamily;
        if (fam != null && !pendingStartedNotified) {
            pendingStartedNotified = true;
            callbacks.onAutoPatchStarted(
                    pendingSourceName != null ? pendingSourceName : "",
                    fam,
                    pendingIsUpgrade
            );
        }
    }

    private void invalidateBrokenManifestCache(String patchedPackName) {
        Path targetDir = resolveSafe(patchedPackName);
        if (targetDir == null || !Files.isDirectory(targetDir)) {
            return;
        }
        PatchManifest m = PatchManifest.readFromDirectory(targetDir);
        if (m != null && m.sourceSha256 != null && !m.sourceSha256.isEmpty()) {
            m.sourceSha256 = "";
            try {
                m.writeToDirectory(targetDir);
            } catch (Throwable ignored) {
            }
        }
    }

    private void launchAsyncJob(
            AsyncJobMode mode,
            Path srcPath,
            Path outDir,
            String srcName,
            String targetName,
            String expectedCurrentPack,
            boolean isUpgrade,
            String knownFamily,
            AnchorPatchEngine.TextureSyntax syntax,
            Path externalRecipesDir
    ) {
        state = State.PATCHING_ASYNC;
        pendingJobMode = mode;
        pendingSourceName = srcName;
        pendingTargetName = targetName;
        pendingExpectedCurrentPack = expectedCurrentPack;
        pendingIsUpgrade = isUpgrade;
        pendingStartedFamily = null;
        pendingStartedNotified = false;

        boolean hasKnownUpgradeFamily = knownFamily != null
                && !knownFamily.isBlank()
                && !"unknown".equalsIgnoreCase(knownFamily);
        if (mode == AsyncJobMode.RECOVER || (mode == AsyncJobMode.UPGRADE && hasKnownUpgradeFamily)) {
            pendingStartedNotified = true;
            callbacks.onAutoPatchStarted(
                    srcName != null ? srcName : "",
                    hasKnownUpgradeFamily ? knownFamily : "",
                    isUpgrade
            );
        }

        AnchorPatchEngine.TextureSyntax effSyntax = syntax != null
                ? syntax : AnchorPatchEngine.TextureSyntax.CUSTOM_TEXTURE;

        pendingPatchFuture = CompletableFuture.supplyAsync(() -> {
            String family = detectFamilySafe(srcPath, srcName);
            if (family == null) {
                return new AsyncTaskResult(AsyncOutcomeKind.UNSUPPORTED, null, null, null);
            }

            if (mode == AsyncJobMode.PATCH_OR_CACHE) {
                PatchManifest existing = Files.isDirectory(outDir) ? PatchManifest.readFromDirectory(outDir) : null;
                boolean hasExternalOverride =
                        PatchRecipe.findExternalOverrideFile(family, externalRecipesDir) != null;
                if (existing != null
                        && existing.isAbiV20OrNewer()
                        && family.equals(existing.packFamily)
                        && effSyntax.name().equalsIgnoreCase(existing.textureSyntax)
                        && !hasExternalOverride) {
                    String currentSha = AnchorPatchEngine.computeSourceSha256(srcPath);
                    if (!currentSha.isEmpty() && currentSha.equals(existing.sourceSha256)) {
                        AnchorPatchEngine.syncShaderSettingsTxt(srcPath, outDir);
                        return new AsyncTaskResult(AsyncOutcomeKind.FAST_CACHE_HIT, family, null, null);
                    }
                }
            }

            // Signal client tick thread right as cache misses so the player sees the patching toast immediately
            pendingStartedFamily = family;

            PatchRecipe recipe = PatchRecipe.loadWithExternalOverride(family, externalRecipesDir);
            AnchorPatchEngine.PatchReport report = AnchorPatchEngine.patch(srcPath, outDir, recipe, effSyntax, false);
            if (report != null && report.success()) {
                return new AsyncTaskResult(AsyncOutcomeKind.PATCHED, family, report, null);
            }
            String errMsg = report != null ? report.summaryError() : "Unknown patch error";
            return new AsyncTaskResult(AsyncOutcomeKind.FAILED, family, report, errMsg);
        }, executor);
    }

    private Path resolveSafe(String childName) {
        if (shaderpacksDir == null || childName == null || childName.isBlank()) {
            return null;
        }
        Path root = shaderpacksDir.toAbsolutePath().normalize();
        Path resolved = root.resolve(childName).normalize();
        return resolved.startsWith(root) ? resolved : null;
    }

    private static String detectFamilySafe(Path srcPath, String packName) {
        boolean isZip = Files.isRegularFile(srcPath) && packName.toLowerCase(Locale.ROOT).endsWith(".zip");
        if (!isZip && !Files.isDirectory(srcPath)) {
            return null;
        }
        return ShaderPackDetector.detectPackFamily(srcPath, isZip, packName);
    }

    static boolean isManualRevertToOriginal(String prevPack, String newPack) {
        if (prevPack == null || newPack == null || newPack.isBlank()) {
            return false;
        }
        if (!prevPack.endsWith(ShaderPackDetector.PATCHED_SUFFIX)) {
            return false;
        }
        String prevBase = prevPack.substring(0, prevPack.length() - ShaderPackDetector.PATCHED_SUFFIX.length());
        String newBase = newPack.toLowerCase(Locale.ROOT).endsWith(".zip")
                ? newPack.substring(0, newPack.length() - 4)
                : newPack;
        return prevBase.equalsIgnoreCase(newBase);
    }
}
