# OmniCam Opus X8U

基于上游 [OmniCam-Opus-Oss](https://github.com/benbaobaoshigemi/OmniCam-Opus-Oss) 适配 **OPPO Find X8 Ultra（PKJ110 / PKU110，`17.0.1.201`）** 的 KernelSU 模块与设置应用：理光 GR、POP、X10 滤镜与调色盘、大师色彩、自然模式、哈苏超清、移轴模式、柔光（弱 = HDF、中 = 1/4 黑柔、强 = 白柔）、XPAN 显影实况、XPan 取景净化、AI 灵感构图、4K 实况照片与 OpenGate 适配等。LSPosed 钩子加原生库在相机进程里工作，模块文件通过 KSU 绑定覆盖 `/odm` 配置。

- **当前版本**：**Opus 3.4.1 X8U（`versionCode 619`）**
- **模块 ID**：`omnicam_muse_x8u`
- **适配机型与系统**：OPPO Find X8 Ultra（PKJ110 / PKU110，`17.0.1.201`）
- **适配相机 / 相册版本**：相机 `7.006.317` / 相册 `17.24.84`

## 目录

滤镜与水印业务结构见 [FILTER_WATERMARK.md](docs/FILTER_WATERMARK.md)。

| 路径 | 内容 |
|---|---|
| `app/` | 设置应用与钩子：Java（`hook/*`）、Kotlin（`ui/*`）、C++（`cpp/*`，大师色彩引擎 `master_*`） |
| `module/` | KSU 模块：脚本、`payload/` 配置与资源、`system/odm/lib64/` 库 |
| `stock/` | 模块里厂商文件的原件（`originals/`）、补丁（`diffs/`）与清单（来源、哈希），`tools/stock_diff.py` 由原件重建成品，见 [STOCK.md](docs/STOCK.md) |
| `tools/` | 生成与离线测试：`mastercolor/`（大师色彩）、`softlight/`（柔光权重表）、`symbols/`（混淆符号特征）、`opengate/`（OpenGate 调校、菜单与 UI layer）、`basictone_router/`（X9/X10 BasicTone 路由库源码）、`stock_diff.py`、`patch_25mp.py`、`bake_master_luts.py`、`offline_tests/` |
| `tools/refs.py` | 仓库外参考资料的位置（`MUSE_REFS` 可改根目录） |
| `docs/` | `MODULE.md` 各功能的原理与涉及文件、`DEV_NOTES.md` 设备操作与排查、`STOCK.md` 厂商文件与差分 |

大师色彩引擎（`app/src/main/cpp/master_*`、`style_*`）把一帧的 LMT 烘成 64³ 表，分三段：场景前级（镜头 Adobe Standard 标定，`master_core.cpp`）→ 风格插件 → 输出级（显示色经大师 HDR 模型反推成 LMT 码）。风格是编译进包的插件（`master_style.h` 写明合同，`master_styles.cpp` 登记）：输入是 ProPhoto D50 的场景线性光、帧元数据（色温、CCM、镜头、路径）和风格自己的设置，输出是 P3 显示线性 [0, 1]。HNCS、Lumix、胶片、Canon、Darktable、固件移植（Leica M9、Fuji）、基础各是一个插件，另有“原厂表”插件直接提供 X7U / X8U 的整张表。
风格设置是 `名字 → 数值` 的键值，宿主不解释：设置应用写进 `files/jiege/mastercolor/look`（成片）与预览的 `key.bin`（`MCOLKEY9`），插件自己读取、限幅、补默认值；某项缺失就是该风格的默认。
每个风格在 Java 侧有一个自述类（`settings/MasterStyle` 的子类，`MasterStyles` 登记）：显示名与说明、持久化的风格序号、选项卡（照片风格、胶片与成片方式……）、参数（设置名、范围、默认、单位）和“当前选择对应哪个 look id”。大师色彩页和相机里的钩子只读这份自述：页面按它画选项卡与滑杆，钩子按它算 look id、收集参数。新增风格 = 一个 `style_*.cpp` 加一个自述类，各登记一行。`exposure` 每个渲染插件都认，其余设置名（`gamma`、`contrast`、`hue`、`black`、`white`、`toe`、`shoulder`）由各自的自述类声明；胶片清单另见 `tools/mastercolor/catalog.json`（资源构建用），`check_catalog.py` 核对两者一致。胶片 look 由 `tools/mastercolor/fotufilm_looks.py` 预烘：fotufilm 色彩引擎（工作区 `实验\fotufilm色彩引擎`，路径走 `refs.py`）逐点算出 65³ 格点，每个胶片一个文件（负片另有“数字参考”一份）。

大师色彩的“曝光补偿”有两种：偏移量（加减固定 EV；“基准模式”开启时抵消相机自己的 EV，偏移量 +1 EV、相机 -0.3 EV 则引擎提亮 1.3 EV，相机降 EV 保高光、成片亮度仍在基准上；相机 EV 取自预览结果的 `CONTROL_AE_EXPOSURE_COMPENSATION`）和对齐（把所选 look 对到原厂大师模式（LMTLut3）的曝光）：中灰、中间调（中灰下 3 档到上 1 档的平均明度）、高光（上 1 档到传感器削顶点）、白点（90% 漫反射白）。对齐量是加在曝光补偿上的 EV 偏移，由 `tools/mastercolor/align_table.py` 生成 `MasterAlignTable.java`（中性灰阶，偏移与色温无关）；look 达不到原厂值时（胶片的高光与白点）不提供该项。

## 构建

环境：macOS / Linux / Windows、JDK 17、Android SDK 37、NDK 29.0.14206865、CMake 3.22.1、Python（含 numpy、pycryptodome）。`local.properties` 写 `sdk.dir=…`（已忽略）。

```bash
./gradlew assembleRelease
```

Windows 下也可运行 `.\build.ps1`。根目录有 `port.keystore`（已忽略；别名 grport）或设置 `OMNICAM_KEYSTORE`，且密钥库密码由 Gradle 属性 `omnicam.keystore.password`（写在用户目录的 `~/.gradle/gradle.properties`，不入库）或环境变量 `OMNICAM_KEYSTORE_PASSWORD` 给出时，产出签名 APK；否则只产出未签名 APK。最终打包为 `OmniCam-Opus-<版本>-X8U-KSU.zip`。

## 发布与版本

每个正式更新一次提交加 `v<版本>` 标签。版本号在 `module/module.prop` 与 `app/build.gradle.kts` 两处。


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
