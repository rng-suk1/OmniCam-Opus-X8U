package local.jiege.hook.livephoto;

import android.util.Size;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import local.jiege.hook.common.DataStore;
import local.jiege.hook.common.Log;
import local.jiege.hook.common.Settings;
import local.jiege.hook.common.Symbols;
import local.jiege.settings.ModuleSettings;

/**
 * 拍照模式 & 大师模式 4K 实况照片（4K Live Photo）与 2K/4K 动态热切换。
 *
 * 相机启动时通过 CameraConfig.r("com.oplus.feature.capture.mode.livephoto.size") 获取 ArrayList<Size>
 * 并缓存在静态字段中。本类持有该 ArrayList 引用及原厂 2K 备份，支持在「2K 实况」与「4K 实况」之间
 * 实时原地切换，无需重启相机。
 */
public final class Photo4kLivePhoto {
    private static final String TAG = "Photo4kLive";
    private static final String CAMERA_CONFIG = "com.oplus.camera.configure.CameraConfig";
    private static final String KEY_LIVEPHOTO_SIZE = "com.oplus.feature.capture.mode.livephoto.size";

    /**
     * 前 8 组槽位（0..3 采集流，4..7 实况视频编码输出；严格对齐原厂 90% EIS 标定比例且 16 对齐）：
     * 仅 4:3（槽位 1/5）启用 4K 超清实况（3280x2464 -> 2944x2208）；
     * 1:1 / 16:9 / Full 均保持原厂 2K 标定尺寸，避免 HAL 建流卡死/黑屏及 EIS 比例失配裁切。
     */
    private static final Size[] LIVE_4K_HEAD = {
        new Size(1440, 1440),
        new Size(3280, 2464),
        new Size(2136, 1200),
        new Size(2640, 1200),
        new Size(1296, 1296),
        new Size(2944, 2208),
        new Size(1920, 1080),
        new Size(2384, 1080),
    };

    private static final List<ArrayList<Object>> cachedLists = new ArrayList<>();
    private static Size[] stockHead;
    private static volatile boolean photo4kEnabled;
    private static volatile boolean master4kEnabled;
    private static volatile String currentMode = "common";
    private static volatile ClassLoader cameraLoader;
    private static volatile Object modeKey;

    private Photo4kLivePhoto() {}

    public static void installCamera(ClassLoader loader) {
        cameraLoader = loader;
        photo4kEnabled = Settings.get(ModuleSettings.PHOTO_4K_LIVE_PHOTO);
        master4kEnabled = Settings.get(ModuleSettings.MASTER_4K_LIVE_PHOTO);
        Log.guard(TAG, "4K live photo size hook", () -> installSizeHook(loader));
        Log.guard(TAG, "mode tracker", () -> installModeTracker(loader));
        Log.guard(TAG, "live photo menu bar", () -> LivePhotoMenuBar.install(loader));
    }

    static String currentMode() {
        try {
            ClassLoader cl = cameraLoader;
            if (cl != null) {
                Symbols symbols = Symbols.get();
                if (modeKey == null) {
                    modeKey = DataStore.key(symbols, "Keys.cameraMode", "pref_camera_mode_key");
                }
                if (modeKey != null) {
                    Object m = DataStore.get(symbols, cl, modeKey, currentMode);
                    if (m instanceof String && !((String) m).isEmpty()) {
                        currentMode = (String) m;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return currentMode;
    }

    static boolean isSupportedMode() {
        String m = currentMode();
        return "common".equals(m) || "professional".equals(m);
    }

    /** 检查 OmniCam 设置中是否已为当前模式开启 4K 实况功能。 */
    static boolean is4kAllowedForCurrentMode() {
        String m = currentMode();
        if ("professional".equals(m)) {
            return Settings.get(ModuleSettings.MASTER_4K_LIVE_PHOTO);
        }
        if ("common".equals(m)) {
            return Settings.get(ModuleSettings.PHOTO_4K_LIVE_PHOTO);
        }
        return false;
    }

    static boolean is4kEnabledForCurrentMode() {
        if (!is4kAllowedForCurrentMode()) return false;
        String m = currentMode();
        if ("professional".equals(m)) return master4kEnabled;
        if ("common".equals(m)) return photo4kEnabled;
        return false;
    }

    static void set4kForCurrentMode(boolean enable4k) {
        String m = currentMode();
        if ("professional".equals(m)) {
            master4kEnabled = enable4k;
        } else if ("common".equals(m)) {
            photo4kEnabled = enable4k;
        }
        applySizes(enable4k);
        Log.i(TAG, "mode=" + m + " 4K=" + enable4k);
    }

    private static synchronized void applySizes(boolean use4k) {
        if (stockHead == null) return;
        Size[] target = use4k ? LIVE_4K_HEAD : stockHead;
        for (ArrayList<Object> list : cachedLists) {
            int count = Math.min(target.length, list.size());
            for (int i = 0; i < count; i++) {
                list.set(i, target[i]);
            }
        }
    }

    private static void installModeTracker(ClassLoader loader) {
        Symbols symbols = Symbols.get();
        XposedBridge.hookMethod(symbols.method("ModeSwitch.switch"), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                String to = (String) param.args[1];
                if (to != null && !to.isEmpty()) {
                    currentMode = to;
                    applySizes(is4kEnabledForCurrentMode());
                    Log.i(TAG, "mode switched -> " + to + " 4kAllowed=" + is4kAllowedForCurrentMode());
                }
            }
        });
    }

    private static void installSizeHook(ClassLoader loader) {
        Class<?> cameraConfig = XposedHelpers.findClass(CAMERA_CONFIG, loader);
        int hooked = 0;
        for (Method m : cameraConfig.getDeclaredMethods()) {
            Class<?>[] params = m.getParameterTypes();
            if (params.length != 1 || params[0] != String.class) continue;
            if (m.getReturnType() != ArrayList.class) continue;
            XposedBridge.hookMethod(m, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (!KEY_LIVEPHOTO_SIZE.equals(param.args[0])) return;
                    Object res = param.getResult();
                    if (!(res instanceof ArrayList)) return;
                    @SuppressWarnings("unchecked")
                    ArrayList<Object> list = (ArrayList<Object>) res;
                    if (list.isEmpty() || !(list.get(0) instanceof Size)) return;
                    synchronized (Photo4kLivePhoto.class) {
                        if (stockHead == null) {
                            int n = Math.min(LIVE_4K_HEAD.length, list.size());
                            stockHead = new Size[n];
                            for (int i = 0; i < n; i++) stockHead[i] = (Size) list.get(i);
                        }
                        if (!cachedLists.contains(list)) cachedLists.add(list);
                        applySizes(is4kEnabledForCurrentMode());
                    }
                }
            });
            hooked++;
        }
        Log.i(TAG, "4K live photo hook ready (hooked " + hooked + " ArrayList methods)");
    }
}
