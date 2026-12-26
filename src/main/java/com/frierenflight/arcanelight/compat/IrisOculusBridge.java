// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.compat;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/**
 * Decoupled compatibility facade for Iris Shaders ({@code net.irisshaders.iris.*}) on NeoForge 1.21.1,
 * Oculus ({@code net.coderbot.iris.*}) on Forge 1.20.1, and future Vulkan/Aperture pipelines via
 * {@link ShaderPipelineBridge}.
 *
 * <p>Requires zero compile-time Iris/Oculus dependencies and zero internal Mixins. Isolates public
 * {@code IrisApi} v0 queries from internal reflection, and gracefully falls back to an explicit
 * reload-epoch counter if internal pipeline-identity methods change in future Iris versions.
 */
public final class IrisOculusBridge {

    private static final ShaderPipelineBridge DEFAULT_BRIDGE = new IrisOculusReflectionBridge();
    private static volatile ShaderPipelineBridge activeBridge = DEFAULT_BRIDGE;

    private IrisOculusBridge() {}

    /** Registers a custom {@link ShaderPipelineBridge} (e.g., future Aperture/Vulkan adapter or test stub). */
    public static void setBridge(ShaderPipelineBridge bridge) {
        activeBridge = (bridge != null) ? bridge : DEFAULT_BRIDGE;
    }

    public static ShaderPipelineBridge getBridge() {
        return activeBridge;
    }

    public static String getBridgeName() {
        return activeBridge.bridgeName();
    }

    public static boolean isShaderPackInUse() {
        return activeBridge.isShaderPackInUse();
    }

    public static boolean isRenderingShadowPass() {
        return activeBridge.isRenderingShadowPass();
    }

    public static String getActiveShaderPackName() {
        return activeBridge.getActiveShaderPackName();
    }

    public static String getConfiguredShaderPackName() {
        return activeBridge.getConfiguredShaderPackName();
    }

    public static boolean areShadersEnabledInConfig() {
        return activeBridge.areShadersEnabledInConfig();
    }

    public static int getPipelineIdentity() {
        return activeBridge.getPipelineIdentity();
    }

    public static boolean reloadShaderPack() {
        return activeBridge.reloadShaderPack();
    }

    public static boolean selectAndReloadShaderPack(String packName) {
        return activeBridge.selectAndReloadShaderPack(packName);
    }

    public static boolean isPipelineCompiledHealthy() {
        return activeBridge.isPipelineCompiledHealthy();
    }

    public static void onClientTick() {
        activeBridge.onClientTick();
    }

    /**
     * Built-in Iris/Oculus strategy: relies on public {@code IrisApi} v0 for hot-path state flags
     * and isolates legacy internal reflection with a resilient fallback epoch if internal APIs shift.
     */
    private static final class IrisOculusReflectionBridge implements ShaderPipelineBridge {

        private static final String[] IRIS_API_CLASSES = {
                "net.irisshaders.iris.api.v0.IrisApi",
                "net.coderbot.iris.api.v0.IrisApi"
        };
        private static final String[] IRIS_CORE_CLASSES = {
                "net.irisshaders.iris.Iris",
                "net.coderbot.iris.Iris"
        };

        private final boolean apiPresent;
        private final BooleanSupplier shaderActive;
        private final BooleanSupplier shadowPass;

        private boolean coreResolved = false;
        private Method getIrisConfigMethod;
        private Method getShaderPackNameMethod;
        private Method areShadersEnabledMethod;
        private Method setShaderPackNameMethod;
        private Method setShadersEnabledMethod;
        private Method saveConfigMethod;
        private Method getCurrentPackMethod;
        private Method getPipelineManagerMethod;
        private Method getPipelineNullableMethod;
        private Method reloadMethod;
        private int fallbackEpoch = 1;

        IrisOculusReflectionBridge() {
            BooleanSupplier activeFn = findApiBool("isShaderPackInUse");
            BooleanSupplier shadowFn = findApiBool("isRenderingShadowPass");
            this.apiPresent = (activeFn != null);
            this.shaderActive = (activeFn != null) ? activeFn : () -> false;
            this.shadowPass = (shadowFn != null) ? shadowFn : () -> false;
        }

        @Override
        public String bridgeName() {
            return apiPresent ? "IrisApi v0 + Reflection" : "None (Vanilla)";
        }

        @Override
        public boolean isAvailable() {
            return apiPresent;
        }

        @Override
        public boolean isShaderPackInUse() {
            return shaderActive.getAsBoolean();
        }

        @Override
        public boolean isRenderingShadowPass() {
            return shadowPass.getAsBoolean();
        }

        @Override
        public String getActiveShaderPackName() {
            if (!isShaderPackInUse()) {
                return "";
            }
            return getConfiguredShaderPackName();
        }

        @Override
        public String getConfiguredShaderPackName() {
            if (!apiPresent) {
                return "";
            }
            resolveCoreMethods();
            if (getIrisConfigMethod == null) {
                return "";
            }
            try {
                Object cfg = getIrisConfigMethod.invoke(null);
                if (cfg == null) return "";
                if (getShaderPackNameMethod == null) {
                    getShaderPackNameMethod = cfg.getClass().getMethod("getShaderPackName");
                }
                Object raw = getShaderPackNameMethod.invoke(cfg);
                if (raw instanceof Optional<?> opt) {
                    return opt.map(Object::toString).orElse("");
                }
                return raw != null ? raw.toString() : "";
            } catch (Throwable ignored) {
                return "";
            }
        }

        @Override
        public boolean areShadersEnabledInConfig() {
            if (!apiPresent) {
                return false;
            }
            resolveCoreMethods();
            if (getIrisConfigMethod == null) {
                return isShaderPackInUse();
            }
            try {
                Object cfg = getIrisConfigMethod.invoke(null);
                if (cfg == null) return false;
                if (areShadersEnabledMethod == null) {
                    areShadersEnabledMethod = cfg.getClass().getMethod("areShadersEnabled");
                }
                return Boolean.TRUE.equals(areShadersEnabledMethod.invoke(cfg));
            } catch (Throwable ignored) {
                return isShaderPackInUse();
            }
        }

        @Override
        public int getPipelineIdentity() {
            if (!isShaderPackInUse()) {
                return 0;
            }
            resolveCoreMethods();
            if (getPipelineManagerMethod == null) {
                return fallbackEpoch;
            }
            try {
                Object mgr = getPipelineManagerMethod.invoke(null);
                if (mgr == null) return fallbackEpoch;
                if (getPipelineNullableMethod == null) {
                    getPipelineNullableMethod = mgr.getClass().getMethod("getPipelineNullable");
                }
                Object pipeline = getPipelineNullableMethod.invoke(mgr);
                return pipeline != null ? System.identityHashCode(pipeline) : fallbackEpoch;
            } catch (Throwable ignored) {
                return fallbackEpoch;
            }
        }

        @Override
        public boolean reloadShaderPack() {
            resolveCoreMethods();
            if (reloadMethod == null) {
                return false;
            }
            try {
                reloadMethod.invoke(null);
                fallbackEpoch++;
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }

        @Override
        public boolean selectAndReloadShaderPack(String packName) {
            if (packName == null || packName.isBlank()) {
                return false;
            }
            resolveCoreMethods();
            if (getIrisConfigMethod == null || reloadMethod == null) {
                return false;
            }
            String prevPackName = getConfiguredShaderPackName();
            boolean prevShadersEnabled = areShadersEnabledInConfig();
            Object cfg = null;
            boolean configMutated = false;
            try {
                cfg = getIrisConfigMethod.invoke(null);
                if (cfg == null) {
                    return false;
                }
                Class<?> cfgCls = cfg.getClass();
                if (setShaderPackNameMethod == null) {
                    setShaderPackNameMethod = cfgCls.getMethod("setShaderPackName", String.class);
                }
                if (saveConfigMethod == null) {
                    saveConfigMethod = cfgCls.getMethod("save");
                }
                if (setShadersEnabledMethod == null) {
                    try {
                        setShadersEnabledMethod = cfgCls.getMethod("setShadersEnabled", boolean.class);
                    } catch (NoSuchMethodException ignored) {
                    }
                }
                setShaderPackNameMethod.invoke(cfg, packName);
                if (setShadersEnabledMethod != null) {
                    setShadersEnabledMethod.invoke(cfg, Boolean.TRUE);
                }
                saveConfigMethod.invoke(cfg);
                configMutated = true;

                reloadMethod.invoke(null);
                fallbackEpoch++;
                return true;
            } catch (Throwable t) {
                if (configMutated && cfg != null) {
                    try {
                        setShaderPackNameMethod.invoke(cfg, prevPackName != null ? prevPackName : "");
                        if (setShadersEnabledMethod != null) {
                            setShadersEnabledMethod.invoke(cfg, prevShadersEnabled);
                        }
                        saveConfigMethod.invoke(cfg);
                    } catch (Throwable restoreErr) {
                        Throwable rc = unwrapCause(restoreErr);
                        System.err.println("[ArcaneLightBridge] Failed restoring previous Iris/Oculus config after reload error: "
                                + rc.getClass().getSimpleName() + ": " + rc.getMessage());
                    }
                }
                Throwable cause = unwrapCause(t);
                System.err.println("[ArcaneLightBridge] Failed switching Iris/Oculus shader pack to '"
                        + packName + "': " + cause.getClass().getSimpleName() + ": " + cause.getMessage());
                return false;
            }
        }

        @Override
        public boolean isPipelineCompiledHealthy() {
            if (!isShaderPackInUse()) {
                return false;
            }
            resolveCoreMethods();
            try {
                if (getCurrentPackMethod != null) {
                    Object rawPack = getCurrentPackMethod.invoke(null);
                    if (rawPack instanceof Optional<?> opt && opt.isEmpty()) {
                        return false;
                    }
                }
                if (getPipelineManagerMethod != null) {
                    Object mgr = getPipelineManagerMethod.invoke(null);
                    if (mgr == null) {
                        return false;
                    }
                    if (getPipelineNullableMethod == null) {
                        getPipelineNullableMethod = mgr.getClass().getMethod("getPipelineNullable");
                    }
                    Object pipeline = getPipelineNullableMethod.invoke(mgr);
                    if (pipeline == null) {
                        return false;
                    }
                    String simple = pipeline.getClass().getSimpleName().toLowerCase(java.util.Locale.ROOT);
                    if (simple.contains("vanilla")) {
                        return false;
                    }
                }
                return true;
            } catch (Throwable ignored) {
                return isShaderPackInUse();
            }
        }

        @Override
        public void onClientTick() {
            // fallbackEpoch is bumped explicitly on reloadShaderPack() / selectAndReloadShaderPack()
            // to avoid periodic disk/ZIP re-reads in ActivePackDetector when getPipelineManager is unavailable.
        }

        private static Throwable unwrapCause(Throwable t) {
            Throwable cur = t;
            while (cur instanceof InvocationTargetException ite && ite.getCause() != null) {
                cur = ite.getCause();
            }
            return cur;
        }

        private void resolveCoreMethods() {
            if (coreResolved) return;
            coreResolved = true;
            for (String clsName : IRIS_CORE_CLASSES) {
                try {
                    Class<?> irisCls = Class.forName(clsName);
                    try { getIrisConfigMethod = irisCls.getMethod("getIrisConfig"); } catch (NoSuchMethodException ignored) {}
                    try { getCurrentPackMethod = irisCls.getMethod("getCurrentPack"); } catch (NoSuchMethodException ignored) {}
                    try { getPipelineManagerMethod = irisCls.getMethod("getPipelineManager"); } catch (NoSuchMethodException ignored) {}
                    try { reloadMethod = irisCls.getMethod("reload"); } catch (NoSuchMethodException ignored) {}
                    return;
                } catch (ClassNotFoundException ignored) {
                }
            }
        }

        private static BooleanSupplier findApiBool(String methodName) {
            for (String clsName : IRIS_API_CLASSES) {
                try {
                    Class<?> api = Class.forName(clsName);
                    Method getInstance = api.getMethod("getInstance");
                    Method m = api.getMethod(methodName);
                    AtomicReference<Object> cachedInstance = new AtomicReference<>();
                    try {
                        Object initial = getInstance.invoke(null);
                        if (initial != null) {
                            cachedInstance.set(initial);
                        }
                    } catch (Throwable ignored) {
                    }
                    return () -> {
                        try {
                            Object inst = cachedInstance.get();
                            if (inst == null) {
                                inst = getInstance.invoke(null);
                                if (inst != null) {
                                    cachedInstance.compareAndSet(null, inst);
                                }
                            }
                            return inst != null && Boolean.TRUE.equals(m.invoke(inst));
                        } catch (Throwable ignored) {
                            return false;
                        }
                    };
                } catch (Throwable ignored) {
                }
            }
            return null;
        }
    }
}
