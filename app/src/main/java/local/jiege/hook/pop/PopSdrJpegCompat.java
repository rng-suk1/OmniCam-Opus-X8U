package local.jiege.hook.pop;

import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.os.SystemClock;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.io.ByteArrayOutputStream;
import java.util.Locale;
import local.jiege.hook.common.Log;

/**
 * POP SDR 拍照兼容：拦截 ApsProcessor.onHeicReceived 中 POP SDR 模式吐出的 P010 YUV buffer，
 * 转为 NV21 并编码为标准 JPEG，再转发给 onJpegReceived 完成落盘。
 */
final class PopSdrJpegCompat {
    private static final String TAG = "PopSdrJpeg";
    private static final String APS_PROCESSOR = "com.oplus.ocs.camera.consumer.ApsProcessor";
    private static final int FORMAT_JPEG = 256;

    private PopSdrJpegCompat() {}

    static void install(ClassLoader classLoader) {
        try {
            Class<?> apsProcessor = XposedHelpers.findClass(APS_PROCESSOR, classLoader);
            XposedBridge.hookAllMethods(apsProcessor, "onHeicReceived", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        handle(param, true);
                    } catch (Throwable t) {
                        Log.e(TAG, "P010 compat (onHeicReceived) failed", t);
                    }
                }
            });
            XposedBridge.hookAllMethods(apsProcessor, "onJpegReceived", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        handle(param, false);
                    } catch (Throwable t) {
                        Log.e(TAG, "P010 compat (onJpegReceived) failed", t);
                    }
                }
            });
            Log.i(TAG, "P010 -> JPEG save compatibility installed (onHeicReceived + onJpegReceived)");
        } catch (Throwable t) {
            Log.e(TAG, "P010 compat unavailable", t);
        }
    }

    private static void handle(XC_MethodHook.MethodHookParam param, boolean fromHeic) {
        if (param.args == null || param.args.length < 1 || param.args[0] == null) return;
        Object result = param.args[0];
        if (!isRetroSdr(result)) return;

        Object copyObj = XposedHelpers.getObjectField(result, "mCopyBuffer");
        if (!(copyObj instanceof byte[])) return;
        byte[] src = (byte[]) copyObj;
        // 已经是合法 JPEG（SOI 0xFF 0xD8）直接放行，避免重复编码或递归转发
        if (src.length >= 2 && (src[0] & 0xFF) == 0xFF && (src[1] & 0xFF) == 0xD8) return;

        if (fromHeic) {
            boolean heifInAps = false;
            try {
                heifInAps = XposedHelpers.getBooleanField(result, "mbHeifProcessInAps");
            } catch (Throwable ignored) {}
            if (heifInAps) return;
        }

        int width = XposedHelpers.getIntField(result, "mWidth");
        int height = XposedHelpers.getIntField(result, "mHeight");
        int stride = XposedHelpers.getIntField(result, "mStride");
        int scanline = XposedHelpers.getIntField(result, "mScanline");
        if (width <= 0 || height <= 0) return;

        long t0 = SystemClock.elapsedRealtime();
        byte[] nv21 = p010ToNv21(src, width, height, stride, scanline);
        if (nv21 == null) {
            Log.i(TAG, "unsupported P010 shape (" + (fromHeic ? "heic" : "jpeg")
                    + " " + width + "x" + height + " stride=" + stride
                    + " scanline=" + scanline + " len=" + src.length + "); conversion skipped");
            return;
        }
        byte[] jpeg = encode(nv21, width, height);
        if (jpeg == null || jpeg.length == 0) return;

        XposedHelpers.setObjectField(result, "mCopyBuffer", jpeg);
        XposedHelpers.setIntField(result, "mBufferType", FORMAT_JPEG);
        XposedHelpers.setLongField(result, "mDataSize", jpeg.length);
        Log.i(TAG, "encoded (" + (fromHeic ? "heic->jpeg" : "jpeg-inplace") + ") "
                + width + "x" + height + " " + src.length
                + " -> " + jpeg.length + " bytes in "
                + (SystemClock.elapsedRealtime() - t0) + "ms");

        if (fromHeic) {
            param.setResult(null);
            XposedHelpers.callMethod(param.thisObject, "onJpegReceived", result);
        }
    }

    private static boolean isRetroSdr(Object result) {
        try {
            Object tag = XposedHelpers.getObjectField(result, "mApsRequestTag");
            if (tag == null) return false;
            String mode = "";
            try {
                Object m = XposedHelpers.getObjectField(tag, "mModeName");
                if (m != null) mode = String.valueOf(m);
            } catch (Throwable ignored) {}
            if (mode.isEmpty()) {
                try {
                    Object m = XposedHelpers.getObjectField(tag, "mCaptureMode");
                    if (m != null) mode = String.valueOf(m);
                } catch (Throwable ignored) {}
            }
            if (!mode.toLowerCase(Locale.ROOT).contains("retro")) return false;
            boolean ultraHdr = XposedHelpers.getBooleanField(tag, "mbUltraHdrEnable");
            return !ultraHdr;
        } catch (Throwable t) {
            return false;
        }
    }

    private static byte[] p010ToNv21(byte[] src, int width, int height, int stride, int scanline) {
        int rowBytes = stride >= width * 2 ? stride : Math.max(stride, width) * 2;
        int yRows = scanline >= height ? scanline : height;
        int uvOffset = rowBytes * yRows;
        int uvHeight = height / 2;
        if (uvOffset + rowBytes * uvHeight > src.length) return null;

        byte[] nv21 = new byte[width * height * 3 / 2];
        int yDst = 0;
        for (int y = 0; y < height; y++) {
            int rowStart = y * rowBytes;
            for (int x = 0; x < width; x++) {
                // P010 little-endian: 高 8 位位于奇数偏移
                nv21[yDst++] = src[rowStart + (x << 1) + 1];
            }
        }
        int uvDst = width * height;
        int uvCols = width / 2;
        for (int y = 0; y < uvHeight; y++) {
            int rowStart = uvOffset + y * rowBytes;
            for (int x = 0; x < uvCols; x++) {
                int base = rowStart + (x << 2);
                byte u = src[base + 1];
                byte v = src[base + 3];
                nv21[uvDst++] = v;
                nv21[uvDst++] = u;
            }
        }
        return nv21;
    }

    private static byte[] encode(byte[] nv21, int width, int height) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(65536, width * height / 4));
        YuvImage img = new YuvImage(nv21, ImageFormat.NV21, width, height, null);
        if (!img.compressToJpeg(new Rect(0, 0, width, height), 96, out)) return null;
        return out.toByteArray();
    }
}
