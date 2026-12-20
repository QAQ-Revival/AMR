# AMR

明日方舟专用的 Android Mod 管理器。

## 功能

- 通过 Root 或 Shizuku 读写游戏资源
- 导入 zip、7z、rar、文件夹或 `.ab`，导入时可改名；每个 `.ab` 是一个独立的 MOD，按干员和内容类型（原皮、皮肤、动态立绘、语音等）归类
- 在「剧情」里按主线章节、活动、集成战略和干员密录查看 CG 与立绘。共用的 MOD 只有一个开关，切换前可查看关联剧情。没有可靠名称的资源保留原文件名。
- 导入记录：每次导入单独成组，导错了可以整批删除
- 导入大整合包时进度对话框可以收起，进度留在实况通知和首页右上角
- 一键开关 MOD，多个 MOD 可叠加在同一资源包上
- 游戏更新后自动修复：以新版资源包为底重新应用 MOD，更新新增的内容会保留
- 编辑 MOD 时可左右滑动查看大图，点星标设为封面，点叉号移除，也可批量添加图片。长按干员和剧情详情中的 MOD 卡片可以刷新、编辑或删除，刷新时保留自选图片
- 在卡片和全屏预览中左右滑动，先切换精英阶段、视角或表情，到头再切换外层标签。放大后单指拖动图片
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

### 设备资源索引

AMR 从所选客户端的资源清单、游戏 APK 和下载目录读取剧情脚本与数据表，按服务器缓存引用和名称。切回应用、检查游戏更新或在设置里同步时，只有改变的包需要读取。脚本包内按内容摘要复用未变化的条目。游戏尚未下载完整时沿用上次成功的索引，首次读取前使用内置数据。已有 MOD 通过游戏路径和资源 ID 重新关联，无需重新导入或重绘预览。

### 更新内置备用名称

剧情关联来自 [ArknightsGameData](https://github.com/Kengxxiao/ArknightsGameData) 国服的剧情回顾、集成战略和剧情脚本。用 `python tools/update_resources.py <zh_CN/gamedata 目录>` 生成内置索引，同时更新音乐、敌人、主页背景、主题和名片名称。旧版 CG 图集的纹理 ID 对照保存在 `tools/story_atlases.json`，取自 Android 资源包的 `BundleInspector.summarize` 结果。仅当全部改动对象都能对应到图片时，才按具体图片缩小剧情范围。

## 声明

AMR 是社区工具，与鹰角网络无关，不提供任何游戏资源。修改游戏文件有风险，后果请自行承担。

还原游戏音频用到的 Vorbis 头表转换自 [python-fsb5](https://github.com/HearthSim/python-fsb5)（MIT）；Spine 骨骼读取与播放为按格式自行实现。

[MIT](LICENSE)
