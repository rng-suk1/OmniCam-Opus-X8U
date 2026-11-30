package local.jiege.hook.tilt;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import local.jiege.hook.common.Log;
import local.jiege.hook.common.Symbols;
import local.jiege.hook.modestate.ModeStateSplit;

/**
 * Tilt-shift mode: the saved photo never got the tilt-shift algorithm. The engine takes the capture
 * algorithm list from the preview decision (ApsProcessor.mApsAlgoFlags), which has no tilt-shift node;
 * the list the app builds itself (getAlgoFromApp, which does contain aps_algo_tilt_shift) is only used
 * when there is no decision result. When the request carries a tilt-shift blur, the algorithm is added to
 * the list createMetaItemInfo produced, before the rotate/mirror node.
 *
 * Tilt-shift photos take the plain MFNR chain (tools/patch_tilt_mfnr.py), which asks for an NV12 capture
 * stream. The photo use case this device is configured for (sat_photo_none_yuv_case) has no capture_yuv
 * stream, and the HAL aborts when the request has no link for it. The models that ship tilt-shift use
 * sat_photo_case, so the tilt-shift mode gets that one back.
 */
public final class TiltShiftCapture {
    private static final String TAG = "TiltShift";
    private static final String SDK = "com.oplus.ocs.camera.";
    private static final String TILT_SHIFT = "aps_algo_tilt_shift";
    private static final String ROTATE_MIRROR = "aps_algo_rotate_mirror";
    private static final String CAPTURE_HDR_MODES = "com.oplus.camera.capture.hdr.cap.mode.value";
    private static final String MODE_TILT_SHIFT = "tiltShift";
    private static volatile boolean inTiltShift;

    private TiltShiftCapture() {}

    public static void installCamera(ClassLoader classLoader) {
        Log.guard(TAG, "capture algorithm", () -> hookCaptureList(classLoader));
        Log.guard(TAG, "use case", () -> hookUseCase(classLoader));
        Log.guard(TAG, "disable 10-bit HDR", TiltShiftCapture::hookDisableHdr);
        Log.guard(TAG, "force tiltshift_open for decision", () -> hookDecisionTiltOpen(classLoader));
    }

    /** 移轴模式下强制将决策参数 tiltshift_open 置为 1，确保预览决策命中 PREREQUISITES_TILT_SHIFT_MFNR (ALGO_MFNR 8-bit NV12)。 */
    private static void hookDecisionTiltOpen(ClassLoader classLoader) {
        XposedHelpers.findAndHookMethod(SDK + "consumer.apsAdapter.adapter.ApsParameters$ParameterModel", classLoader,
            "setParameter", SDK + "consumer.apsAdapter.adapter.ApsParameters$Key", Object.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    String cur = ModeStateSplit.currentMode();
                    boolean isTilt = cur != null ? MODE_TILT_SHIFT.equals(cur) : inTiltShift;
                    if (!isTilt || param.args[0] == null) return;
                    String keyStr = String.valueOf(param.args[0]);
                    if (!keyStr.contains("tiltshift_open")) return;
                    Object val = param.args[1];
                    if (val instanceof Integer && ((Integer) val) == 0) {
                        param.args[1] = 1;
                    } else if (val instanceof String && "0".equals(val)) {
                        param.args[1] = "1";
                    } else if (val instanceof Boolean && !((Boolean) val)) {
                        param.args[1] = Boolean.TRUE;
                    }
                }
            });
    }

    /** 移轴算法 aps_algo_tilt_shift 仅支持 8-bit NV12，在移轴模式下关闭 Ultra HDR 10-bit 避免全橙色花屏。 */
    private static void hookDisableHdr() throws Throwable {
        XposedBridge.hookMethod(Symbols.get().method("CameraConfig.list"), new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (!CAPTURE_HDR_MODES.equals(param.args[0]) || !(param.getResult() instanceof List)) return;
                String cur = ModeStateSplit.currentMode();
                boolean isTilt = cur != null ? MODE_TILT_SHIFT.equals(cur) : inTiltShift;
                if (!isTilt) return;
                List<?> modes = (List<?>) param.getResult();
                List<Object> kept = new ArrayList<>(modes);
                boolean removed = kept.remove("common") | kept.remove(MODE_TILT_SHIFT);
                if (removed) {
                    param.setResult(kept);
                    Log.i(TAG, "tilt-shift capture HDR disabled");
                }
            }
        });
    }

    private static void hookUseCase(ClassLoader classLoader) {
        final Class<?> tiltShift = XposedHelpers.findClass(SDK + "producer.mode.TiltShiftPhotoMode", classLoader);
        final Class<?> photoMode = XposedHelpers.findClass(SDK + "producer.mode.PhotoMode", classLoader);
        XposedHelpers.findAndHookMethod(photoMode, "getSurfaceUseCase", String.class, Boolean.TYPE, Float.class,
            new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.hasThrowable()) return;
                    boolean isTilt = tiltShift.isInstance(param.thisObject);
                    inTiltShift = isTilt;
                    if (!isTilt) return;
                    String useCase = (String) param.getResult();
                    String withYuv = "sat_photo_none_yuv_case".equals(useCase) ? "sat_photo_case"
                        : "sat_photo_none_yuv_full_size_case".equals(useCase) ? "sat_photo_full_size_case" : null;
                    if (withYuv == null) {
                        Log.i(TAG, "use case unchanged: " + useCase);
                        return;
                    }
                    param.setResult(withYuv);
                    Log.i(TAG, "use case " + useCase + " -> " + withYuv);
                }
            });
    }

    private static void hookCaptureList(ClassLoader classLoader) {
        Class<?> processor = XposedHelpers.findClass(SDK + "consumer.ApsProcessor", classLoader);
        Class<?> tagClass = XposedHelpers.findClass(SDK + "common.util.CameraRequestTag", classLoader);
        final Object algorithmKey = XposedHelpers.getStaticObjectField(
            XposedHelpers.findClass(SDK + "common.util.ParameterKeys", classLoader), "KEY_CAPTURE_ALGO_LIST");
        XposedHelpers.findAndHookMethod(processor, "createMetaItemInfo", tagClass, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (param.hasThrowable()) return;
                try {
                    Object tag = param.args[0];
                    Object mode = XposedHelpers.getObjectField(tag, "mCaptureMode");
                    boolean tiltOpen = XposedHelpers.getBooleanField(tag, "mbTiltShiftOpen");
                    int blurVal = XposedHelpers.getIntField(tag, "mTiltShiftBlurValue");
                    Object meta = param.getResult();
                    String[] algorithms = (String[]) XposedHelpers.callMethod(meta, "get", algorithmKey);
                    boolean isTiltMode = mode instanceof String && ((String) mode).toLowerCase().contains("tilt");
                    if (tiltOpen || isTiltMode) {
                        Log.i(TAG, "capture meta mode=" + mode + " tiltOpen=" + tiltOpen + " blur=" + blurVal
                            + " algos=" + Arrays.toString(algorithms));
                    }
                    if (algorithms == null) return;
                    List<String> updated = new ArrayList<>(Arrays.asList(algorithms));
                    if (!tiltOpen || blurVal <= 0 || updated.contains(TILT_SHIFT)) return;
                    int insertion = updated.indexOf(ROTATE_MIRROR);
                    updated.add(insertion < 0 ? updated.size() : insertion, TILT_SHIFT);
                    XposedHelpers.callMethod(meta, "setParameter", algorithmKey, (Object) updated.toArray(new String[0]));
                    Log.i(TAG, "tilt-shift capture algorithm added " + updated);
                } catch (Throwable t) { Log.e(TAG, "capture algorithm update failed", t); }
            }
        });
    }
}
