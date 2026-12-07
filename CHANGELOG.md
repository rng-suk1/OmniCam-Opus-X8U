# OmniCam Opus 3.4.3 X8U 更新日志

- **版本**：`Opus 3.4.3 X8U`（`versionCode: 621`）
- **模块 ID**：`omnicam_muse_x8u`
- **适配机型与系统**：OPPO Find X8 Ultra（PKJ110 / PKU110，`17.0.1.201`）
- **适配相机 / 相册版本**：相机 `7.006.317` / 相册 `17.24.84`
- **打包产物**：`OmniCam-Opus-3.4.3-X8U-KSU.zip`
- **升级提示**：本次仅涉及 APK 改动，可直接覆盖安装 APK 并重启相机生效（或刷入完整 KSU 模块包）。

## 改动详情
- **应急原厂模式（`HomeScreen` / `ModuleEntry`）**：在设置首页顶部新增「应急兜底 → 应急原厂模式」开关，模块异常但急需用相机时可一键屏蔽相机与相册的全部钩子与 Native 库并自动强停重启，关闭后自动恢复。
- **自定义实况拍摄时长（`LivePhotoDuration` / `OtherModesScreen`）**：移植相机侧实况拍摄时长自定义（3–6 秒，默认 3 秒），动态拦截 `CameraConfig` 与系统属性；当设定时长大于 3 秒且开启实况拍照时，取景器顶部自动显示「实况录制中，请保持稳定」小胶囊提示，录制结束后平滑淡出。

---

# OmniCam Opus 3.4.2 X8U 更新日志

- **版本**：`Opus 3.4.2 X8U`（`versionCode: 620`）
- **模块 ID**：`omnicam_muse_x8u`
- **适配机型与系统**：OPPO Find X8 Ultra（PKJ110 / PKU110，`17.0.1.201`）
- **适配相机 / 相册版本**：相机 `7.006.317` / 相册 `17.24.84`
- **打包产物**：`OmniCam-Opus-3.4.2-X8U-KSU.zip`
- **升级提示**：本次仅涉及 APK 改动，可直接覆盖安装 APK 并重启相机生效（或刷入完整 KSU 模块包）。

## 改动详情
- **实况视频流防掉色兜底（`MasterColor`）**：新增按镜头隔离的 `lastValidPreviewDir` 缓存，在同镜头 LUT 重烘间隙为实况视频流（`live/other LMT`）提供兜底，避免实况视频轨掉回原厂色，同时切焦段时自动失效防止跨镜头串色。
- **预览色温精度收紧（`MasterColor`）**：将 `PREVIEW_DISTANCE_CODES` 由 `16` 收紧至 `10`，提升环境色温变化时预览 LUT 的跟手精度，缩小预览与成片色温落差。
- **大师风格选项越界防护（`MasterStyle`）**：为 `label()` 与 `offered()` 增加索引边界保护，避免旧配置或异常索引触发越界崩溃。

---

# OmniCam Opus 3.4.1 X8U 更新日志

- **版本**：`Opus 3.4.1 X8U`（`versionCode: 619`）
- **模块 ID**：`omnicam_muse_x8u`
- **适配机型与系统**：OPPO Find X8 Ultra（PKJ110 / PKU110，`17.0.1.201`）
- **适配相机 / 相册版本**：相机 `7.006.317` / 相册 `17.24.84`
- **打包产物**：`OmniCam-Opus-3.4.1-X8U-KSU.zip`
- **升级提示**：本次包含大量新增/更新的色彩引擎资产与脚本，刷入后请**重启手机**以完整生效。

## 一、同步上游 OmniCam Opus 3.3 / 3.4

### 1. 柔光与理光 HDF 升级
- **HDF 标定更新**：调整 HDF 计算数据，经 GR III 真机对照标定，更接近理光原版观感。
- **线性光柔光迁移**：将柔光运算迁移至场景线性光阶段，兼容全部大师色彩引擎（部分引擎因动态范围限制或特殊高光肩部曲线出现高光死白属正常现象）。
- **修复 GR 模式标签重叠**：修复理光模式在特定设置下启动时模式标签重叠的问题。

### 2. 徕卡与大师色彩引擎增强
- **M10-R AWB 算法**：新增 Leica M10-R 自动白平衡（AWB）算法。
- **机内手动白平衡预设**：三个徕卡引擎（M9 / M240P / M10-R）均新增机内手动白平衡预设。
- **亮度与色彩修正**：修正三个徕卡引擎的场景亮度数据与成片亮度；修复 X2D（HNCS）引擎的若干色彩问题。
- **M9 / M240P 增强选项**：
  - 为徕卡 **M9** 引擎提供“增强选项”，通过现代 UHDR 容器与高光软肩压缩缓解原版高光易过曝问题。
  - 为徕卡 **M240P** 提供“增强选项”，通过完整 P3 色域与色域边界软肩压缩缓解原版鲜艳模式下红色溢出问题。
- **数码相机引擎 UI 与参数重整**：重新整理“大师色彩引擎 - 数码相机”的 UI 条目与数据逻辑，并支持为每个相机单独指定曝光与白点偏移。
- **暗角风味模式**：暗角新增风味模式，支持为不同焦段指定效果一致的暗角。

### 3. 水印与稳定性
- **徕卡系列水印自定义**：支持调整元素显隐与位置，基本对齐小米官方设置项。
- **挂载稳定性优化**：优化部分场景下的模块挂载逻辑。

## 二、Find X8 Ultra 专属适配（含 3.0.7 累计改动）

- **POP SDR JPEG 兼容修复**：新增 Native 层 P010 → NV21 转换（`pop_sdr_jpeg.cpp`），配合 `PopSdrJpegCompat` 与 `PopFaceRetouchGuard` 修复 POP 模式 SDR 成片与鱼眼兼容性问题。
- **GR 胶片颗粒链路适配**：在 `GrEffectTransport` 与 `SoftLight` 中补全 `aps_algo_filter` 节点注入与颗粒参数同步（`syncGrGrain`）。
- **OpenGate X8U 与 LUT 资源补全**：完善 `OpenGateX8u` 适配，补全 `meishe_lut` 下的 `log_video_*`、`positive_*` LUT 文件及 `post-mount.sh` / `oplus_camera_config` 配置。
- **X8U 合并兼容保留**：
  - 保留 `symbols.json` 中 X8U 专属符号并补全上游新增符号。
  - 保留 `MasterColor` 的 `previewDir` 回退及 6x / 10x 潜望长焦匹配修复。
  - 保留 `master_core.cpp` 的 `directHdr = false` 适配（避免大师模式实况照片静态封面色偏）及 `post-fs-data.sh` 跳过 X9U 专属挂载逻辑。
  - 保留滤镜列表单手边缘自动滚动与双手协作排序优化。

---

# OmniCam Opus 3.0.0 X8U 更新日志

- **版本**：`Opus 3.0.0 X8U`（`versionCode: 611`）
- **模块 ID**：`omnicam_muse_x8u`
- **适配机型与系统**：OPPO Find X8 Ultra（PKJ110 / PKU110，`17.0.1.201`）
- **适配相机 / 相册版本**：相机 `7.006.317` / 相册 `17.24.84`
- **打包产物**：`OmniCam-Opus-3.0.0-X8U-KSU.zip`

---

## 已知不可用功能

- **POP 鱼眼模式不可用**
- **AI 灵感构图不可用**

---

## 刷入与回退方式

### 前置条件
- **适配机型与系统**：OPPO Find X8 Ultra（`PKJ110` / `PKU110`，`17.0.1.201`）
- **适配应用版本**：相机 `7.006.317`、相册 `17.24.84`
- **环境要求**：已安装 **KernelSU（KSU）** 及 **LSPosed** 框架
- **内置应用**：`omnicam-muse-opus-3.0.0-x8u.apk`（包名 `local.jiege.camera`）

### 刷入步骤
1. **刷入 KSU 模块**：打开 KernelSU 管理器 → **模块** → **安装**，选择 `OmniCam-Opus-3.0.0-X8U-KSU.zip`。
   - 刷入时 `customize.sh` 会自动安装压缩包内附带的 APK（`pm install -r -d`），结果写入模块目录的 `install.log`。
   - 同模块 ID（`omnicam_muse_x8u`）支持直接原位覆盖更新。
2. **配置 LSPosed 作用域**（首次安装必做）：在 LSPosed 管理器中启用模块（`local.jiege.camera`），勾选 **系统框架**、**相机**、**相册** 三个作用域。
3. **重启设备**：重启手机（支持 KSU 软重启）使 `/odm` 挂载与 LSPosed 钩子在系统框架、相机和相册中生效。
4. **打开设置**：重启后从桌面图标或 LSPosed 中打开设置应用。设置保存后相机下次读取生效；快门声设置在铃声模式变化或重启相机后生效。

### 注意事项与回退
- **签名冲突处理**：若已安装不同签名的 `local.jiege.camera`，刷入时自动安装 APK 会失败且**不会自动卸载旧应用**（可查看模块目录 `install.log` 确认）。需手动卸载旧应用后重新刷入，或从压缩包提取 `omnicam-muse-opus-3.0.0-x8u.apk` 手动安装。
- **回退方式**：在 KernelSU 中**停用或卸载**本模块并重启，即可回退全部挂载；如需彻底清理，再手动卸载设置应用 `local.jiege.camera`。

---

## 改动详情

### 1. Find X8 Ultra（17.0.1.201）核心适配
- **模块与构建信息**：更新 `module.prop` 与 `app/build.gradle.kts` 为 `omnicam_muse_x8u` / `Opus 3.0.0 X8U`（`versionCode 611`）。
- **相机配置与算法库**：替换并适配 X8U 17.0.1.201 专用的相机配置文件（`camera_unit_config`、`camera_unit_feature_config.protobuf`、`oplus_camera_config`、`oplus_camera_algo_switch_config`、`oplus_camera_preview_decision_config.json`）、符号表（`symbols.json`）及底层算法库（`libAlgoInterface.so`、`libmsnativefilter.so`、`libBasicTonePhotoX9.so`）。
- **挂载脚本精简（`post-fs-data.sh`）**：移除 X9U 专属的 `lighthouse` ISP、gamma、Pro 视频 ISZ、OpenGate 及音频音量挂载逻辑；新增 `/odm/etc/camera/filters_lut` 合并挂载以兼容 X8U 滤镜路径。
- **模块入口精简（`ModuleEntry.java`）**：移除 X9U 专属的 `KeyLaunchMode`、`OpenGateFps`、`OpenGateLenses`、`HighPixel200mFace` Hook。
- **Native 层适配**：
  - `gr_basictone.cpp`：更新 `getSettingInt` 偏移至 X8U `17.0.1.201` 对应地址（`0x1420188`）。
  - `master_core.cpp`：关闭 `directHdr`，修复 HNCS 主图/缩略图在原厂 HDRTransform 下相比预览严重欠曝的问题。
  - `hdrt_dump.cpp`：补充 `HDRTransformImpl::processMaster` Hook 入口。
  - `pop_path_remap.cpp`：跳过 X9U 专属的 `face200m` / `unlock25mp` 路径重映射，新增 `/odm/etc/camera/filters_lut/` 路径重定向与回退逻辑。
  - `unlock25mp.cpp`：镜头配置名由 `lighthouse*` 改为 X8U 对应的 `zfmain` / `zfultrawide` / `zftele` / `zfultratele`。
  - `X10FilterPort.java`：动态复用 `Radiance.cube.rgb.bin` 的滤镜 ID 映射 `qing_tou.bin` 与 `hu_po.bin`。

### 2. 滤镜管理与相册编辑增强
- **全滤镜自定义重命名**：支持在设置页对内置滤镜与导入滤镜进行重命名（内置滤镜留空可恢复默认名称），并在相机普通/大师模式及相册编辑器中同步生效（`MasterConfig`、`MasterFilterStore`、`FilterLabels`、`LegacyFilterPanel`、`MasterFilterScreen`）。
- **滤镜列表拖拽自动滚动**：在大师滤镜管理页面长按拖拽排序接近列表上下边缘时，自动平滑滚动列表（`MasterFilterScreen`）。
- **相册滤镜与排序同步（`GalleryFilters` / `GalleryPaletteScope`）**：
  - 同步 MUSE 设置中的滤镜显示/隐藏状态、自定义排序与重命名到相册编辑器（涵盖前/后置列表）。
  - 适配理光 GR 正片/负片 LUT 映射（`gr.posi.rgba.bin` / `gr.nega.rgba.bin`）及色盘作用域回退逻辑。

### 3. 交互与水印修复
- **快捷标尺交互优化（`QuickRuler` / `QuickRulerView`）**：
  - 支持长按不拖动直接切换标尺到屏幕另一侧，并带回弹吸附动画。
  - 优化双击重置、长按移动与滑动调节之间的手势冲突处理。
- **GR 模式水印编辑修复（`WatermarkHooks`）**：修复在 GR 模式下打开水印编辑器选择非 GR 水印（如徕卡/哈苏）时改动被静默丢弃的问题，正确保存到当前照片水印归属并立即生效。
