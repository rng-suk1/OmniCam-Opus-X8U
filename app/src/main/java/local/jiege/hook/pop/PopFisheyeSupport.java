package local.jiege.hook.pop;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import local.jiege.hook.common.Log;

/**
 * POP 鱼眼镜头支持：
 * - 追踪美摄预览 SDK 的鱼眼开关状态（MS_EFFECT_PARAM_ID_FISH_EYE_ENABLE）；
 * - 在 APS 拍照请求与元数据中注入 mRetroFilterFishEyeEnable / mbFishEyeEnable、
 *   KEY_RETRO_FISH_EYE_ENABLE 与 RETRO_CCD_FISHEYE_OPEN；
 * - 当 persist.omnicam.aura.fisheye=0 时隐藏鱼眼入口。
 */
final class PopFisheyeSupport {
    private static final String TAG = "PopFisheye";
    private static final String PROP = "persist.omnicam.aura.fisheye";
    private static final String CAMERA_CONFIG = "com.oplus.camera.configure.CameraConfig";
    private static final String APS_PROCESSOR = "com.oplus.ocs.camera.consumer.ApsProcessor";
    private static final String REQUEST_TAG = "com.oplus.ocs.camera.common.util.CameraRequestTag";
    private static final String PARAM_KEYS = "com.oplus.ocs.camera.common.util.ParameterKeys";
    private static final String FILTER_KEYS =
            "com.oplus.ocs.camera.ipusdk.processunit.filter.key.FilterProcessKeySDK";
    private static final String MS_UTILS = "com.meicam.effect.sdk.MsEffectSdkContextUtils";
    private static final String MS_PARAM = "com.meicam.effect.sdk.SMsEffectParam";

    private static final Set<String> LOGGED = Collections.synchronizedSet(new HashSet<>());
    private static volatile Object fisheyeParamId;
    private static volatile boolean lensOn;

    private PopFisheyeSupport() {}

    static void install(ClassLoader classLoader) {
        Log.guard(TAG, "fish-eye lens", () -> {
            if ("0".equals(readProp())) {
                installHide(classLoader);
                return;
            }
            installEffectBridge(classLoader);
            installCapture(classLoader);
        });
    }

    static boolean lensRequested() {
        return lensOn && !"0".equals(readProp());
    }

    private static String readProp() {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method get = sp.getMethod("get", String.class, String.class);
            return String.valueOf(get.invoke(null, PROP, "1")).trim();
        } catch (Throwable t) {
            return "1";
        }
    }

    private static void installHide(ClassLoader classLoader) {
        try {
            Class<?> cfg = XposedHelpers.findClass(CAMERA_CONFIG, classLoader);
            XC_MethodHook hideHook = new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length < 1) return;
                    String key = String.valueOf(param.args[0]);
                    if (key.contains("fish_eye") || key.contains("fisheye")) {
                        param.setResult(Boolean.FALSE);
                    }
                }
            };
            XposedBridge.hookAllMethods(cfg, "getConfigBooleanValue", hideHook);
            XposedBridge.hookAllMethods(cfg, "d", hideHook);
            Log.i(TAG, "fish-eye entry hidden (persist.omnicam.aura.fisheye=0)");
        } catch (Throwable t) {
            Log.e(TAG, "hide fish-eye failed", t);
        }
    }

    private static void installEffectBridge(ClassLoader classLoader) {
        try {
            Class<?> paramCls = XposedHelpers.findClass(MS_PARAM, classLoader);
            fisheyeParamId = XposedHelpers.getStaticObjectField(
                    paramCls, "MS_EFFECT_PARAM_ID_FISH_EYE_ENABLE");
            Log.i(TAG, "renderer switch id = " + fisheyeParamId);

            Class<?> utils = XposedHelpers.findClass(MS_UTILS, classLoader);
            XposedBridge.hookAllMethods(utils, "MsSetEffectBooleanValue", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length < 2 || fisheyeParamId == null) return;
                    for (int i = 0; i < param.args.length - 1; i++) {
                        if (fisheyeParamId.equals(param.args[i])
                                && param.args[i + 1] instanceof Boolean) {
                            lensOn = (Boolean) param.args[i + 1];
                            break;
                        }
                    }
                }
            });
        } catch (Throwable t) {
            Log.e(TAG, "renderer bridge unavailable", t);
        }
    }

    private static void installCapture(ClassLoader classLoader) {
        try {
            Class<?> tagCls = XposedHelpers.findClass(REQUEST_TAG, classLoader);
            XposedHelpers.findAndHookMethod(APS_PROCESSOR, classLoader,
                    "createMetaItemInfo", tagCls, new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam param) {
                            if (!lensRequested() || param.args.length < 1 || param.args[0] == null) {
                                return;
                            }
                            try {
                                XposedHelpers.setBooleanField(
                                        param.args[0], "mRetroFilterFishEyeEnable", true);
                                XposedHelpers.setBooleanField(
                                        param.args[0], "mbFishEyeEnable", true);
                                if (LOGGED.add("tag")) {
                                    Log.i(TAG, "capture tag carries mRetroFilterFishEyeEnable/mbFishEyeEnable");
                                }
                            } catch (Throwable ignored) {}
                        }

                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            if (param.hasThrowable() || !lensRequested()) return;
                            Object meta = param.getResult();
                            if (meta == null) return;
                            try {
                                Class<?> pKeys = XposedHelpers.findClass(PARAM_KEYS, classLoader);
                                Object key = XposedHelpers.getStaticObjectField(
                                        pKeys, "KEY_RETRO_FISH_EYE_ENABLE");
                                XposedHelpers.callMethod(meta, "setParameter", key, Boolean.TRUE);
                                if (LOGGED.add("capture")) {
                                    Log.i(TAG, "capture metadata carries KEY_RETRO_FISH_EYE_ENABLE = true");
                                }
                            } catch (Throwable t) {
                                if (LOGGED.add("captureError")) {
                                    Log.e(TAG, "capture flag failed", t);
                                }
                            }
                            try {
                                Class<?> fKeys = XposedHelpers.findClass(FILTER_KEYS, classLoader);
                                Object ccdKey = XposedHelpers.getStaticObjectField(
                                        fKeys, "RETRO_CCD_FISHEYE_OPEN");
                                XposedHelpers.callMethod(meta, "setParameter", ccdKey, Boolean.TRUE);
                                if (LOGGED.add("ccd")) {
                                    Log.i(TAG, "capture request carries RETRO_CCD_FISHEYE_OPEN = true");
                                }
                            } catch (Throwable t) {
                                if (LOGGED.add("ccdError")) {
                                    Log.e(TAG, "ccd fisheye key failed", t);
                                }
                            }
                        }
                    });
        } catch (Throwable t) {
            Log.e(TAG, "capture hook unavailable", t);
        }
    }
}
