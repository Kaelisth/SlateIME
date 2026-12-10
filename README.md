# 砚键 · Slate IME

Android 中文 26 键输入法，支持点按全拼、声母简拼、整句滑行及英文滑行。支持 Android 8.0 起的设备，目标版本为 Android 15。解码、选词和后续词联想均在本机完成。应用仅声明振动权限，关闭系统备份。轨迹与输入上下文留在当前编辑会话内。

[版本与下载](https://github.com/Kaelisth/SlateIME/releases)

## 安装和试打

安装 APK 后打开「砚键」。点「去启用」，在系统设置中开启砚键；返回点「去选择」，将它切换为当前输入法。在页面的「本地试打」中可以直接验证以下操作。

| 操作 | 结果 |
| --- | --- |
| 点按 `nijintianzenmeyang` | 候选包含「你今天怎么样」。先点「你今天」，其余 `zenmeyang` 留在编辑框继续选「怎么样」 |
| 输入 `nh`、`nih` 或 `njtzmy` | 支持缩写和末音节补全，例如「你好」「你今天怎么样」 |
| 输入 `xi`，点「分词」，再输入 `an` | 显式音界限定为「西安」。同样可区分 `fang'an` 与 `fan'gan` |
| 横扫候选栏，或点右侧箭头 | 横向惯性滚动或打开可纵向滚动的候选网格。点任一项选词 |
| 点空格或回车 | 点按组合时，空格选首候选，回车直接提交所输拼音。下次回车执行编辑框的换行、搜索、发送或完成动作 |
| 连续滑两笔 | 第二笔开始输入时确认前一笔结果。首选保留在编辑框，点备选即可替换，紧接着点退格可整词撤回并重新选词 |
| 提交「你」 | 标为「联想」的一栏提供「好」「今天」等后续词。可以接连选取，输入新拼音即切回查词 |
| 切到「英」 | 支持点按、滑行、Shift 和双击大写锁定。滑行词之间自动留空格，逗号、句号等标点贴前词 |

字母键顶的小字符可以向上短划或长按约 300 ms 输入。长按退格约 400 ms 后连续删除。按住空格并左右移动可以调整光标。「123」打开带运算符的数字小键盘。「符」提供常用、中文标点、英文符号、数学及括号序号五类，支持翻页与锁定。数字、网址、邮箱和密码编辑框采用直输，密码字段关闭按键预览。

<img src="docs/typing.png" width="280" alt="Android 模拟器上的砚键输入界面和候选栏" />

## 构建

准备 JDK 17、Android SDK Platform 35、Build Tools 35.0.0 和 Platform Tools。设置 `ANDROID_HOME` 或在仓库根目录的 `local.properties` 指定 `sdk.dir`。首次构建需下载 Gradle 与 Maven 依赖，依赖缓存齐全后可以添加 `--offline`。

```sh
./gradlew testDebugUnitTest assembleDebug lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease lintRelease
```

推荐安装 GitHub Release 的 **`SlateIME-版本号.apk`**。它启用了 R8 和资源压缩，使用 v0.1 起沿用的开发者签名，支持覆盖升级。名为 `-ci.apk` 的中间产物使用该次 GitHub runner 的临时签名。发布流程只传递公开签名块，同时核对 APK 内容摘要和证书。Release 构建启用 R8 与资源压缩，产物为 `app/build/outputs/apk/release/app-release-unsigned.apk`，分发前需要签名。覆盖安装要求新旧签名一致。仓库仅跟踪源码，发布文件位于 GitHub Releases。

### 维护者发布

先创建对应版本的 Release 草稿，再推送与应用版本一致的 `vX.Y.Z` 标签。`.github/workflows/release-apk.yml` 会运行单测和 Lint，并上传采用临时签名的 R8 构建。下载该 `-ci.apk`，在本地用沿用的密钥和 Android Build Tools 的 `apksigner` 重签，保留 ZIP 对齐并仅启用 v2 签名。随后生成公开签名记录：

```sh
mkdir -p release-signatures
python3 tools/release_signature.py extract runner.apk signed.apk release-signatures/vX.Y.Z.json --tag vX.Y.Z
```

将新记录提交到 `main` 后，`.github/workflows/upgrade-apk.yml` 会复原并验证可升级 APK，核对 SHA-256、开发者证书、应用 ID、版本和调试标记，再将它附加到同一个 Release。签名私钥留在签名机器上。

## 工程索引

Kotlin 源码路径相对于 `app/src/main/java/dev/slate/ime/`。

| 文件 | 职责 |
| --- | --- |
| `ui/KeyboardLayout.kt`、`ui/KeyboardPanels.kt`、`ui/KeyboardView.kt`、`ui/KeyboardAccessibility.kt` | 键位热区与中心、双语与面板状态、整副键盘批绘、虚拟无障碍按键 |
| `input/TouchStateMachine.kt`、`ui/SwipeTrailView.kt` | 双指交叠点按、按键副字符、滑行、退格连删、空格移光标和贝塞尔拖尾 |
| `ui/CandidateBarView.kt` | 同一候选列表的横向条、展开网格、联想标签和点击分发 |
| `ui/GlassTheme.kt`、`ui/GlassSurfacePainter.kt`、`ui/LiquidGlassShader.kt` | 主题和降级、按实际尺寸映射的高光、局部光学材质 |
| `decoder/SwipeDecoder.kt`、`decoder/SwipePinyinDecoder.kt`、`decoder/GlideGeometry.kt` | 轨迹契约、中英文模板检索、跨屏幕比例的坐标换算 |
| `decoder/StrokeLattice.kt`、`decoder/SyllableBeam.kt` | 构造可能经过的按键与转折/驻留点，搜索消耗完整轨迹的音节序列 |
| `engine/Lexicon.kt`、`engine/ReadingIndex.kt`、`engine/PinyinEngine.kt`、`engine/LocalPinyinEngine.kt` | 拼音边界、全拼/简拼索引、句子组合、多来源候选排序与后续词 |
| `ime/EditorSession.kt`、`ime/AndroidEditor.kt`、`ime/SwipeImeService.kt` | 部分选词与组合生命周期、宿主光标与 Unicode 删除、输入事件顺序、几何重建和窗口安全区 |
| `setup/SetupActivity.kt` | 系统启用状态、选择器、深浅主题试览、本地试打与安全区 |
| `app/src/main/assets/{pinyin_lexicon,next_word_lexicon,en_lexicon}.tsv` | 中文读音及权重、后续词搭配及权重、英文词及权重 |
| `app/src/main/AndroidManifest.xml`、`app/src/main/res/xml/method.xml` | 权限、Direct Boot 输入服务、图标与输入法声明 |
| `app/build.gradle.kts`、`app/proguard-rules.pro`、`gradle/wrapper/` | 构建、Lint、Release 压缩和入口保留 |
| `app/src/test/java/dev/slate/ime/` | 引擎、滑行、编辑会话、触摸与面板的 JUnit4 回归测试 |

## 解码和扩展

**轨迹到拼音。** 短词使用 32 个等弧长采样点，综合位置、归一化形状、首尾、路径长度、折返量及对数词频。首尾邻域以键距计，初筛 1.35，召回不足时扩大至 2.0。长轨迹上从局部极值、转折和驻留构造按键序列的有向图，在合法音节前缀树上保留宽度 32 的候选束。仅接受覆盖轨迹终点的连续音节，词库外的整句可由已有音节和短词组合得到。几何上相近的路径有歧义，候选供手动选择。

**拼音到汉字。** 词条以无调小写拼音保存，`v` 表示 ü，多音节可用单引号标明音界。每个候选携带消耗的原始字符数。输入引擎在合法边界上进行 N-best 动态规划，结合词频和局部搭配，合并整句、整词、前缀补全、简拼及开头同音字，去重并保留可部分提交的中间结果。上屏后的后续词先取最长匹配词尾，再补较短上下文。点按时先在宿主更新拼音，再在后台查询候选。新输入取消过时查询，空格只等待当前读法，回车直接提交原文。长缓冲采用线性空间回溯保留完整首选。

**词表。** 共 419 种合法单音节、3,832 个不同汉字、4,402 个二至四字词、3,266 个英文词。联想表有 118 个上下文，每组 8 项，共 944 条搭配。中英文条目、读音、搭配和人工排序由本项目整理。中文排序还采用了 88,659 条去重普通话例句的句内命中数，校准单字、日常词以及多音字读法的相对权重。例句只用于汇总统计。权重反映本词表的排序取舍，语域、地区及个人使用习惯会影响候选命中率。[统计语料来源：Tatoeba 普通话例句](https://downloads.tatoeba.org/exports/per_language/cmn/)

**接入 Rime。** 实现 `PinyinEngine` 的 `lookup(raw)`、`candidates(pinyin)`、`displaySpelling(raw)` 与 `predict(context)`，在 `SwipeImeService.onCreate()` 创建适配器。返回 `WordCandidate(text, consumed)` 时按原始 UTF-16 偏移报告消耗量，计入手动插入的音界。词典和方案随包提供，有状态的原生会话应串行访问并在服务销毁时释放。

**接入端侧 ONNX。** 实现 `SwipeDecoder.decode(path)`。输入为带时间戳的归一化坐标点，输出按置信度排序的 `PinyinCandidate`。由 `SwipeImeService.prepareTemplates()` 注入当前布局的键心，词表或模型随 APK 打包。布局改变时取消旧任务，模型的重采样和置信度标定须与训练时一致。

## 绘制与兼容

| 环境 | 绘制方式 |
| --- | --- |
| API 26–30 | 半透明中性底板与 Canvas 多层高光 |
| API 31–32 | 系统允许时使用 IME 窗口背景模糊，键帽与局部高光由 Canvas 绘制 |
| API 33–35 | 在支持的硬件画布上通过 RenderEffect、RenderNode 和 RuntimeShader 对候选或预览等局部键盘内容做边缘折射、亚像素色散及定向细边。着色失败或软件绘制时回退到 Canvas |
| 高对比度、关闭动画或省电 | 实色键帽和面板，关闭光学透镜、弹簧及拖尾 |

宿主应用的底层像素由系统窗口合成器处理。AGSL 仅采样键盘自身绘制的局部内容。字母键在单个 View 批量绘制，渐变矩阵、画刷和轨迹缓存复用。API 30+ 在支持设备上使用振动原语，其他情况使用系统按键反馈。

## 验证范围

使用 JDK 17 在 Linux 上完成离线构建。66 项 JUnit4 用例全部通过，Debug 与启用 R8 的 Release 构建成功，两套 Lint 均无问题。JUnit 覆盖实际词表上横竖键位的 240 笔带噪短词、4 个未收录整句的连续轨迹、折返、英文词、手势及面板、显式分词、长拼音缓冲和查询取消。以宿主 JVM 查词为例，`nihao` 有 16 项、`xiexie` 有 26 项、`shi` 有 62 项；同一输入只保留不同的文字结果。

在 Android 8.0 模拟器中，用系统多触点事件验证了双指先后输入、上滑与长按副字符、数字盘、数学符号锁定翻页、双击 Shift、空格移光标和长按退格。在 Android 15 模拟器中，用真实编辑框验证了长句点按和单笔滑行、展开选前缀、续选余串、回车清空、联想和两笔滑行后的整词撤回。截图取自 Android 15 模拟器。物理设备上的 120 Hz 帧时间、触感及厂商窗口模糊效果仍待测量。
