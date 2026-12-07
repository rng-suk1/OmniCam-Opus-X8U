package local.jiege.hook.pop;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import local.jiege.hook.common.Log;
import local.jiege.hook.common.Settings;
import local.jiege.hook.softlight.SoftLight;
import local.jiege.settings.ModuleSettings;

/**
 * POP port: rear POP captures crash the camera when a face is present. The face-base retouch node
 * (aps_algo_facebase_retouch -> libOPAlgoCamAiUnifySkin, calculateMeanSkinColor /
 * fp16Tofp32_neon_accelerate_convert) reads past the POP rear capture buffer (8-bit SDR). Stock
 * X9U has no POP mode, so this combination was never tuned; front POP is unaffected.
 * The node is removed from the capture algorithm list of rear POP requests.
 */
final class PopFaceRetouchGuard {
    private static final String TAG = "PopPort";
    private static final String SDK = "com.oplus.ocs.camera.";
    private static final String FACE_RETOUCH = "aps_algo_facebase_retouch";
    private static final String FILTER_NODE = "aps_algo_filter";
    private static final List<String> AFTER_FILTER = Arrays.asList("aps_algo_eye_enhance", "aps_algo_super_text",
        "aps_algo_starburst", "aps_algo_fish_eye", "aps_algo_rotate_mirror", "aps_algo_tilt_shift", "aps_algo_watermark");

    private PopFaceRetouchGuard() {}

    static void install(ClassLoader classLoader) {
        Class<?> processor = XposedHelpers.findClass(SDK + "consumer.ApsProcessor", classLoader);
        Class<?> tagClass = XposedHelpers.findClass(SDK + "common.util.CameraRequestTag", classLoader);
        final Class<?> paramKeys = XposedHelpers.findClass(SDK + "common.util.ParameterKeys", classLoader);
        final Object algorithmKey = XposedHelpers.getStaticObjectField(paramKeys, "KEY_CAPTURE_ALGO_LIST");
        final Object filterTypeKey = XposedHelpers.getStaticObjectField(paramKeys, "KEY_FILTER_TYPE");
        XposedHelpers.findAndHookMethod(processor, "createMetaItemInfo", tagClass, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    Object tag = param.args[0];
                    Object mode = XposedHelpers.getObjectField(tag, "mCaptureMode");
                    boolean isRetro = (mode instanceof String) && ((String) mode).toLowerCase().contains("retro");
                    boolean fishEye = isRetro && (XposedHelpers.getBooleanField(tag, "mRetroFilterFishEyeEnable")
                            || PopFisheyeSupport.lensRequested());
                    boolean defaultFilter = false;
                    if (fishEye) {
                        XposedHelpers.setBooleanField(tag, "mRetroFilterFishEyeEnable", true);
                        XposedHelpers.setBooleanField(tag, "mbFishEyeEnable", true);
                        boolean filterOpen = XposedHelpers.getBooleanField(tag, "mbFilterOpen");
                        Object filterType = XposedHelpers.getObjectField(tag, "mFilterType");
                        if (!filterOpen || filterType == null || "".equals(filterType) || "default".equals(filterType)) {
                            defaultFilter = true;
                            XposedHelpers.setBooleanField(tag, "mbFilterOpen", true);
                            XposedHelpers.setObjectField(tag, "mFilterType", "natural.cube.rgb.bin");
                        }
                    }
                    SoftLight.nativeSetPopFisheye(fishEye, defaultFilter);
                    boolean popSdr = false;
                    if (isRetro) {
                        try {
                            popSdr = !XposedHelpers.getBooleanField(tag, "mbUltraHdrEnable");
                        } catch (Throwable t) {
                            popSdr = Settings.get(ModuleSettings.POP_SDR_STYLE);
                        }
                    }
                    SoftLight.nativeSetPopSdr(popSdr);
                } catch (Throwable ignored) {}
            }
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (param.hasThrowable()) return;
                Object tag = param.args[0];
                Object mode = XposedHelpers.getObjectField(tag, "mCaptureMode");
                if (!(mode instanceof String) || !((String) mode).toLowerCase().contains("retro")) return;
                Object meta = param.getResult();
                String[] algorithms = (String[]) XposedHelpers.callMethod(meta, "get", algorithmKey);
                if (algorithms == null) return;
                boolean isRear = XposedHelpers.getIntField(tag, "mRearFrontCameraId") == 0;
                boolean fishEye = false;
                try {
                    fishEye = XposedHelpers.getBooleanField(tag, "mRetroFilterFishEyeEnable");
                } catch (Throwable ignored) {}
                List<String> updated = new ArrayList<>(Arrays.asList(algorithms));
                boolean changed = false;
                if (isRear) {
                    Log.i(TAG, "rear POP algorithms " + Arrays.toString(algorithms));
                    if (updated.remove(FACE_RETOUCH)) {
                        changed = true;
                        Log.i(TAG, "rear POP face retouch removed");
                    }
                }
                if (fishEye) {
                    if (!updated.contains(FILTER_NODE)) {
                        int insertion = updated.size();
                        for (int i = 0; i < updated.size(); i++) {
                            if (AFTER_FILTER.contains(updated.get(i))) {
                                insertion = i;
                                break;
                            }
                        }
                        updated.add(insertion, FILTER_NODE);
                        changed = true;
                    }
                    Object curFilter = XposedHelpers.callMethod(meta, "get", filterTypeKey);
                    if (curFilter == null || "".equals(curFilter) || "default".equals(curFilter)) {
                        XposedHelpers.callMethod(meta, "setParameter", filterTypeKey, "natural.cube.rgb.bin");
                        Log.i(TAG, "POP fisheye forced Meishe pass via natural.cube.rgb.bin + Disable Lut Pass");
                    }
                }
                if (changed) {
                    XposedHelpers.callMethod(meta, "setParameter", algorithmKey, (Object) updated.toArray(new String[0]));
                }
            }
        });
    }
}
