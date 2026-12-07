package local.jiege.hook.video;

import android.util.Size;
import android.widget.CompoundButton;
import android.widget.Toast;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import local.jiege.hook.common.Log;

/**
 * X8U (PKJ110) 片门全开（OpenGate）Hook。
 * 放行 OpenGate 支持判断并将 video_size_open_gate 注入视频分辨率列表。
 */
public final class OpenGateX8u {
    private static final String TAG = "OpenGate";
    private static final String PROP = "persist.omnicam.opengate";
    private static final String OPEN_GATE_VALUE = "video_size_open_gate";
    private static final String MASTER_VIDEO_MODE = "rm.e";
    private static final String[] DECISION_NAMES = {"q9.g", "o9.h"};
    private static final String[] VIDEO_MODE_NAMES = {"qm.r0", "qm.w0"};

    private static volatile Class<?> masterVideoMode;
    private static volatile boolean reported;
    private static volatile String lastInjected;
    private static volatile String lastSize;
    private static volatile String lastPreview;
    private static volatile String lastProfile;

    private OpenGateX8u() {}

    public static void installCamera(ClassLoader classLoader) {
        if (!enabled()) {
            Log.i(TAG, "off (persist.omnicam.opengate=0)");
            return;
        }
        try {
            install(classLoader);
        } catch (Throwable t) {
            Log.e(TAG, "open gate unavailable", t);
        }
    }

    private static boolean enabled() {
        return !"0".equals(readProp());
    }

    private static String readProp() {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method get = sp.getMethod("get", String.class, String.class);
            return String.valueOf(get.invoke(null, PROP, "1"));
        } catch (Throwable t) {
            return "1";
        }
    }

    private static Class<?> firstClass(ClassLoader cl, String[] names) throws Throwable {
        Throwable last = null;
        for (String name : names) {
            try {
                return XposedHelpers.findClass(name, cl);
            } catch (Throwable t) {
                last = t;
            }
        }
        if (last != null) throw last;
        throw new ClassNotFoundException(Arrays.toString(names));
    }

    private static String describe(Object obj) {
        try {
            Object res = XposedHelpers.callMethod(obj, "h7");
            return res instanceof String ? (String) res : "?";
        } catch (Throwable t) {
            return "?";
        }
    }

    private static void install(ClassLoader classLoader) throws Throwable {
        Class<?> decision = firstClass(classLoader, DECISION_NAMES);
        masterVideoMode = XposedHelpers.findClass(MASTER_VIDEO_MODE, classLoader);
        Class<?> videoMode = firstClass(classLoader, VIDEO_MODE_NAMES);

        XposedBridge.hookAllMethods(decision, "p", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (!enabled()) return;
                if (!Boolean.FALSE.equals(param.getResult())) return;
                param.setResult(Boolean.TRUE);
                if (!reported) {
                    reported = true;
                    Log.i(TAG, "open gate reported as supported");
                }
            }
        });

        // 放行多镜头 LOG 色彩配置门禁（MasterVideoDecision.m），让 1x/3x/6x 统一支持 LOG
        XposedBridge.hookAllMethods(decision, "m", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (!enabled()) return;
                if (Boolean.FALSE.equals(param.getResult())) {
                    param.setResult(Boolean.TRUE);
                }
            }
        });

        XposedBridge.hookAllMethods(masterVideoMode, "lk", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (!enabled()) return;
                Object res = param.getResult();
                if (!(res instanceof Size)) return;
                Size size = (Size) res;
                String msg = describe(param.thisObject) + " -> " + size.getWidth() + "x" + size.getHeight();
                if (!msg.equals(lastSize)) {
                    lastSize = msg;
                    Log.i(TAG, "clip size " + msg);
                }
            }
        });

        XC_MethodHook previewHook = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (!enabled()) return;
                Object res = param.getResult();
                if (!(res instanceof Size)) return;
                Size size = (Size) res;
                String msg = size.getWidth() + "x" + size.getHeight();
                if (!msg.equals(lastPreview)) {
                    lastPreview = msg;
                    Log.i(TAG, "preview size " + msg);
                }
            }
        };
        XposedBridge.hookAllMethods(masterVideoMode, "ca", previewHook);
        XposedBridge.hookAllMethods(masterVideoMode, "da", previewHook);

        XC_MethodHook profileHook = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (!enabled()) return;
                Object res = param.getResult();
                if (res == null) return;
                try {
                    int w = XposedHelpers.getIntField(res, "videoFrameWidth");
                    int h = XposedHelpers.getIntField(res, "videoFrameHeight");
                    int fps = XposedHelpers.getIntField(res, "videoFrameRate");
                    String msg = w + "x" + h + "@" + fps;
                    if (!msg.equals(lastProfile)) {
                        lastProfile = msg;
                        Log.i(TAG, "recorder profile " + msg);
                    }
                } catch (Throwable ignored) {}
            }
        };
        XposedBridge.hookAllMethods(videoMode, "Sj", profileHook);
        XposedBridge.hookAllMethods(videoMode, "fl", profileHook);

        patchSupportedList(classLoader);
        guardLogDirectOutputSwitch(classLoader);
        guardOpenGateLogConflict(classLoader);
        Log.i(TAG, "open gate hook installed");
    }

    /** 检查专业视频是否开启了 Log 色彩配置。 */
    private static boolean isMasterVideoLogOn(ClassLoader classLoader) {
        try {
            Class<?> dmCls = XposedHelpers.findClassIfExists("com.oplus.camera.data.DataManager", classLoader);
            Class<?> keysCls = XposedHelpers.findClassIfExists("p9.e", classLoader);
            if (dmCls == null || keysCls == null) return false;
            Object dm = XposedHelpers.callStaticMethod(dmCls, "getInstance");
            Object logKey = XposedHelpers.getStaticObjectField(keysCls, "K0");
            return "log".equals(XposedHelpers.callMethod(dm, "b", logKey, "sdr"));
        } catch (Throwable t) {
            return false;
        }
    }

    /** X8U HAL 不支持 PRO_LOG_VIDEO_MODE + 4096x3072 片门全开流组合，双向互斥防止拒流卡死。 */
    private static void guardOpenGateLogConflict(ClassLoader classLoader) {
        try {
            final Class<?> dmCls = XposedHelpers.findClassIfExists("com.oplus.camera.data.DataManager", classLoader);
            final Class<?> keysCls = XposedHelpers.findClassIfExists("p9.e", classLoader);
            final Class<?> keyFactory = XposedHelpers.findClassIfExists("bb.a", classLoader);

            // 1. 兜底：分辨率为片门全开时，同步重置 DataManager 中的 Log 状态并关闭 PRO_LOG_VIDEO_MODE
            XposedBridge.hookAllMethods(masterVideoMode, "vk", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (!Boolean.TRUE.equals(param.getResult())) return;
                    try {
                        Object sizeType = XposedHelpers.callMethod(param.thisObject, "e7");
                        if (OPEN_GATE_VALUE.equals(sizeType)) {
                            if (dmCls != null && keysCls != null) {
                                Object dm = XposedHelpers.callStaticMethod(dmCls, "getInstance");
                                Object logKey = XposedHelpers.getStaticObjectField(keysCls, "K0");
                                XposedHelpers.callMethod(dm, "g", logKey, "sdr");
                            }
                            param.setResult(Boolean.FALSE);
                        }
                    } catch (Throwable ignored) {}
                }
            });

            // 2. 片门全开下用户点击开启 Log 时，自动将分辨率切回 4K，再正常开启 Log
            Class<?> logPresenter = XposedHelpers.findClassIfExists("jh.f", classLoader);
            if (logPresenter != null && dmCls != null && keyFactory != null) {
                XposedBridge.hookAllMethods(logPresenter, "G2", new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.args.length < 2) return;
                        if (!"log".equals(param.args[1])) return;
                        try {
                            Object sizeKey = XposedHelpers.callStaticMethod(keyFactory, "b", "pref_master_video_size_key");
                            Object dm = XposedHelpers.callStaticMethod(dmCls, "getInstance");
                            Object curSize = XposedHelpers.callMethod(dm, "b", sizeKey, "");
                            if (OPEN_GATE_VALUE.equals(curSize)) {
                                XposedHelpers.callMethod(dm, "g", sizeKey, "video_size_4kuhd");
                                Log.i(TAG, "switched OpenGate -> 4K before enabling Log");
                            }
                        } catch (Throwable ignored) {}
                    }
                });
            }
        } catch (Throwable t) {
            Log.e(TAG, "guard open gate log conflict unavailable", t);
        }
    }

    /** X8U 原厂 HAL 不支持 Log LUT 硬件直出，点开“录制效果直出”开关时回弹并弹出提示。 */
    private static void guardLogDirectOutputSwitch(ClassLoader classLoader) {
        try {
            Class<?> listener = XposedHelpers.findClassIfExists("lh.h", classLoader);
            if (listener == null) return;
            XposedBridge.hookAllMethods(listener, "onCheckedChanged", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args.length < 2 || !Boolean.TRUE.equals(param.args[1])) return;
                    if (param.args[0] instanceof CompoundButton) {
                        CompoundButton btn = (CompoundButton) param.args[0];
                        btn.setChecked(false);
                        Toast.makeText(btn.getContext(), "X8U 硬件不支持，只能进行实时预览", Toast.LENGTH_SHORT).show();
                    }
                    param.setResult(null);
                }
            });
        } catch (Throwable t) {
            Log.e(TAG, "guard log direct output switch unavailable", t);
        }
    }

    private static void patchSupportedList(ClassLoader classLoader) {
        try {
            Class<?> settingsConfig = XposedHelpers.findClass(
                    "com.oplus.camera.common.config.CameraSettingsConfig", classLoader);
            XposedBridge.hookAllMethods(settingsConfig, "getSupportedList", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (!enabled()) return;
                    if (param.args.length < 1 || !(param.args[0] instanceof String)) return;
                    String key = (String) param.args[0];
                    if (!key.startsWith("pref_video_size_key")
                            && !key.startsWith("pref_master_video_size_key")) return;
                    if (key.startsWith("pref_master_video_size_key") && isMasterVideoLogOn(classLoader)) return;
                    Object res = param.getResult();
                    if (!(res instanceof List)) return;
                    @SuppressWarnings("unchecked")
                    List<String> list = (List<String>) res;
                    if (list.contains(OPEN_GATE_VALUE)) return;
                    ArrayList<String> updated = new ArrayList<>(list);
                    updated.add(OPEN_GATE_VALUE);
                    param.setResult(updated);
                    String msg = key + " -> " + updated;
                    if (!msg.equals(lastInjected)) {
                        lastInjected = msg;
                        Log.i(TAG, "resolution row " + msg);
                    }
                }
            });
        } catch (Throwable t) {
            Log.e(TAG, "supported list unavailable", t);
        }
    }
}
