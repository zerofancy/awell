# AWell

将本地目录中的照片显示为动态壁纸。前景照片完整居中、等比显示，背景可选随机矩形、同图模糊拉伸、暗色微纹理或低多边形拼贴。支持独立的锁屏更换与定时更换，照片和背景同步更新。

## 使用

1. 打开应用，点击“选择照片目录”，在系统选择器中授权一个本地文件夹。
2. 应用递归读取所有可访问子目录的图片。只申请持久读取权限，不修改原始文件。
3. 点击“设置动态壁纸”，在系统预览中应用。
4. 在“自动更换”中分别设置锁屏更换与定时更换。默认锁屏开启、定时关闭；定时间隔可选 15 分钟、30 分钟、1 小时、6 小时、24 小时。
5. 在“背景效果”中选择“随机矩形”“模糊拉伸”“暗色微纹理”或“低多边形拼贴”（默认随机矩形）。模糊背景将同图铺满、模糊并压暗；暗色微纹理用照片主色生成深色渐变与细颗粒；低多边形拼贴用照片主色生成静态三角形色块。前景保持完整清晰，切换效果不换照片、不重置计时。
6. 多张照片避免连续重复。单图目录的有效更新在随机模式刷新矩形，其他模式画面可能相同，但仍按成功更新重新计时。照片留白和透明区域显示所选背景。
7. 可开启“夜间调暗”，每天按设备当地时间 22:00 至次日 06:00 调暗整幅壁纸。
8. 点击“预览模式”可进入无交互全屏预览，与桌面动态壁纸共用渲染管线，每次打开随机打乱当前目录照片并按无放回轮次每 5 秒切换一张（未选目录时显示纯背景效果），不影响桌面当前照片与自动更换计时，按返回键退出。

目录授权可跨应用进程重建和设备重启保留。目录失效时可重新选择；空目录在随机模式显示矩形、其他模式显示黑底，临时读取失败保留上一组画面。

DataStore 保存设置、最近照片和单个计时基线，并自动迁移旧版目录配置。开启定时后等待完整间隔；任一成功换图后重新计时。启动、恢复可见或 Surface 就绪时先检查到期条件：未到期恢复旧图，已到期在可绘制后补换一次，漏过多个周期也不连续切换。锁屏时若壁纸 Surface 仍有效，会在息屏后直接完成换图与绘制，避免亮屏或解锁时看到切换过程；其余隐藏期间不唤醒设备或扫描照片。普通重绘和读取失败不会推迟基线；定时开启且可见时，临时失败一分钟后重试。

锁屏更换监听系统 `ACTION_SCREEN_OFF` 广播，服务未运行期间无法回补历史锁屏。定时使用系统 epoch 时间，接受手动改时引起的间隔偏差。设置与计时存储不参与系统备份或设备迁移，新设备需重新选择目录。

[功能 Spec](docs/specs/local-photo-wallpaper.html)

[定时更换壁纸 Spec](docs/specs/scheduled-wallpaper.html)

[模糊拉伸背景 Spec](docs/specs/blurred-photo-background.html)

[夜间调暗 Spec](docs/specs/night-dimming.html)

[取色背景 Spec：暗色微纹理与低多边形拼贴](docs/specs/photo-color-backgrounds.html)

正式版支持 Android 7.0 及以上。在主界面底部点击“检查更新”，发现新版后可在应用内下载 APK，也可使用浏览器下载。应用内下载支持进度、取消和重试，发布提供 SHA-256 或 SHA-512 时会校验摘要。下载完成后点击“安装更新”。首次安装如需授权，点击“打开安装权限设置”，允许后返回应用，再点一次“安装更新”。Android 12 及以上通过 `PackageInstaller.Session` 请求免确认自更新（是否免确认仍由系统判定），其余情况在系统界面确认安装。[应用更新 Spec](docs/specs/app-update.html)

## 验证

Gradle 从 JitPack 获取固定版本 `v0.6.0`（组件已迁移至 `zerofancy/updater-suite`）。[Updater Suite](https://github.com/zerofancy/updater-suite/releases/tag/v0.6.0)

Release 默认通过系统钥匙圈签名，首次配置见 [Gradle 钥匙圈签名说明](docs/keyring-signing.html)。配置完成后直接运行 `./gradlew :app:assembleRelease`。

```sh
./gradlew --no-configuration-cache -PkeyringSigning=false :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
./gradlew --no-configuration-cache -PkeyringSigning=false :app:connectedDebugAndroidTest
```

单元测试覆盖递归扫描、随机选择、取色规则、背景样式 JSON 兼容性与到期边界。设备测试覆盖真实 SAF 授权、DataStore 迁移及重开文件恢复、设置界面、到期与未到期启动、隐藏补偿、定时唤起、保存失败和预览隔离。SAF 测试使用测试 APK 自带提供者与独立 DataStore 文件，不操作用户照片或应用的实际目录配置。

完整验收还需按 Spec 在目标设备完成：通过系统选择器配置真实目录并应用壁纸，连续锁屏解锁、仅亮屏不解锁、等待正式定时间隔、系统回收重建、重启设备，以及撤销目录权限。自动测试中的解锁、时钟与 Engine 通过协调器注入，DataStore 测试通过关闭实例并重开文件验证恢复，不能替代系统锁屏广播、真实进程死亡、重启与实际壁纸 Surface 的端到端验收。

2026-10-27：Debug 构建、lint、17 个单元测试和 P0110（Android 16）上的 41 个设备测试通过；上述系统级端到端验收仍待完成。

若设备已有不同签名的应用，可使用独立 Debug 包测试并保留旧安装与数据：

```sh
./gradlew --no-configuration-cache -PkeyringSigning=false -PdebugApplicationIdSuffix=.debug :app:assembleDebug :app:connectedDebugAndroidTest
```

独立包名为 `top.ntutn.awell.debug`，使用独立设置与照片授权；不传该参数时包名保持不变。模糊背景只在画面变化时生成小尺寸缓存，失败回退黑底与清晰前景，不修改原始照片。

2026-10-31：模糊拉伸背景已实现，18 项单元测试与 NX888J（Android 16）上的 51 项设备测试通过，Debug 构建及 lint 通过（0 错误，6 项版本、旧图标资源及 KTX 建议）。已用指定照片目录的样本完成真实 SAF 授权、递归扫描、横竖照片桌面显示、两种背景切换不改 URI / 计时基线及壁纸进程终止后恢复验证。完整范围与未覆盖项见模糊背景 Spec 第 8 节。

2026-11-26：新增暗色微纹理与低多边形拼贴，使用整张照片的有界样本取色，缓存静态渐变、原生像素细颗粒及矢量三角网格，不增加全屏位图。29 项单元测试与 Android 15（API 35）隔离模拟器上的 70 项设备测试通过，Debug 构建及 lint 通过（0 错误、3 项既有建议）。尚未完成真机与实际壁纸 Surface 的人工视觉验收；详细规则见取色背景 Spec。

2026-11-26：正式发布 **1.0.5（versionCode 6）**，分发 ID 为 22。签名与线上 1.0.4 兼容，Release 构建、29 项单元测试与 Release lint 通过（0 错误、3 项既有建议）。同一通用 APK 发布至 Android ARM64 / X86_64 更新目标，已核实两目标公开版本，并回下载校验 SHA-256。

- [下载 AWell 1.0.5 正式 APK](https://shared-files.ntutn.top/20261126/assets/9c9d2ab6-a368-47b3-80a9-10ca58b370bf/AWell-1.0.5-6.apk)
- SHA-256：`59762b4345db30ddb1bb2e9b808e4ca269f253e4d41efebbe0b21d5913b8ee73`

2026-12-05：正式发布 **1.0.6（versionCode 7）**，分发 ID 为 26。新增全屏预览模式（共用桌面壁纸渲染管线，按目录扫描顺序每 5 秒切换，未选目录显示纯背景效果，返回键退出）。签名与线上 1.0.5 兼容，Release 构建、30 项单元测试与 Release lint 通过（0 错误、0 警告）。同一通用 APK 发布至 Android ARM64 / X86_64 更新目标，已核实两目标公开版本，并回下载校验 SHA-256。

- [下载 AWell 1.0.6 正式 APK](https://shared-files.ntutn.top/20261205/assets/ffca66bd-6f84-43e6-93f1-a651b8e52402/AWell-1.0.6-7.apk)
- SHA-256：`3c442b072b287a5a888ed8564e6769fff84f38265c00304dc76c267a40c7f3b9`

2026-12-12：正式发布 **1.0.7（versionCode 8）**，分发 ID 为 33。预览模式改为无放回随机轮播（每次打开重新随机打乱，轮次结束后重洗且不与上一张连续重复），自动更换由解锁更换调整为锁屏更换。签名与线上 1.0.6 兼容，Release 构建、33 项单元测试与 Release lint 通过（0 错误、0 警告）。同一通用 APK 发布至 Android ARM64 / X86_64 更新目标，已核实两目标公开版本，并回下载校验 SHA-256。

- [下载 AWell 1.0.7 正式 APK](https://shared-files.ntutn.top/20261212/assets/62755056-9320-442e-bb3c-036d6f6ee618/AWell-1.0.7-8.apk)
- SHA-256：`8882ca47b6d0d9bc06f86f2b280543d4ba3104d18a79aa1535e0da9f4f5a12ca`

2026-12-27：正式发布 **1.0.8（versionCode 9）**，分发 ID 为 41。界面主题升级为 Android 12+ 动态取色（Material You）+ 完整 Material 3 兜底色板，并包含 `updater-suite v0.6.0` 应用内更新组件升级。签名与线上 1.0.7 兼容，Release 构建、33 项单元测试与 Release lint 通过（0 错误、4 项既有建议）。同一通用 APK 发布至 Android ARM64 / X86_64 更新目标，已核实两目标公开版本，并回下载校验 SHA-256。

- [下载 AWell 1.0.8 正式 APK](https://shared-files.ntutn.top/20261227/assets/8a0ece47-015d-432e-9b93-8d7648d442df/AWell-1.0.8-9.apk)
- SHA-256：`4b7702f604a379f66182eae57780c36ba1f7e1dfea8498a2a1cb8d586fb486b6`

2027-01-01：正式发布 **1.0.9（versionCode 10）**，分发 ID 为 47。重构主界面为 Material 3 分组卡片布局：顶部新增可实时联动背景效果与夜间调暗的竖屏预览舞台（点击可进全屏预览），画面效果升级为 2×2 竖屏画框卡片并收纳夜间调暗，定时更换间隔升级为胶囊直选，底部常驻预览与设置动态壁纸操作栏，版本与检查更新收为静默页脚。签名与线上 1.0.8 兼容，Release 构建、36 项单元测试、NX888J 上的 8 项 `MainScreenTest` 设备测试与 Release lint 通过（0 错误、4 项既有建议）。同一通用 APK 发布至 Android ARM64 / X86_64 更新目标，已核实两目标公开版本，并回下载校验 SHA-256。

- [下载 AWell 1.0.9 正式 APK](https://shared-files.ntutn.top/20270101/assets/2ffb42f3-5cd4-429d-a8c2-6d84c08bcb9d/AWell-1.0.9-10.apk)
- SHA-256：`0afc3bc40fca0ee2776a48c76dca212dab7232613467d608c11cb0ceaa573bfe`
