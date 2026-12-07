// POP SDR capture compatibility:
// When POP runs in SDR style (ULTRA_HDR_ENABLE=off), HybridRaw still outputs a 10-bit P010
// AHardwareBuffer. Feeding P010 directly into android::jpegCodecProcess causes hardware offline
// Y2J (OfflineYuv2Jpeg) to fail with errorMessageCode 4, leaving invalid JPEG data that either
// crashes writeExifData(NULL, ...) or breaks LivePhoto muxing (JpegOLiveCreatorImpl).
//
// Hook android::jpegCodecProcess in libAlgoProcess.so: for P010 AHardwareBuffer inputs, allocate
// a standard 8-bit NV21 (0x11) AHardwareBuffer, convert P010 -> NV21 on CPU, replace the buffer
// slot, and let stock hardware Y2J, EXIF writing, and LivePhoto muxing run natively.
#include <android/hardware_buffer.h>
#include <android/log.h>
#include <jni.h>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <dlfcn.h>

#include "native_hooks.h"

namespace {

constexpr const char *kTag = "PopSdrJpegNative";
constexpr uint32_t kFormatP010 = 0x36;          // HAL_PIXEL_FORMAT_YCBCR_P010
constexpr uint32_t kFormatQtiP010 = 0x7fa30c0a; // QTI P010
constexpr uint32_t kFormatNv21 = 0x11;          // HAL_PIXEL_FORMAT_YCrCb_420_SP

using JpegCodecProcessFn = int (*)(void *data, void **outBuf, void *ispDev,
                                   int idx, int a4, uint8_t a5, int a6);

std::atomic<bool> gPopSdrCapture{false};
JpegCodecProcessFn origJpegCodecProcess = nullptr;

AHardwareBuffer *convertP010ToNv21(AHardwareBuffer *srcBuf, const AHardwareBuffer_Desc &srcDesc) {
    uint32_t w = srcDesc.width;
    uint32_t h = srcDesc.height;
    if (w < 16 || h < 16 || w > 20000 || h > 20000) return nullptr;

    AHardwareBuffer_Desc dstDesc = {};
    dstDesc.width = w;
    dstDesc.height = h;
    dstDesc.layers = 1;
    dstDesc.format = kFormatNv21;
    dstDesc.usage = AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN |
                    AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN |
                    AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE;

    AHardwareBuffer *dstBuf = nullptr;
    if (AHardwareBuffer_allocate(&dstDesc, &dstBuf) != 0 || !dstBuf) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "AHardwareBuffer_allocate NV21 %ux%u failed", w, h);
        return nullptr;
    }

    AHardwareBuffer_Desc actualDstDesc = {};
    AHardwareBuffer_describe(dstBuf, &actualDstDesc);

    AHardwareBuffer_Planes srcPlanes = {};
    AHardwareBuffer_Planes dstPlanes = {};
    if (AHardwareBuffer_lockPlanes(srcBuf, AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN, -1, nullptr, &srcPlanes) == 0 &&
        srcPlanes.planeCount >= 2 && srcPlanes.planes[0].data && srcPlanes.planes[1].data) {
        if (AHardwareBuffer_lockPlanes(dstBuf, AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN, -1, nullptr, &dstPlanes) == 0 &&
            dstPlanes.planeCount >= 2 && dstPlanes.planes[0].data && dstPlanes.planes[1].data) {
            const auto *srcY = static_cast<const uint8_t *>(srcPlanes.planes[0].data);
            uint32_t srcYRowStride = srcPlanes.planes[0].rowStride;
            auto *dstY = static_cast<uint8_t *>(dstPlanes.planes[0].data);
            uint32_t dstYRowStride = dstPlanes.planes[0].rowStride;

            // Y plane: P010 little-endian 16-bit -> take MSB (odd byte)
            for (uint32_t y = 0; y < h; ++y) {
                const uint8_t *sRow = srcY + static_cast<size_t>(y) * srcYRowStride;
                uint8_t *dRow = dstY + static_cast<size_t>(y) * dstYRowStride;
                for (uint32_t x = 0; x < w; ++x) {
                    dRow[x] = sRow[(x << 1) + 1];
                }
            }

            // UV plane: P010 has U at plane 1 (pixelStride 4) and V at plane 2 (or plane1 + 2).
            // NV21 has V at plane 2 and U at plane 1 (or interleaved V,U depending on gralloc).
            // Use planes[1] (U) and planes[2] (V) directly when planeCount >= 3.
            uint32_t uvH = h / 2;
            uint32_t uvW = w / 2;
            if (srcPlanes.planeCount >= 3 && dstPlanes.planeCount >= 3 &&
                srcPlanes.planes[2].data && dstPlanes.planes[2].data) {
                const auto *srcU = static_cast<const uint8_t *>(srcPlanes.planes[1].data);
                const auto *srcV = static_cast<const uint8_t *>(srcPlanes.planes[2].data);
                uint32_t srcURow = srcPlanes.planes[1].rowStride;
                uint32_t srcVRow = srcPlanes.planes[2].rowStride;
                uint32_t srcUPix = srcPlanes.planes[1].pixelStride;
                uint32_t srcVPix = srcPlanes.planes[2].pixelStride;

                auto *dstU = static_cast<uint8_t *>(dstPlanes.planes[1].data);
                auto *dstV = static_cast<uint8_t *>(dstPlanes.planes[2].data);
                uint32_t dstURow = dstPlanes.planes[1].rowStride;
                uint32_t dstVRow = dstPlanes.planes[2].rowStride;
                uint32_t dstUPix = dstPlanes.planes[1].pixelStride;
                uint32_t dstVPix = dstPlanes.planes[2].pixelStride;

                for (uint32_t y = 0; y < uvH; ++y) {
                    const uint8_t *sURow = srcU + static_cast<size_t>(y) * srcURow;
                    const uint8_t *sVRow = srcV + static_cast<size_t>(y) * srcVRow;
                    uint8_t *dURow = dstU + static_cast<size_t>(y) * dstURow;
                    uint8_t *dVRow = dstV + static_cast<size_t>(y) * dstVRow;
                    for (uint32_t x = 0; x < uvW; ++x) {
                        dURow[static_cast<size_t>(x) * dstUPix] = sURow[static_cast<size_t>(x) * srcUPix + 1];
                        dVRow[static_cast<size_t>(x) * dstVPix] = sVRow[static_cast<size_t>(x) * srcVPix + 1];
                    }
                }
            } else {
                const auto *srcUv = static_cast<const uint8_t *>(srcPlanes.planes[1].data);
                uint32_t srcUvRow = srcPlanes.planes[1].rowStride;
                auto *dstUv = static_cast<uint8_t *>(dstPlanes.planes[1].data);
                uint32_t dstUvRow = dstPlanes.planes[1].rowStride;
                for (uint32_t y = 0; y < uvH; ++y) {
                    const uint8_t *sRow = srcUv + static_cast<size_t>(y) * srcUvRow;
                    uint8_t *dRow = dstUv + static_cast<size_t>(y) * dstUvRow;
                    for (uint32_t x = 0; x < uvW; ++x) {
                        size_t base = static_cast<size_t>(x) << 2;
                        dRow[(x << 1)] = sRow[base + 3];
                        dRow[(x << 1) + 1] = sRow[base + 1];
                    }
                }
            }

            AHardwareBuffer_unlock(dstBuf, nullptr);
            AHardwareBuffer_unlock(srcBuf, nullptr);
            return dstBuf;
        }
        AHardwareBuffer_unlock(srcBuf, nullptr);
    }

    // Fallback: single-pointer lock with 64-line aligned scanline for QTI Gralloc
    void *srcPtr = nullptr;
    void *dstPtr = nullptr;
    if (AHardwareBuffer_lock(srcBuf, AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN, -1, nullptr, &srcPtr) != 0 || !srcPtr) {
        AHardwareBuffer_release(dstBuf);
        return nullptr;
    }
    if (AHardwareBuffer_lock(dstBuf, AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN, -1, nullptr, &dstPtr) != 0 || !dstPtr) {
        AHardwareBuffer_unlock(srcBuf, nullptr);
        AHardwareBuffer_release(dstBuf);
        return nullptr;
    }

    const auto *src = static_cast<const uint8_t *>(srcPtr);
    auto *dst = static_cast<uint8_t *>(dstPtr);

    uint32_t srcStrideBytes = srcDesc.stride * 2;
    uint32_t srcScanline = (h + 63u) & ~63u;
    uint32_t dstStride = actualDstDesc.stride;
    uint32_t dstScanline = (actualDstDesc.height + 63u) & ~63u;

    // Y plane: P010 little-endian -> take MSB (odd byte)
    for (uint32_t y = 0; y < h; ++y) {
        const uint8_t *sRow = src + static_cast<size_t>(y) * srcStrideBytes;
        uint8_t *dRow = dst + static_cast<size_t>(y) * dstStride;
        for (uint32_t x = 0; x < w; ++x) {
            dRow[x] = sRow[(x << 1) + 1];
        }
    }

    // UV plane: P010 has interleaved 16-bit U, V; NV21 has interleaved 8-bit V, U
    const uint8_t *srcUv = src + static_cast<size_t>(srcScanline) * srcStrideBytes;
    uint8_t *dstUv = dst + static_cast<size_t>(dstScanline) * dstStride;
    uint32_t uvH = h / 2;
    uint32_t uvW = w / 2;
    for (uint32_t y = 0; y < uvH; ++y) {
        const uint8_t *sRow = srcUv + static_cast<size_t>(y) * srcStrideBytes;
        uint8_t *dRow = dstUv + static_cast<size_t>(y) * dstStride;
        for (uint32_t x = 0; x < uvW; ++x) {
            size_t base = static_cast<size_t>(x) << 2;
            uint8_t u = sRow[base + 1];
            uint8_t v = sRow[base + 3];
            dRow[(x << 1)] = v;
            dRow[(x << 1) + 1] = u;
        }
    }

    AHardwareBuffer_unlock(dstBuf, nullptr);
    AHardwareBuffer_unlock(srcBuf, nullptr);
    return dstBuf;
}

int hookJpegCodecProcess(void *data, void **outBuf, void *ispDev,
                         int idx, int a4, uint8_t a5, int a6) {
    if (gPopSdrCapture.load() && data && idx >= 0 && idx < 16) {
        auto **pApsBuf = reinterpret_cast<void **>(
            static_cast<char *>(data) + static_cast<ptrdiff_t>(idx) * 0xa0 + 0x38);
        if (pApsBuf && *pApsBuf) {
            auto *srcBuf = reinterpret_cast<AHardwareBuffer *>(*pApsBuf);
            AHardwareBuffer_Desc desc = {};
            AHardwareBuffer_describe(srcBuf, &desc);
            if (desc.format == kFormatP010 || desc.format == kFormatQtiP010) {
                AHardwareBuffer *nv21 = convertP010ToNv21(srcBuf, desc);
                if (nv21) {
                    *pApsBuf = nv21;
                    AHardwareBuffer_release(srcBuf);
                    __android_log_print(ANDROID_LOG_INFO, kTag,
                                        "P010->NV21 AHardwareBuffer replaced: idx=%d %ux%u stride=%u fmt=0x%x",
                                        idx, desc.width, desc.height, desc.stride, desc.format);
                }
            }
        }
    }
    return origJpegCodecProcess(data, outBuf, ispDev, idx, a4, a5, a6);
}

}  // namespace

void onLibraryLoadedForPopSdr(HookFunction hook, const char *name, void *handle) {
    static bool installed = false;
    if (installed) return;
    void *algoProcHandle = nullptr;
    if (std::strstr(name, "libAlgoProcess.so")) {
        algoProcHandle = handle;
    } else if (std::strstr(name, "libAlgoInterface.so")) {
        algoProcHandle = dlopen("libAlgoProcess.so", RTLD_NOLOAD | RTLD_NOW);
    } else {
        return;
    }
    if (!algoProcHandle) return;
    installed = true;

    hookExport(hook, algoProcHandle,
               "_ZN7android16jpegCodecProcessEPNS_15AlgoProcessDataEPPvS2_iihi",
               reinterpret_cast<void *>(hookJpegCodecProcess),
               reinterpret_cast<void **>(&origJpegCodecProcess), kTag);
    __android_log_print(ANDROID_LOG_INFO, kTag,
                        "libAlgoProcess hooked via %s (orig=%p)",
                        name, reinterpret_cast<void *>(origJpegCodecProcess));
}

extern "C" JNIEXPORT void JNICALL
Java_local_jiege_hook_softlight_SoftLight_nativeSetPopSdr(JNIEnv *, jclass, jboolean enable) {
    gPopSdrCapture.store(enable != JNI_FALSE);
}
