package local.jiege.hook.livephoto;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import local.jiege.hook.common.DataStore;
import local.jiege.hook.common.Log;
import local.jiege.hook.common.Settings;
import local.jiege.hook.common.Symbols;
import local.jiege.settings.ModuleSettings;

/**
 * 相机实况照片拍摄时长自定义（3–6 秒，默认 3 秒）与录制中顶部胶囊提示。
 *
 * 自动遍历 CameraConfig 所有含 String 参数且返回 int/long/String 的静态方法，
 * 拦截 com.oplus.camera*.livephoto.video.max.duration 配置键（兼容不同相机版本的混淆名），
 * 并同时拦截 SystemProperties.getLong/getInt("persist.camera.livephoto.durationMax")。
 * 当设定时长大于 3 秒且实况开启时，按下快门在取景器顶部显示「实况录制中，请保持稳定」小胶囊提示。
 */
public final class LivePhotoDuration {
    private static final String TAG = "LivePhotoDuration";
    private static final String CLS_CONFIG = "com.oplus.camera.configure.CameraConfig";
    private static final String CLS_SYSPROP = "android.os.SystemProperties";
    private static final String MAX_SUFFIX = ".livephoto.video.max.duration";
    private static final String PROP_MAX = "persist.camera.livephoto.durationMax";
    private static final String PILL_TAG = "omnicam_live_duration_pill";
    private static final String PILL_TEXT = "实况录制中，请保持稳定";

    private static final int MIN_SEC = 3;
    private static final int MAX_SEC = 6;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile WeakReference<Activity> currentActivity = new WeakReference<>(null);
    private static volatile Object livePhotoKey;
    private static volatile boolean loggedHit;
    private static Runnable pendingHide;

    private LivePhotoDuration() {}

    public static void installCamera(ClassLoader loader) {
        if (!Settings.get(ModuleSettings.LIVE_PHOTO_DURATION_CUSTOM)) return;
        int sec = Math.max(MIN_SEC, Math.min(MAX_SEC, Settings.getInt(ModuleSettings.LIVE_PHOTO_DURATION_SEC)));
        long targetMs = sec * 1000L;

        Log.guard(TAG, "CameraConfig dynamic hooks", () -> hookCameraConfig(loader, targetMs));
        Log.guard(TAG, "SystemProperties.getLong", () ->
            XposedHelpers.findAndHookMethod(CLS_SYSPROP, loader, "getLong", String.class, long.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (PROP_MAX.equals(param.args[0])) {
                        param.setResult(targetMs);
                    }
                }
            }));
        Log.guard(TAG, "SystemProperties.getInt", () ->
            XposedHelpers.findAndHookMethod(CLS_SYSPROP, loader, "getInt", String.class, int.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (PROP_MAX.equals(param.args[0])) {
                        param.setResult((int) targetMs);
                    }
                }
            }));
        if (sec > MIN_SEC) {
            long displayMs = Math.max(1800L, targetMs - 1500L);
            Log.guard(TAG, "live recording pill", () -> installRecordingPill(loader, displayMs));
        }
        Log.i(TAG, "installed, target=" + sec + "s (" + targetMs + "ms)");
    }

    private static void hookCameraConfig(ClassLoader loader, long targetMs) {
        Class<?> configCls = XposedHelpers.findClass(CLS_CONFIG, loader);
        int hooked = 0;
        for (Method m : configCls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers())) continue;
            Class<?> ret = m.getReturnType();
            boolean isInt = ret == int.class || ret == Integer.class;
            boolean isLong = ret == long.class || ret == Long.class;
            boolean isStr = ret == String.class;
            if (!isInt && !isLong && !isStr) continue;
            Class<?>[] params = m.getParameterTypes();
            int strIdx = -1;
            for (int i = 0; i < params.length; i++) {
                if (params[i] == String.class) {
                    strIdx = i;
                    break;
                }
            }
            if (strIdx < 0) continue;
            final int keyIndex = strIdx;
            final String methodName = m.getName();
            XposedBridge.hookMethod(m, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    Object arg = param.args[keyIndex];
                    if (!(arg instanceof String) || !isCameraMaxKey((String) arg)) return;
                    if (!loggedHit) {
                        loggedHit = true;
                        Log.i(TAG, "hit CameraConfig." + methodName + " key=" + arg + " -> " + targetMs);
                    }
                    if (isInt) param.setResult((int) targetMs);
                    else if (isLong) param.setResult(targetMs);
                    else param.setResult(String.valueOf(targetMs));
                }
            });
            hooked++;
        }
        Log.i(TAG, "hooked " + hooked + " CameraConfig methods");
    }

    private static void installRecordingPill(ClassLoader loader, long displayMs) {
        XposedHelpers.findAndHookMethod(Activity.class, "onResume", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (param.thisObject instanceof Activity) {
                    currentActivity = new WeakReference<>((Activity) param.thisObject);
                }
            }
        });
        Symbols symbols = Symbols.get();
        XposedBridge.hookMethod(symbols.method("FilterPresenter.captureRequest"), new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (param.hasThrowable()) return;
                if (!isLivePhotoOn(loader)) return;
                MAIN.post(() -> showPill(displayMs));
            }
        });
    }

    private static boolean isLivePhotoOn(ClassLoader loader) {
        try {
            Symbols symbols = Symbols.get();
            if (livePhotoKey == null) {
                Method factory = symbols.method("DataKeys.prefs");
                Class<?>[] pt = factory.getParameterTypes();
                if (pt.length == 2 && pt[0] == String.class && pt[1] == Class.class) {
                    livePhotoKey = factory.invoke(null, "pref_live_photo_key", String.class);
                } else if (pt.length == 2 && pt[0] == Class.class && pt[1] == String.class) {
                    livePhotoKey = factory.invoke(null, String.class, "pref_live_photo_key");
                }
            }
            if (livePhotoKey == null) return false;
            Object val = DataStore.get(symbols, loader, livePhotoKey, "off");
            return "on".equals(val) || Boolean.TRUE.equals(val);
        } catch (Throwable error) {
            Log.e(TAG, "isLivePhotoOn failed", error);
            return false;
        }
    }

    private static void showPill(long displayMs) {
        Activity act = currentActivity.get();
        if (act == null || act.isFinishing() || act.isDestroyed()) return;
        View decor = act.getWindow() != null ? act.getWindow().getDecorView() : null;
        if (!(decor instanceof ViewGroup)) return;
        ViewGroup root = (ViewGroup) decor;

        View existing = root.findViewWithTag(PILL_TAG);
        if (existing == null) {
            existing = buildPillView(act);
            existing.setTag(PILL_TAG);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            lp.topMargin = dp(act, 108);
            root.addView(existing, lp);
        }

        final View pill = existing;
        if (pendingHide != null) MAIN.removeCallbacks(pendingHide);
        pill.animate().cancel();
        pill.setVisibility(View.VISIBLE);
        pill.setAlpha(0f);
        pill.animate().alpha(1f).setDuration(160).start();

        pendingHide = () -> pill.animate().alpha(0f).setDuration(240).withEndAction(() -> {
            pill.setVisibility(View.GONE);
        }).start();
        MAIN.postDelayed(pendingHide, displayMs);
    }

    private static View buildPillView(Activity act) {
        LinearLayout container = new LinearLayout(act);
        container.setOrientation(LinearLayout.HORIZONTAL);
        container.setGravity(Gravity.CENTER_VERTICAL);
        container.setClickable(false);
        container.setFocusable(false);
        int padH = dp(act, 14);
        int padV = dp(act, 7);
        container.setPadding(padH, padV, padH, padV);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xB8141414);
        bg.setCornerRadius(dp(act, 20));
        bg.setStroke(dp(act, 1), 0x26FFFFFF);
        container.setBackground(bg);

        View dot = new View(act);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(0xFFFFC107);
        dot.setBackground(dotBg);
        int dotSize = dp(act, 7);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dotSize, dotSize);
        dotLp.rightMargin = dp(act, 7);
        container.addView(dot, dotLp);

        TextView label = new TextView(act);
        label.setText(PILL_TEXT);
        label.setTextColor(Color.WHITE);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setIncludeFontPadding(false);
        container.addView(label);
        return container;
    }

    private static int dp(Activity act, int v) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v, act.getResources().getDisplayMetrics()));
    }

    private static boolean isCameraMaxKey(String key) {
        return key != null
            && key.length() > MAX_SUFFIX.length()
            && key.startsWith("com.oplus.camera")
            && key.endsWith(MAX_SUFFIX);
    }
}
