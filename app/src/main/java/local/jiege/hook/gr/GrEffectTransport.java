package local.jiege.hook.gr;

import android.os.Bundle;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import local.jiege.hook.common.Log;
import local.jiege.hook.common.Lut3dInvalidate;
import local.jiege.hook.common.Reflection;
import local.jiege.hook.common.Symbols;
import local.jiege.hook.softlight.SoftLight;

/**
 * GR port: carries the GR image settings (saturation, tone, contrast, clarity, ...) to preview
 * and capture.
 *
 * Preview: the combined-LUT helper is pointed at the GR LMT tree staged by service.sh.
 * Capture: the GR style panel's encoded parameter struct is attached to the capture stage and
 * the SDK request, where the native half (gr_basictone.cpp) and APS read it.
 */
final class GrEffectTransport {
    private static final String TAG = "RicohGrPort";
    private static final String GR_LMT_DIR = "/data/user/0/com.oplus.camera/files/ricoh_gr/lmt";
    private static final String SDK = "com.oplus.ocs.camera.";
    private static final String FILTER_NODE = "aps_algo_filter";
    private static final List<String> AFTER_FILTER = Arrays.asList("aps_algo_eye_enhance", "aps_algo_super_text",
        "aps_algo_starburst", "aps_algo_fish_eye", "aps_algo_rotate_mirror", "aps_algo_tilt_shift", "aps_algo_watermark");
    private static final String[][] GR_FILM_GRAIN = {
        {"KEY_FILTER_GRAIN_TYPE", "2"},
        {"KEY_FILTER_GRAIN_HIGHTLIGHT", "0.85"},
        {"KEY_FILTER_GRAIN_ROUGHNESS", "0.33"},
        {"KEY_FILTER_GRAIN_COLOR_RATIO", "0.7"},
        {"KEY_FILTER_GRAIN_MIDTONES", "0.9"},
        {"KEY_FILTER_GRAIN_SHADOWS", "0.89"},
        {"KEY_FILTER_GRAIN_FINALLY_ENABLE", "true"},
    };

    private GrEffectTransport() {}

    static void install(final ClassLoader classLoader) {
        Symbols symbols = Symbols.get();
        Log.guard(TAG, "GR preview LUT", () -> hookPreviewLut(symbols, classLoader));
        Log.guard(TAG, "GR capture stage", () -> hookCaptureStage(symbols, classLoader));
        Log.guard(TAG, "GR SDK request", () -> hookSdkRequest(symbols, classLoader));
        Log.guard(TAG, "GR APS filter node", () -> hookApsMeta(symbols, classLoader));
    }

    private static void hookPreviewLut(final Symbols symbols, ClassLoader classLoader) {
        final ThreadLocal<Boolean> loadingGrLut = new ThreadLocal<>();
        XposedBridge.hookMethod(symbols.method("Lut3d.load"), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                boolean gr = "gr".equals(param.args[2]);
                // Entering or leaving GR invalidates the cached LUT (index = -1).
                if (gr != "gr".equals(symbols.get("Lut3d.mode", param.thisObject))) {
                    Lut3dInvalidate.now(param.thisObject, param.args);
                }
                loadingGrLut.set(gr);
            }

            @Override protected void afterHookedMethod(MethodHookParam param) {
                loadingGrLut.remove();
            }
        });
        XposedBridge.hookAllMethods(XposedHelpers.findClass("com.oplus.ocs.camera.CombineLutHelper", classLoader), "init",
            new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (Boolean.TRUE.equals(loadingGrLut.get())) param.args[0] = GR_LMT_DIR;
                }
            });
    }

    private static void hookCaptureStage(final Symbols symbols, final ClassLoader classLoader) {
        final Method putBundle = symbols.method("StageRequest.putBundle");
        XposedBridge.hookMethod(symbols.method("GrMode.captureStage"), new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                GrState.currentMode = param.thisObject;
                if (!GrState.isGrMode()) return;
                try {
                    byte[] effect = loadEffectBytes(symbols);
                    if (effect == null || effect.length == 0) {
                        Log.i(TAG, "GR effect encoder unavailable");
                        return;
                    }
                    Object key = XposedHelpers.getStaticObjectField(
                        XposedHelpers.findClass("com.oplus.ocs.camera.CameraParameter", classLoader), "GR_MODE_PARAM");
                    Object request = symbols.get("Stage.request", param.args[0]);
                    if (request == null) {
                        Log.i(TAG, "GR capture stage has no request builder");
                        return;
                    }
                    putBundle.invoke(request, key, effectBundle(effect));
                } catch (Throwable error) {
                    Log.e(TAG, "GR effect stage attach failed", error);
                }
            }
        });
    }

    private static void hookSdkRequest(final Symbols symbols, final ClassLoader classLoader) {
        Class<?> grCapMode = XposedHelpers.findClass("com.oplus.ocs.camera.producer.mode.GRCapMode", classLoader);
        XposedBridge.hookAllMethods(grCapMode, "updateCaptureRequestTag", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args.length != 3 || !GrState.isGrMode()) return;
                try {
                    Object builder = param.args[0];
                    Object key = XposedHelpers.getStaticObjectField(
                        XposedHelpers.findClass("com.oplus.ocs.camera.metadata.UPreviewKeys", classLoader), "KEY_GR_MODE_PARAM");
                    if (Boolean.TRUE.equals(XposedHelpers.callMethod(builder, "containCustomKey", key))) return;
                    byte[] effect = loadEffectBytes(symbols);
                    if (effect != null && effect.length != 0) XposedHelpers.callMethod(builder, "set", key, effectBundle(effect));
                } catch (Throwable error) {
                    Log.e(TAG, "GR effect request injection failed", error);
                }
            }

            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (param.args.length != 3 || !GrState.isGrMode()) return;
                try {
                    Object tag = param.args[1];
                    Object current = XposedHelpers.getObjectField(tag, "mGrEffectParam");
                    if (current != null && XposedHelpers.callMethod(current, "getGrEffectParams") != null) return;
                    byte[] effect = loadEffectBytes(symbols);
                    if (effect == null || effect.length == 0) return;
                    Object holder = XposedHelpers.newInstance(XposedHelpers.findClass(
                        "com.oplus.ocs.camera.consumer.apsAdapter.adapter.GrEffectParam", classLoader));
                    XposedHelpers.callMethod(holder, "setGrEffectParams", new Class<?>[] {byte[].class}, effect);
                    XposedHelpers.setObjectField(tag, "mGrEffectParam", holder);
                } catch (Throwable error) {
                    Log.e(TAG, "GR effect request tag attach failed", error);
                }
            }
        });
    }

    private static void hookApsMeta(final Symbols symbols, ClassLoader classLoader) {
        final Class<?> keyClass = XposedHelpers.findClass(SDK + "common.util.ParameterKeys", classLoader);
        final Object algorithmKey = XposedHelpers.getStaticObjectField(keyClass, "KEY_CAPTURE_ALGO_LIST");
        final Object filterTypeKey = XposedHelpers.getStaticObjectField(keyClass, "KEY_FILTER_TYPE");
        XposedHelpers.findAndHookMethod(SDK + "consumer.ApsProcessor", classLoader, "createMetaItemInfo",
            SDK + "common.util.CameraRequestTag", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.hasThrowable() || !GrState.isGrMode()) return;
                    try {
                        Object meta = param.getResult();
                        if (meta == null) return;
                        String[] algorithms = (String[]) XposedHelpers.callMethod(meta, "get", algorithmKey);
                        if (algorithms == null) return;
                        List<String> updated = new ArrayList<>(Arrays.asList(algorithms));
                        boolean injected = false;
                        if (!updated.contains(FILTER_NODE)) {
                            int insertion = updated.size();
                            for (int i = 0; i < updated.size(); i++) {
                                if (AFTER_FILTER.contains(updated.get(i))) {
                                    insertion = i;
                                    break;
                                }
                            }
                            updated.add(insertion, FILTER_NODE);
                            XposedHelpers.callMethod(meta, "setParameter", algorithmKey, (Object) updated.toArray(new String[0]));
                            if (XposedHelpers.callMethod(meta, "get", filterTypeKey) == null) {
                                XposedHelpers.callMethod(meta, "setParameter", filterTypeKey, "");
                            }
                            injected = true;
                        }
                        byte[] effect = loadEffectBytes(symbols);
                        if (effect != null && effect.length >= 52) {
                            ByteBuffer bb = ByteBuffer.wrap(effect).order(ByteOrder.LITTLE_ENDIAN);
                            float particleAmount = bb.getFloat(44);
                            float particleSize = bb.getFloat(48);
                            Object filterType = XposedHelpers.callMethod(meta, "get", filterTypeKey);
                            boolean isBw = filterType != null && filterType.toString().contains("bw");
                            SoftLight.syncGrGrain(particleAmount, particleSize, isBw);
                            if (particleAmount > 0.0f) {
                                Log.i(TAG, "GR capture GPU grain synced: particle=" + particleAmount + "/" + particleSize + " bw=" + isBw);
                            }
                        } else {
                            SoftLight.syncGrGrain(0.0f, 0.0f, false);
                        }
                    } catch (Throwable error) {
                        Log.e(TAG, "GR APS filter node injection failed", error);
                    }
                }
            });
    }

    private static Bundle effectBundle(byte[] effect) {
        Bundle bundle = new Bundle();
        bundle.putByteArray("gr.effect.params", effect);
        return bundle;
    }

    /** Encodes the GR style panel state or, if the panel is absent, the default effect table. */
    private static byte[] loadEffectBytes(Symbols symbols) throws Throwable {
        Object presenter = GrModeHooks.captureParams(symbols);
        if (presenter == null) return null;
        Object panel = Reflection.findFieldByType(presenter, symbols.cls("GrStylePanel").getName());
        if (panel != null) return structBytes(symbols, symbols.call("GrStylePanel.effect", panel));
        Class<?> tableType = symbols.cls("GrEffectTable");
        Object table = Reflection.findFieldByType(presenter, tableType.getName());
        if (table == null) table = XposedHelpers.newInstance(tableType);
        return structBytes(symbols, XposedHelpers.newInstance(symbols.cls("GrEffect"), table));
    }

    private static byte[] structBytes(Symbols symbols, Object effect) throws Throwable {
        Object table = symbols.call("GrEffect.table", effect);
        ByteBuffer buffer = ((ByteBuffer) symbols.call("GrEffectTable.buffer", table)).duplicate();
        buffer.clear();
        byte[] bytes = new byte[buffer.remaining()];
        buffer.get(bytes);
        return bytes;
    }
}
