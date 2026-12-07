package local.jiege.hook;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.IXposedHookZygoteInit;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import local.jiege.hook.common.CameraLogMirror;
import local.jiege.hook.common.Log;
import local.jiege.hook.common.Settings;
import local.jiege.hook.common.Symbols;
import local.jiege.settings.ModuleSettings;
import local.jiege.hook.aicomposition.AiComposition;
import local.jiege.hook.capture.CaptureDumps;
import local.jiege.hook.capture.RecipeExifWriter;
import local.jiege.hook.livephoto.LivePhotoDuration;
import local.jiege.hook.livephoto.Photo4kLivePhoto;
import local.jiege.hook.filterpanel.LegacyFilterPanel;
import local.jiege.hook.filters.FilterGroupInjector;
import local.jiege.hook.filters.FilterCards;
import local.jiege.hook.filters.FilterLabels;
import local.jiege.hook.gr.GrPort;
import local.jiege.hook.gallery.AddressNavigation;
import local.jiege.hook.gallery.BatchWatermark;
import local.jiege.hook.gallery.GalleryRecipeDetails;
import local.jiege.hook.gallery.GalleryLogoCandidates;
import local.jiege.hook.gallery.GalleryCameraMoreGroup;
import local.jiege.hook.gallery.GalleryMoreSeries;
import local.jiege.hook.watermark.FilmFrame;
import local.jiege.hook.gallery.GallerySortSize;
import local.jiege.hook.gallery.VideoOliveDuration;
import local.jiege.hook.gallery.WatermarkSeriesUnlock;
import local.jiege.hook.preview.ProFocusPeaking;
import local.jiege.hook.preview.ViewfinderHdr;
import local.jiege.hook.guard.UnmountedGuard;
import local.jiege.hook.highpixel.HighPixel200mFace;
import local.jiege.hook.highpixel.HighPixelEffects;
import local.jiege.hook.launch.KeyLaunchMode;
import local.jiege.hook.masterfilter.MasterFilterCompletion;
import local.jiege.hook.mastercolor.MasterColor;
import local.jiege.hook.masterlut.MasterContrast;
import local.jiege.hook.masterlut.ModuleEffects;
import local.jiege.hook.masterlut.MasterLutSlots;
import local.jiege.hook.modestate.ModeStateSplit;
import local.jiege.hook.modestate.ProParamsSplit;
import local.jiege.hook.natural.NaturalMode;
import local.jiege.hook.palette.GalleryColorPalette;
import local.jiege.hook.pop.PopPort;
import local.jiege.hook.quickruler.QuickRuler;
import local.jiege.hook.seamless.SeamlessBlurGuard;
import local.jiege.hook.shutter.CameraSoundForced;
import local.jiege.hook.shutter.ShutterSound;
import local.jiege.hook.shutter.ShutterSoundChoice;
import local.jiege.hook.softlight.SoftLight;
import local.jiege.hook.softlight.SoftLightPreview;
import local.jiege.hook.tilt.TiltShiftCapture;
import local.jiege.hook.unlock25mp.Unlock25mp;
import local.jiege.hook.watermark.ModelSpoof;
import local.jiege.hook.watermark.VideoWatermarkGuard;
import local.jiege.hook.watermark.WatermarkHooks;
import local.jiege.hook.xpan.XpanLivePhoto;
import local.jiege.hook.xpan.XpanViewfinderClean;
import local.jiege.hook.video.OpenGateFps;
import local.jiege.hook.video.OpenGateLenses;
import local.jiege.hook.video.OpenGateX8u;
import local.jiege.hook.video.VideoFilterHighSpec;
import local.jiege.hook.x10.X10FilterPort;

/**
 * LSPosed entry (assets/xposed_init). The native part is libjiege_native.so, declared in
 * assets/native_init.
 *
 * Obfuscated camera and gallery code is reached through Symbols (fingerprints in
 * assets/symbols.json), resolved once per app build before any feature installs.
 *
 * Features:
 *   filters       filter catalogs, normal and master scope managed apart; group injection
 *   filterpanel   long press on the master card / palette entry opens the stock filter strip
 *   gr            Ricoh GR port (camera + gallery watermark)
 *   mastercolor   master mode colour: live look tables (HNCS, Lumix, film, ...) in place of the stock master LMT
 *   pop           POP (retro camera) port and POP high pixel
 *   x10           X10 filters and palette
 *   palette       palette editing in the gallery photo editor
 *   gallery       gallery photo details: the address opens a map app; hasselblad / LUMO / GR watermarks for every photo;
 *                 batch watermark add / undo from the multi-select menu
 *   highpixel     哈苏超清 (high pixel mode) filters and palette entries
 *   guard         camera / gallery without the module's /odm files: features off, GR / POP not reopened
 *   tilt          tilt-shift capture algorithm in the saved photo
 *   seamless      guard for the seamless-UI blur bitmap (front POP thumbnail crash)
 *   masterfilter  master filter completion (extra LUTs, neon glow, Portra halation)
 *   shutter       shutter sound in silent / vibrate mode, own shutter volume (camera + system)
 *   modestate     flash and live photo state per mode
 *   video         normal filters at 4K / 60fps in normal video; OpenGate offers 24/30fps and no 10x lens
 *   launch        quick launch key opens a chosen mode
 *   aicomposition AI 灵感构图 from the system AI unit's cloud ability, gyroscope tracking
 *   quickruler    quick EV ruler above the filter entry button in the master and Ricoh viewfinder
 *   natural       natural photo mode: AI detail enhancement and LCE off, extra softening (tuning json, tone transfer)
 */
public final class ModuleEntry implements IXposedHookLoadPackage, IXposedHookZygoteInit {
    private static final String CAMERA = "com.oplus.camera";
    private static final String GALLERY = "com.coloros.gallery3d";
    /** System framework (system_server) scope. */
    private static final String SYSTEM = "android";

    @Override public void initZygote(StartupParam param) {
        Symbols.setModulePath(param.modulePath);
    }

    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam param) {
        ClassLoader classLoader = param.classLoader;
        if (SYSTEM.equals(param.packageName)) {
            CameraSoundForced.installSystem(classLoader);
            BatchWatermark.installSystem(classLoader);
        } else if (GALLERY.equals(param.packageName)) {
            if (Settings.get(ModuleSettings.EMERGENCY_STOCK_MODE)) {
                Log.i("ModuleEntry", "emergency stock mode active in gallery, hooks skipped");
                UnmountedGuard.installGallery();
                return;
            }
            Symbols.install("gallery", classLoader, param.appInfo.sourceDir, param.appInfo.dataDir);
            AddressNavigation.installGallery(classLoader);
            GalleryRecipeDetails.installGallery(classLoader);
            VideoOliveDuration.installGallery();
            if (!UnmountedGuard.filesMounted()) {
                UnmountedGuard.installGallery();
                return;
            }
            System.loadLibrary("jiege_native");
            GalleryColorPalette.installGallery(classLoader);
            WatermarkHooks.installGallery(classLoader);
            WatermarkSeriesUnlock.installGallery(classLoader);
            BatchWatermark.installGallery(classLoader);
            GalleryLogoCandidates.installGallery();
            GalleryMoreSeries.installGallery(classLoader);
            Log.guard("PhocusWatermark", "phocus watermark", () -> local.jiege.hook.watermark.PhocusWatermark.installGallery(classLoader));
            GalleryCameraMoreGroup.installGallery();
            GallerySortSize.installGallery(classLoader);
            Log.guard("LeicaWatermark", "leica watermark", () -> local.jiege.hook.watermark.LeicaWatermark.installGallery(classLoader));
        } else if (CAMERA.equals(param.packageName)) {
            if (Settings.get(ModuleSettings.EMERGENCY_STOCK_MODE)) {
                Log.i("ModuleEntry", "emergency stock mode active in camera, hooks skipped");
                Symbols.install("camera", classLoader, param.appInfo.sourceDir, param.appInfo.dataDir);
                UnmountedGuard.installCamera(classLoader);
                return;
            }
            // Without the module's /odm files the native hooks would feed the stock libraries the
            // ported POP settings and LUTs, so the guard decides first.
            if (!UnmountedGuard.filesMounted()) {
                Symbols.install("camera", classLoader, param.appInfo.sourceDir, param.appInfo.dataDir);
                UnmountedGuard.installCamera(classLoader);
                return;
            }
            // LSPosed calls native_init when this library is loaded; it must be registered before
            // the camera loads libAlgoInterface / libBasicTone*, so it goes before the features.
            System.loadLibrary("jiege_native");
            CaptureDumps.installCamera();
            Symbols.install("camera", classLoader, param.appInfo.sourceDir, param.appInfo.dataDir);
            ViewfinderHdr.installCamera();
            ProFocusPeaking.installCamera(classLoader);
            PopPort.installCamera(classLoader, CAMERA.equals(param.processName));
            Log.guard("FilmFrame", "instant film frame", () -> FilmFrame.install(classLoader, "/data/user/0/com.oplus.camera/files/jiege/more_series"));
            Log.guard("PhocusWatermark", "phocus watermark", () -> local.jiege.hook.watermark.PhocusWatermark.installCamera(
                    classLoader, local.jiege.hook.watermark.PhocusEngine.CAMERA_ASSET_DIR));
            FilterGroupInjector.installCamera(classLoader);
            X10FilterPort.installCamera(classLoader);
            Log.guard("LeicaWatermark", "leica watermark", () -> local.jiege.hook.watermark.LeicaWatermark.installCamera(
                    classLoader, local.jiege.hook.watermark.LeicaEngine.CAMERA_ASSET_DIR));
            FilterCards.installCamera(classLoader);
            FilterLabels.installCamera(classLoader);
            HighPixelEffects.installCamera(classLoader);
            TiltShiftCapture.installCamera(classLoader);
            SeamlessBlurGuard.installCamera(classLoader);
            Log.guard("CameraLog", "camera log mirror", () -> CameraLogMirror.install(classLoader));
            MasterFilterCompletion.installCamera(classLoader);
            LegacyFilterPanel.installCamera(classLoader);
            GrPort.installCamera(classLoader);
            WatermarkHooks.installCamera(classLoader);
            MasterColor.installCamera(classLoader);
            ShutterSound.installCamera(classLoader);
            ShutterSoundChoice.installCamera(classLoader);
            local.jiege.hook.shutter.ShutterCount.installCamera();
            ModeStateSplit.installCamera(classLoader);
            ProParamsSplit.installCamera(classLoader);
            VideoFilterHighSpec.installCamera(classLoader);
            OpenGateX8u.installCamera(classLoader);
            OpenGateFps.installCamera(classLoader);
            NaturalMode.installCamera(classLoader);
            Unlock25mp.installCamera(classLoader);
            ModelSpoof.installCamera(classLoader);
            XpanLivePhoto.installCamera(classLoader);
            XpanViewfinderClean.installCamera(classLoader);
            VideoWatermarkGuard.installCamera(classLoader);
            SoftLight.installCamera(classLoader);
            SoftLightPreview.installCamera();
            MasterLutSlots.installCamera(classLoader);
            ModuleEffects.installCamera(classLoader);
            MasterContrast.installCamera(classLoader);
            AiComposition.installCamera(classLoader);
            QuickRuler.installCamera(classLoader);
            RecipeExifWriter.installCamera(classLoader);
            Photo4kLivePhoto.installCamera(classLoader);
            LivePhotoDuration.installCamera(classLoader);
        }
    }
}
