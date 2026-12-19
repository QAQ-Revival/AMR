# AMR

明日方舟专用的 Android Mod 管理器。

## 功能

- 通过 Root 或 Shizuku 读写游戏资源
- 导入 zip、7z、rar、文件夹或 `.ab`，导入时可改名；每个 `.ab` 是一个独立的 MOD，按干员和内容类型（原皮、皮肤、动态立绘、语音等）归类
- 导入记录：每次导入单独成组，导错了可以整批删除
- 导入大整合包时进度对话框可以收起，进度留在实况通知和首页右上角
- 一键开关 MOD，多个 MOD 可叠加在同一资源包上
- 游戏更新后自动修复：以新版资源包为底重新应用 MOD，更新新增的内容会保留
- 用 MOD 自带的图片做预览；没有图片时由资源包渲染：动态立绘和小人取 Spine 的一帧，其余取立绘
- 内置 AB 预览器：MOD、游戏内某个干员的资源和任意 `.ab` 文件都能直接查看——播放动态立绘（含登场与半身像）和战斗、基建小人的各个动作，查看立绘、剧情立绘的表情差分和其他贴图，播放语音与音乐；只读取，不复制文件
- 中英文界面，支持实况通知、预测性返回和快捷设置磁贴

## 下载与要求

在 [Releases](../../releases) 下载 APK。

- Android 12 及以上
- 已安装 Root 或 Shizuku
- 支持官服、B 服、国际服、日服、韩服和繁中服

## 构建

```shell
./gradlew :app:assembleRelease
```

签名配置从 `local.properties` 或环境变量读取，共四项：`AMR_KEYSTORE_PATH`、`AMR_KEYSTORE_PASSWORD`、`AMR_KEY_ALIAS`、`AMR_KEY_PASSWORD`。

界面可以不装到手机上直接在电脑上预览：`preview` 模块用 Compose Desktop 渲染同一套界面代码，数据是示例数据。

```shell
./gradlew :preview:run
./gradlew :preview:run --args="shots build/shots sheets"
```

第一条打开一个手机大小的窗口（F1 切换语言，F2 切换深浅色，F3 切换场景，Esc 返回）；第二条把各页面渲染成截图，加 `dark`、`en`、`noglass` 可换主题、语言和关闭玻璃效果。

发版时修改 `app/build.gradle.kts` 中的 `versionName`，然后推送 `vX.Y.Z` 标签。GitHub Actions 会构建、签名并发布。

## 声明

AMR 是社区工具，与鹰角网络无关，不提供任何游戏资源。修改游戏文件有风险，后果请自行承担。

还原游戏音频用到的 Vorbis 头表转换自 [python-fsb5](https://github.com/HearthSim/python-fsb5)（MIT）；Spine 骨骼读取与播放为按格式自行实现。

[MIT](LICENSE)
