package local.jiege.hook.livephoto;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import local.jiege.hook.common.Log;

/**
 * 顶栏实况图标横向展开菜单（像素级对齐大师模式原生「格式」展开条）：
 * 全宽纯黑底遮盖顶栏 + 左右 16dp 边距的深灰圆角胶囊 + 左侧灰色标题「实况」+ 右侧等宽「关闭 / 2K / 4K」。
 */
final class LivePhotoMenuBar {
    private static final String TAG = "LivePhotoMenu";
    private static final int COLOR_ACCENT = 0xFFF08A28;
    private static final int COLOR_TITLE = 0x8CFFFFFF;
    private static final int COLOR_TEXT = 0xFFFFFFFF;
    private static final int COLOR_OUTER_BG = 0xFF000000;
    private static final int COLOR_PILL_BG = 0xFF1A1A1A;

    private static volatile boolean bypassClick;
    private static PopupWindow activePopup;
    private static volatile int idLiveOn;
    private static volatile int idMenuLiveOn;
    private static volatile int idLiveOn4k;
    private static volatile boolean idsResolved;

    private LivePhotoMenuBar() {}

    static void install(ClassLoader loader) {
        XposedHelpers.findAndHookMethod(View.class, "performClick", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (bypassClick) return;
                if (!Photo4kLivePhoto.is4kAllowedForCurrentMode()) return;
                View view = (View) param.thisObject;
                if (!isTopBarLivePhotoButton(view)) return;
                param.setResult(Boolean.TRUE);
                view.post(() -> togglePopup(view));
            }
        });
        // 普通拍照与大师模式开启 4K 实况时，将顶栏实况图标替换为原厂超清模式的 live_photo_on_4k
        XC_MethodHook iconHook = new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (!Photo4kLivePhoto.isSupportedMode() || !Photo4kLivePhoto.is4kEnabledForCurrentMode()) return;
                int resId = (Integer) param.args[0];
                if (resId == 0) return;
                Resources res = param.thisObject instanceof Resources
                    ? (Resources) param.thisObject
                    : ((View) param.thisObject).getResources();
                resolveIconIds(res);
                if (idLiveOn4k != 0 && (resId == idLiveOn || resId == idMenuLiveOn)) {
                    param.args[0] = idLiveOn4k;
                }
            }
        };
        XposedHelpers.findAndHookMethod(ImageView.class, "setImageResource", int.class, iconHook);
        XposedHelpers.findAndHookMethod(Resources.class, "getDrawable", int.class, Resources.Theme.class, iconHook);
        Log.i(TAG, "top-bar live photo horizontal menu and 4K icon hook installed");
    }

    private static void resolveIconIds(Resources res) {
        if (idsResolved || res == null) return;
        idsResolved = true;
        idLiveOn = res.getIdentifier("live_photo_on", "drawable", "com.oplus.camera");
        idMenuLiveOn = res.getIdentifier("menu_live_photo_on", "drawable", "com.oplus.camera");
        idLiveOn4k = res.getIdentifier("live_photo_on_4k", "drawable", "com.oplus.camera");
        Log.i(TAG, String.format("icon ids: on=0x%x menuOn=0x%x on4k=0x%x", idLiveOn, idMenuLiveOn, idLiveOn4k));
    }

    private static boolean isTopBarLivePhotoButton(View view) {
        if (view == null || !view.isShown()) return false;
        CharSequence desc = view.getContentDescription();
        if (desc == null) return false;
        String text = desc.toString();
        if (!text.contains("实况") && !text.contains("Live") && !text.contains("live")) return false;
        int[] loc = new int[2];
        view.getLocationOnScreen(loc);
        int screenH = view.getResources().getDisplayMetrics().heightPixels;
        return loc[1] >= 0 && loc[1] < screenH / 5;
    }

    private static boolean isCurrentlyOn(View button) {
        CharSequence desc = button.getContentDescription();
        if (desc != null) {
            String s = desc.toString();
            if (s.contains("开") || s.contains("On") || s.contains("on")) return true;
            if (s.contains("关") || s.contains("Off") || s.contains("off")) return false;
        }
        return button.isSelected();
    }

    private static void togglePopup(View anchor) {
        if (activePopup != null && activePopup.isShowing()) {
            activePopup.dismiss();
            activePopup = null;
            return;
        }
        Context ctx = anchor.getContext();
        float density = ctx.getResources().getDisplayMetrics().density;
        int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
        int[] loc = new int[2];
        anchor.getLocationOnScreen(loc);

        int pillH = Math.round(40 * density);
        int outerH = Math.max(anchor.getHeight(), Math.round(48 * density));
        int marginH = Math.round(16 * density);
        int barY = loc[1] + (anchor.getHeight() - outerH) / 2;

        // 外层全宽纯黑底，彻底覆盖原顶栏图标
        FrameLayout root = new FrameLayout(ctx);
        root.setBackgroundColor(COLOR_OUTER_BG);

        // 内层深灰全圆角胶囊（对齐原生「格式」展开条）
        LinearLayout pill = new LinearLayout(ctx);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(Math.round(18 * density), 0, Math.round(10 * density), 0);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(COLOR_PILL_BG);
        pillBg.setCornerRadius(pillH / 2f);
        pill.setBackground(pillBg);

        // 左侧灰色标题「实况」
        TextView title = new TextView(ctx);
        title.setText("实况");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        title.setTextColor(COLOR_TITLE);
        title.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, pillH);
        titleLp.rightMargin = Math.round(12 * density);
        pill.addView(title, titleLp);

        boolean currentlyOn = isCurrentlyOn(anchor);
        boolean currently4k = currentlyOn && Photo4kLivePhoto.is4kEnabledForCurrentMode();
        int currentChoice = !currentlyOn ? 0 : (currently4k ? 2 : 1);

        String[] labels = {"关闭", "2K", "4K"};
        for (int i = 0; i < labels.length; i++) {
            final int choice = i;
            TextView item = new TextView(ctx);
            item.setText(labels[i]);
            item.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            item.setTypeface(Typeface.DEFAULT_BOLD);
            item.setTextColor(choice == currentChoice ? COLOR_ACCENT : COLOR_TEXT);
            item.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, pillH, 1f);
            item.setOnClickListener(v -> {
                if (activePopup != null) {
                    activePopup.dismiss();
                    activePopup = null;
                }
                applyChoice(anchor, currentlyOn, choice);
            });
            pill.addView(item, lp);
        }

        FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(
            screenW - marginH * 2, pillH, Gravity.CENTER);
        root.addView(pill, pillLp);

        pill.setAlpha(0f);
        pill.setScaleX(0.88f);
        pill.animate()
            .alpha(1f)
            .scaleX(1f)
            .setDuration(160)
            .setInterpolator(new DecelerateInterpolator())
            .start();

        PopupWindow popup = new PopupWindow(root, screenW, outerH, true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setOutsideTouchable(true);
        popup.showAtLocation(anchor, Gravity.NO_GRAVITY, 0, Math.max(0, barY));
        activePopup = popup;
    }

    private static void applyChoice(View anchor, boolean currentlyOn, int choice) {
        if (choice == 0) {
            if (currentlyOn) clickRaw(anchor);
        } else {
            boolean want4k = (choice == 2);
            boolean prev4k = Photo4kLivePhoto.is4kEnabledForCurrentMode();
            Photo4kLivePhoto.set4kForCurrentMode(want4k);
            if (!currentlyOn) {
                clickRaw(anchor);
                if (prev4k != want4k) {
                    recreateCamera(anchor, 120);
                }
            } else if (prev4k != want4k) {
                // 2K <-> 4K 切换时重建 Activity 以强制重建 Camera2 CaptureSession，避免采集流与编码尺寸错配导致大裁切
                recreateCamera(anchor, 0);
            }
        }
    }

    private static void recreateCamera(View anchor, long delayMs) {
        Activity act = findActivity(anchor.getContext());
        if (act != null && !act.isFinishing() && !act.isDestroyed()) {
            Runnable task = () -> {
                if (!act.isFinishing() && !act.isDestroyed()) {
                    Log.i(TAG, "recreate camera activity to rebuild live photo session");
                    act.recreate();
                }
            };
            if (delayMs > 0) anchor.postDelayed(task, delayMs);
            else anchor.post(task);
        } else {
            clickRaw(anchor);
            anchor.postDelayed(() -> clickRaw(anchor), 160);
        }
    }

    private static Activity findActivity(Context ctx) {
        while (ctx instanceof ContextWrapper) {
            if (ctx instanceof Activity) return (Activity) ctx;
            ctx = ((ContextWrapper) ctx).getBaseContext();
        }
        return null;
    }

    private static void clickRaw(View view) {
        bypassClick = true;
        try {
            view.performClick();
        } finally {
            bypassClick = false;
        }
    }
}
