# 砚键 · Slate IME

Android 8.0–15（API 26–35）中文全拼输入法。点按和滑行共用同一副 QWERTY 键位。词表、模板和转换引擎随 APK 安装，轨迹只在内存中处理。应用仅声明普通振动权限。

[下载 v0.1.0 Debug APK](https://github.com/Kaelisth/SlateIME/raw/refs/heads/main/downloads/v0.1.0/SlateIME-debug.apk) · [查看发布说明和 SHA-256](https://github.com/Kaelisth/SlateIME/releases/tag/v0.1.0)

## 在手机上使用

1. 下载并安装上方的 APK。打开「砚键」，点「去启用」，在系统输入法设置中启用它。
2. 返回砚键，点「去选择」，在系统选择器里选中砚键。
3. 点「本地试打」。先点按 `w o`，再用一笔划过 `k → e → y → i`，最后点按 `m a` 和空格，编辑框会显示「我可以吗」。

<img src="docs/typing.png" width="280" alt="Android 15 模拟器中输入了「我可以」，键盘上方显示 keyi 及汉字候选" />

## 从源码构建

1. 安装 JDK 17、Android SDK Platform 35、Build Tools 35.0.0 和 Platform Tools。将 `ANDROID_HOME` 指向 SDK，或在项目根目录的 `local.properties` 设置 `sdk.dir`。
2. 在项目根目录执行下面的命令。首次构建需要获取 Gradle 和 Maven 依赖。缓存就绪后可在 Gradle 命令中加 `--offline`。

```sh
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

点按时，编辑框保留拼音组合串。点候选接受对应的词，敲空格接受首选。继续滑行也会先确认点按的词。滑行松手自动提交首选，候选栏可横向滚动，点其他词可替换。紧接着的第一次退格撤回整词，第二次按 Unicode 码点删除。移动光标、切换编辑器或继续键入会结束当前整词撤回机会。在数字和密码输入框使用直输，密码按键关闭预览。

## 工程索引

Kotlin 主源码位于 `app/src/main/java/dev/slate/ime/`。下表前七行的路径均相对此目录。

| 位置 | 职责 |
| --- | --- |
| `setup/SetupActivity.kt` | 系统启用状态、输入法选择器、复用实际键盘的日夜预览和试打编辑框 |
| `ui/KeyboardLayout.kt`、`ui/KeyboardView.kt`、`ui/KeyboardAccessibility.kt` | 键帽、热区和归一化中心，触摸分发、批量绘制和读屏虚拟按钮 |
| `ui/GlassTheme.kt`、`ui/GlassSurfacePainter.kt`、`ui/LiquidGlassShader.kt` | 配色与动态降级、缓存画刷、局部透镜的 AGSL 程序 |
| `ui/CandidateBarView.kt`、`ui/SwipeTrailView.kt`、`input/TouchStateMachine.kt` | 拼音与候选、带时间戳的二阶贝塞尔拖尾、点滑判定 |
| `decoder/SwipeDecoder.kt`、`decoder/SwipePinyinDecoder.kt` | 轨迹契约、拼音置信度、模板构建和检索 |
| `engine/Lexicon.kt`、`engine/PinyinEngine.kt`、`engine/LocalPinyinEngine.kt` | TSV 索引、汉字转换契约、音节切分与词频排序 |
| `ime/SwipeImeService.kt`、`ime/EditorSession.kt`、`ime/AndroidEditor.kt` | IME 生命周期、后台任务顺序、组合文本、候选替换、整词撤回和光标同步 |
| `app/src/main/assets/pinyin_lexicon.tsv` | UTF-8 原创词表。每行依次为无调全拼、汉字、正整数权重，以制表符分隔 |
| `app/src/main/AndroidManifest.xml`、`app/src/main/res/xml/method.xml`、`app/src/main/res/values{,-v31}/ime.xml` | IME 注册、中文子类型和窗口主题 |
| `settings.gradle.kts`、`build.gradle.kts`、`app/build.gradle.kts`、`gradle/wrapper/` | Gradle 8.10.2、AGP 8.7.3、Kotlin 2.1.21 和 JVM 17 |

单测在 `app/src/test/java/dev/slate/ime/`，包括 `input/TouchStateMachineTest.kt`、`decoder/SwipePinyinDecoderTest.kt`、`engine/LocalPinyinEngineTest.kt`、`ime/EditorSessionTest.kt`。

## 材质与触摸

| 条件 | 窗口与键盘 |
| --- | --- |
| API 26–30 | 半透明中性底板、Canvas 层叠、缓存的渐变细边和触点径向高光 |
| API 31–32 | 在系统允许跨窗口模糊时，为半透明 IME 窗口设置背景模糊半径。厂商关闭该能力时使用半透明底板 |
| API 33–35 | 在上述底板上，硬件 Canvas 用单 pass AGSL 绘制首候选、预览和按压透镜。着色器根据圆角矩形 SDF 法线弯折局部程序光场，以亚像素 RGB 偏移、定向细边及菲涅尔项表现厚度。软件 Canvas 与着色器初始化失败时走 Canvas 绘制 |
| 高对比度、关闭动画或省电 | 实色面板和键帽，关闭模糊、透镜光效、弹簧和拖尾 |

宿主像素由 Android 合成器处理，AGSL 的输入只有键盘局部坐标、颜色与触点。26 个字母在同一个绘制循环中完成。键位热区、画刷、轨迹数组及拖尾路径复用，只有松手提交解码时才复制这一笔的点。API 30+ 在振动器支持时使用 `PRIMITIVE_TICK`，其他设备使用系统键盘反馈。

字母键移动超过 0.55 个键宽或离开起始热区时开始滑行。功能键与符号键移出热区会取消这次点按。松手、取消和多指中断都会清理手势状态。

## 解码与扩展

- **轨迹转拼音。** 键盘尺寸变化时预计算理想折线。用户轨迹和模板均按弧长重采样为 32 点。起止位置先筛选邻近键桶，再结合位置、去平移与尺度后的形状、首尾点及长度差异评分，输出最多 8 个拼音候选。
- **拼音转汉字。** 全拼直接命中时综合几何置信度与词频排序。未直接命中时，用动态规划搜索合法音节边界，再在这些边界间组合词条。使用小写 ASCII、`v` 代表 ü，音调省略，ê 归入 e。内置 419 种单字音节、2,834 条单字读音和 2,628 个不同的二至四字词，合计 5,462 行。词频为人工设定的相对排序权重。
- **替换为 Rime。** 实现 `PinyinEngine.candidates(List<PinyinCandidate>): List<String>`，在 `SwipeImeService.onCreate()` 的 `conversion` 初始化点替换 `LocalPinyinEngine`。适配层可逐条送入全拼、提取候选并合并几何分数。Rime 方案与词典放入应用资源，在本地初始化。适配层应串行访问有状态的原生会话，在服务销毁时释放它。
- **替换为 ONNX。** 实现 `SwipeDecoder.decode(List<Vec2>): List<PinyinCandidate>`。输入点以整副键盘宽高归一化。用 `prepareTemplates()` 获得这次布局的字母中心，在此处绑定新解码器。模型会话可跨布局复用，其重采样、输入张量与置信度标定须跟随训练定义，输出拼音按置信度降序。模型和运行时可随扩展版本打包。
- **编辑器线程。** 每个编辑会话顺序消费键盘动作。词表加载走 IO，模板和两级解码走后台计算线程，`InputConnection` 更新回到主线程。宿主移动光标或更换输入框时，会话取消在途结果。整词删除前再次比对光标前的确切文本。

应用界面、图标、着色器、输入逻辑与词表均为本项目编写。字体使用 Android 系统字体。工程使用官方 Gradle Wrapper，运行时依赖 Kotlin 标准库及 Coroutines，测试使用 JUnit4。

## 验证

```sh
./gradlew testDebugUnitTest assembleDebug lintDebug --offline --warning-mode all
```

JUnit4 覆盖点滑交替、越界、手势取消后的状态、全词表解码、音节切分、词频排序、整词撤回，以及编辑器在写入返回前同步报告光标的情况。滑行准确性测试使用实际横竖键位，在五个拼音上各生成 24 组带偏移、圆角和非匀速采样的轨迹，共 240 笔。延迟测试在主机 JVM 预热后计时 100 次，仅计轨迹到拼音这一阶段。

已用 JDK 17 对源码包进行干净离线构建。26 项 JUnit4 用例全部通过，Lint 无问题。240 笔噪声轨迹全部命中目标拼音 Top-3。在一次完整构建的主机 JVM 上，2,923 个拼音模板的阶段一延迟中位数为 0.045 ms，P95 为 0.079 ms。

Android 8.0 模拟器的真实编辑框验证了点按「你好」、滑行追加「谢谢」、选词替换为「写写」及连续两次退格。该系统开启高对比度文本后，正在显示的键帽和底板切换为预设实色。Android 15 模拟器验证了点按与滑行混输「我可以吗」、系统深色且关闭动画时的不透明键盘，以及三键导航下的键盘布局。120 Hz 真机帧率、触觉强度和 OEM 跨窗口模糊效果仍需在相应设备上测量。
