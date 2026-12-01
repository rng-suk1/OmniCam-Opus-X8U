package local.jiege.hook.capture;

import android.hardware.HardwareBuffer;
import android.os.ParcelFileDescriptor;
import android.system.Os;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.io.FileDescriptor;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import local.jiege.hook.common.Log;
import local.jiege.hook.common.ModeName;
import local.jiege.hook.common.PhotoRecipe;
import local.jiege.hook.common.Settings;
import local.jiege.hook.common.Symbols;
import local.jiege.hook.filters.FilterLabels;
import local.jiege.hook.filters.FilterScope;
import local.jiege.hook.mastercolor.MasterColor;
import local.jiege.settings.LaunchModes;
import local.jiege.settings.MasterStyle;
import local.jiege.settings.MasterStyles;
import local.jiege.settings.ModuleSettings;

/**
 * 相机侧拍摄配方采集与写入：
 * 1. Java EXIF 路径：在 OplusExifInterface 写入 EXIF 时注入 TAG_USER_COMMENT；
 * 2. Native 直出 JPEG 路径（含 MPF/UltraHDR）：在 FormatConverter.writeHardwareBufferToFile 完成后
 *    于文件末尾无损追加配方标记，不改变头部偏移。
 */
public final class RecipeExifWriter {
    private static final String TAG = "RecipeExifWriter";
    private static final String EXIF = "com.oplus.exif.OplusExifInterface";

    private static volatile String lastMode;
    private static volatile String lastFilter;

    private RecipeExifWriter() {}

    public static void installCamera(ClassLoader classLoader) {
        Log.guard(TAG, "capture state trackers", () -> hookStateTrackers());
        Log.guard(TAG, "EXIF user comment", () -> hookExifWrite(classLoader));
        Log.guard(TAG, "hardware buffer trailer", () -> hookHardwareBufferWrite(classLoader));
    }

    private static void hookStateTrackers() {
        final Symbols symbols = Symbols.get();
        // 跟踪模式切换（确保进入普通、理光 GR、POP 等任意模式都能准确记录）
        Log.guard(TAG, "track mode switch", () -> XposedBridge.hookMethod(symbols.method("ModeSwitch.switch"), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                Object to = param.args.length > 1 ? param.args[1] : null;
                if (to instanceof String && !((String) to).isEmpty()) {
                    if (!to.equals(lastMode)) {
                        lastMode = (String) to;
                        lastFilter = null;
                    }
                }
            }
        }));
        // 跟踪当前拍摄模式（与 SoftLight 复用同一组生命周期钩子）
        for (String stage : new String[] {"FilterPresenter.apply", "FilterPresenter.captureRequest"}) {
            Log.guard(TAG, "track mode at " + stage, () -> XposedBridge.hookMethod(symbols.method(stage), new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                    Object mode = symbols.get("FeaturePresenter.modeName", param.thisObject);
                    if (mode instanceof String && !((String) mode).isEmpty()) {
                        lastMode = (String) mode;
                    }
                }
            }));
        }
        // 跟踪当前滤镜/预设名称
        Log.guard(TAG, "track filter name", () -> XposedBridge.hookMethod(symbols.method("Card.layout"), new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                try {
                    Object model = symbols.get("Card.mode", param.thisObject);
                    if (model == null) return;
                    String mode = ModeName.of(model);
                    if (mode != null && !mode.isEmpty()) lastMode = mode;
                    String type = (String) symbols.call("ModeUi.filterType", model);
                    if (type == null || type.isEmpty() || "default".equalsIgnoreCase(type) || "none".equalsIgnoreCase(type)) {
                        lastFilter = null;
                    } else {
                        FilterScope scope = FilterScope.ofMode(mode);
                        String title = FilterLabels.titleFor(scope, type);
                        lastFilter = (title != null && !title.isEmpty()) ? title : type;
                    }
                } catch (Throwable ignored) {
                }
            }
        }));
    }

    private static void hookExifWrite(ClassLoader classLoader) {
        final Class<?> exif = XposedHelpers.findClass(EXIF, classLoader);
        final int tagUserComment = XposedHelpers.getStaticIntField(exif, "TAG_USER_COMMENT");
        XC_MethodHook beforeWrite = new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (!Settings.get(ModuleSettings.PHOTO_RECIPE_EXIF)) return;
                try {
                    PhotoRecipe recipe = buildCurrentRecipe();
                    if (recipe.isEmpty()) return;
                    String encoded = recipe.encode();
                    if (encoded.isEmpty()) return;
                    Object tag = XposedHelpers.callMethod(param.thisObject, "buildTag", tagUserComment, (Object) encoded);
                    if (tag != null) {
                        XposedHelpers.callMethod(param.thisObject, "setTag", tag);
                        Log.i(TAG, "EXIF UserComment: " + encoded);
                    }
                } catch (Throwable error) {
                    Log.e(TAG, "EXIF UserComment write failed", error);
                }
            }
        };
        XposedBridge.hookAllMethods(exif, "writeExif", beforeWrite);
        XposedBridge.hookAllMethods(exif, "rewriteExif", beforeWrite);
        XposedBridge.hookAllMethods(exif, "forceRewriteExif", beforeWrite);
        Log.i(TAG, "EXIF recipe hook installed");
    }

    private static void hookHardwareBufferWrite(ClassLoader classLoader) {
        XposedHelpers.findAndHookMethod("com.oplus.camera.jni.FormatConverter", classLoader,
            "writeHardwareBufferToFile", HardwareBuffer.class, int.class, long.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (!Settings.get(ModuleSettings.PHOTO_RECIPE_EXIF)) return;
                    try {
                        param.setObjectExtra("recipe_fd", ParcelFileDescriptor.fromFd((Integer) param.args[1]));
                    } catch (Throwable error) {
                        Log.e(TAG, "dup fd for recipe trailer failed", error);
                    }
                }

                @Override protected void afterHookedMethod(MethodHookParam param) {
                    ParcelFileDescriptor pfd = (ParcelFileDescriptor) param.getObjectExtra("recipe_fd");
                    if (pfd == null) return;
                    try (pfd) {
                        if (!Boolean.TRUE.equals(param.getResult())) return;
                        FileDescriptor fd = pfd.getFileDescriptor();
                        long size = Os.fstat(fd).st_size;
                        String grFilter = "gr".equals(lastMode) && lastFilter == null ? detectGrFilterFromTail(fd, size) : null;
                        PhotoRecipe recipe = buildCurrentRecipe(grFilter);
                        if (recipe.isEmpty()) return;
                        String encoded = recipe.encode();
                        if (encoded.isEmpty()) return;
                        if (injectIntoJxrsTrailer(fd, size, encoded)) {
                            Log.i(TAG, "injected recipe into jxrs trailer: " + encoded);
                        } else {
                            byte[] trailer = ("\n" + encoded + "\n").getBytes(StandardCharsets.UTF_8);
                            writeAllAt(fd, trailer, size);
                            Log.i(TAG, "appended recipe trailer: " + encoded);
                        }
                    } catch (Throwable error) {
                        Log.e(TAG, "append recipe trailer failed", error);
                    }
                }
            });
        Log.i(TAG, "hardware buffer recipe hook installed");
    }

    /**
     * 若文件末尾存在 Oplus jxrs 扩展容器（可逆水印/滤镜还原/实况等依赖该尾标），
     * 则将配方作为标准 JSON 条目注入 jxrs 目录表内，保持 jsonStart 与所有原有条目 offset 不变，
     * 并更新末尾 jxrs + metaLen，避免破坏相册去除水印等功能。
     */
    private static boolean injectIntoJxrsTrailer(FileDescriptor fd, long size, String encoded) {
        try {
            if (size < 11L) return false;
            byte[] tail = new byte[8];
            if (readAllAt(fd, tail, size - 8L) != 8) return false;
            if (tail[0] != 'j' || tail[1] != 'x' || tail[2] != 'r' || tail[3] != 's') {
                return false;
            }
            int metaLen = (tail[4] & 0xFF)
                | ((tail[5] & 0xFF) << 8)
                | ((tail[6] & 0xFF) << 16)
                | ((tail[7] & 0xFF) << 24);
            if (metaLen < 11 || metaLen > 65536 || metaLen > size) return false;

            long jsonStart = size - metaLen;
            int jsonWithNullLen = metaLen - 8;
            byte[] jsonWithNull = new byte[jsonWithNullLen];
            if (readAllAt(fd, jsonWithNull, jsonStart) != jsonWithNullLen) return false;
            int jsonLen = jsonWithNullLen - 1;
            if (jsonWithNull[jsonLen] != 0 || jsonWithNull[0] != '[' || jsonWithNull[jsonLen - 1] != ']') {
                return false;
            }

            String escaped = encoded.replace("\\", "\\\\").replace("\"", "\\\"");
            // 注意：libgallery_fileextender.so 的 TabInfo::name 为 50 字节定长缓冲区，
            // name 必须保持短固定值，配方正文放在额外 JSON 字段 recipe 中（nlohmann::json 自动忽略未知键）。
            String entry = (jsonLen > 2 ? "," : "")
                + "{\"length\":0,\"name\":\"omnicam.recipe\",\"offset\":0,\"version\":1,\"recipe\":\"" + escaped + "\"}";
            byte[] entryBytes = entry.getBytes(StandardCharsets.UTF_8);

            int newJsonLen = jsonLen + entryBytes.length;
            int newMetaLen = newJsonLen + 9;
            byte[] out = new byte[newMetaLen];
            System.arraycopy(jsonWithNull, 0, out, 0, jsonLen - 1);
            System.arraycopy(entryBytes, 0, out, jsonLen - 1, entryBytes.length);
            out[newJsonLen - 1] = ']';
            out[newJsonLen] = 0;
            out[newJsonLen + 1] = 'j';
            out[newJsonLen + 2] = 'x';
            out[newJsonLen + 3] = 'r';
            out[newJsonLen + 4] = 's';
            out[newJsonLen + 5] = (byte) (newMetaLen & 0xFF);
            out[newJsonLen + 6] = (byte) ((newMetaLen >>> 8) & 0xFF);
            out[newJsonLen + 7] = (byte) ((newMetaLen >>> 16) & 0xFF);
            out[newJsonLen + 8] = (byte) ((newMetaLen >>> 24) & 0xFF);

            writeAllAt(fd, out, jsonStart);
            return true;
        } catch (Throwable error) {
            Log.e(TAG, "inject recipe into jxrs trailer failed", error);
            return false;
        }
    }

    private static int readAllAt(FileDescriptor fd, byte[] buf, long offset) throws Exception {
        int total = 0;
        while (total < buf.length) {
            int n = Os.pread(fd, buf, total, buf.length - total, offset + total);
            if (n <= 0) break;
            total += n;
        }
        return total;
    }

    private static void writeAllAt(FileDescriptor fd, byte[] buf, long offset) throws Exception {
        int written = 0;
        while (written < buf.length) {
            written += Os.pwrite(fd, buf, written, buf.length - written, offset + written);
        }
    }

    private static PhotoRecipe buildCurrentRecipe() {
        return buildCurrentRecipe(null);
    }

    private static PhotoRecipe buildCurrentRecipe(String fallbackFilter) {
        String modeKey = lastMode;
        if (modeKey == null) {
            modeKey = MasterColor.inMaster() ? FilterScope.MASTER_MODE : "common";
        }
        String modeLabel = LaunchModes.label(modeKey);
        if ("common".equals(modeKey) && Settings.get(ModuleSettings.NATURAL_MODE)) {
            modeLabel = "照片 (自然)";
        }

        String filterLabel = lastFilter != null ? lastFilter : fallbackFilter;
        String engineLabel = resolveEngineLabel(modeKey);
        String softLightLabel = resolveSoftLightLabel(modeKey);
        return new PhotoRecipe(modeLabel, engineLabel, filterLabel, softLightLabel);
    }

    /** 从原厂照片末尾的 filter.info 块中识别理光 GR 的 5 种原生影调。 */
    private static String detectGrFilterFromTail(FileDescriptor fd, long size) {
        try {
            int readLen = (int) Math.min(4096L, size);
            if (readLen <= 0) return "标准";
            byte[] buf = new byte[readLen];
            int n = Os.pread(fd, buf, 0, readLen, size - readLen);
            if (n <= 0) return "标准";
            String tail = new String(buf, 0, n, StandardCharsets.ISO_8859_1);
            if (tail.contains("gr.posi.rgba.bin")) return "正片";
            if (tail.contains("gr.nega.rgba.bin")) return "负片";
            if (tail.contains("gr.hi.bw.rgba.bin")) return "高对比黑白";
            if (tail.contains("gr.bw.rgba.bin")) return "单色";
        } catch (Throwable ignored) {
        }
        return "标准";
    }

    /** 解析当前生效的色彩引擎名称（大师模式下读取 MasterStyles 配置）。 */
    private static String resolveEngineLabel(String modeKey) {
        boolean isMaster = FilterScope.MASTER_MODE.equals(modeKey) || (modeKey == null && MasterColor.inMaster());
        if (!isMaster) return null;
        boolean blend = Settings.getInt(ModuleSettings.MASTER_LOOK_MODE) == MasterStyles.MODE_BLEND;
        MasterStyle style = MasterStyles.byIndex(Settings.getInt(ModuleSettings.MASTER_LOOK));
        if (blend && !style.blendable()) style = MasterStyles.DEFAULT;
        if (blend) {
            int tone = Settings.getInt(ModuleSettings.MASTER_BLEND_TONE);
            int colour = Settings.getInt(ModuleSettings.MASTER_BLEND_COLOUR);
            if (tone == 0 && colour == 0) return "原厂";
        }
        MasterStyle.IntLookup lookup = Settings::getInt;
        StringBuilder sb = new StringBuilder(style.label);
        for (MasterStyle.Choice choice : style.choices()) {
            if (!choice.visible.test(lookup)) continue;
            int idx = lookup.get(choice.key);
            if (idx < 0 || idx >= choice.ids.length) idx = 0;
            String label = choice.label(idx, lookup);
            if (label != null && !label.isEmpty() && !label.equals(style.label)) {
                sb.append(' ').append(label);
            }
        }
        if (blend) {
            sb.append(" (混色)");
        }
        return sb.toString();
    }

    /** 解析大师/理光模式下启用的柔光替换档位。 */
    private static String resolveSoftLightLabel(String modeKey) {
        boolean applies = FilterScope.MASTER_MODE.equals(modeKey) || "gr".equals(modeKey)
            || (modeKey == null && MasterColor.inMaster());
        if (!applies) return null;
        List<String> enabled = new ArrayList<>(3);
        if (Settings.get(ModuleSettings.SOFT_LIGHT_WEAK_HDF)) enabled.add("HDF");
        if (Settings.get(ModuleSettings.SOFT_LIGHT_MEDIUM_BLACK_MIST)) enabled.add("1/4黑柔");
        if (Settings.get(ModuleSettings.SOFT_LIGHT_STRONG_WHITE_MIST)) enabled.add("白柔");
        if (enabled.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < enabled.size(); i++) {
            if (i > 0) sb.append('/');
            sb.append(enabled.get(i));
        }
        return sb.toString();
    }
}
