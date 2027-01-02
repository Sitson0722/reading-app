# 对页

把一本书的英文版和中文版合成一本来读。读英文累了，双击正在看的那句话，就换成中文，从同一句接着读；再换回来也一样。

- **安卓**：手机竖屏、平板横屏与竖屏，Android 8.0 以上。
- **Ubuntu**：20.04 以上，64 位。功能相同，操作换成鼠标和键盘，见[下文](#ubuntu-版)。

## 能做什么

**随时换语言，停在同一句**

- 双击一句话，切到它在另一种语言里的对应句；点右下角的 EN / 中，从当前页开头切换，没翻页前再点一次会回到原来那一页。
- 两个版本在手机上自动对齐，不联网。篇幅越长越久，可以看到进度。译者合并、拆分、删减段落，或者只有一边有序言和注释，都能处理。
- 对照模式：平板横屏左英右中，竖屏一段英文一段中文。
- 进度、书签按内容记录，用哪种语言读都是同一个百分比。

**查词**

- 长按英文单词。内置离线词典，收六万五千词和四万多条短语，立刻给出释义。
- 长按后接着拖，可以选几个词，当成一个整体来解释；松手后拖选区两端的手柄还能改。认得变形和被隔开的短语（gave up、pick the book up）。最多选到一整句，这时讲大意和句子结构。
- 接入 DeepSeek 后，会解释它在这句话里的意思和容易误解的地方；没有误解点就不写。
- 长按中文句子，看对应的英文原句。
- 查过的词连同原句、译文记入生词本，可导出为表格，再导入 Anki。

**定时**

- 设定每次最多读多久、读完至少休息多久。时间到了停在休息页，休息够了弹通知提醒。
- 只有停在阅读页时才计时。严格模式下，休息期间不能提前开始。

支持 EPUB、MOBI、AZW3（无 DRM）、TXT、HTML，以及中英混排的单个文件。

## Ubuntu 版

安装：`sudo apt install ./duiye_版本_amd64.deb`，不需要另装 Java。书和生词在 `~/.local/share/duiye`，设置在 `~/.config/duiye`，卸载时不会删。与手机之间不同步。

| 操作 | 作用 |
| --- | --- |
| 双击句子，或 `Tab`、`L` | 切换语言 |
| 右键点单词 | 查词 |
| 按住左键拖过几个词 | 当成一个短语查；`Shift`+单击可以改选区的终点 |
| 右键点中文句子 | 看英文原句 |
| 滚轮、方向键、空格、单击两侧 | 翻页 |
| `P` `T` `S` `N` `B` `M` | 对照、目录、外观、夜间、书签、菜单 |
| `+` `-` | 字号 |
| `F11`、`Esc`、`Ctrl+Q` | 全屏、返回、退出 |

- 导入时可以把文件拖进窗口，也可以在文件管理器里用“对页”打开。
- 关掉窗口后，休息够了仍会弹通知。关机或注销后提醒会丢失。Ubuntu 22.04 及更早的系统上，点通知不能直接回到书里。
- 朗读需要 `speech-dispatcher`；界面没跟上系统缩放时，可以用 `DUIYE_SCALE=1.5 duiye` 指定倍数。

## 让 AI 帮忙对齐

通常不需要。译本改动大、对齐有存疑的段落时，可以在“书籍信息”里复制一份编好号的文本，发给任意 AI（Claude、ChatGPT 等），再把回复粘贴回来。

也可以让 AI 先把两本书整理成一份双语文本再导入，要求写在 [docs/AI处理要求.md](docs/AI处理要求.md)，应用里“设置 → 交给 AI 处理的要求”能一键复制。

## 构建

标准工程，需要能访问 Google Maven：用 Android Studio 打开，或运行

```
./gradlew :app:assembleRelease
```

不能访问 Google Maven 时，用 `offline/` 里的流程。它从 NuGet 取 AndroidX，直接调用 SDK 自带的 aapt2、R8、zipalign、apksigner，编译的是同一份源码：

```
cd offline
python3 fetch_deps.py
ANDROID_HOME=/path/to/sdk gradle assembleRelease    # 或 assembleDebug、test
```

需要 JDK 21、SDK Platform 36、Build-Tools 36.1.0。成品在 `offline/build/outputs/`。

### Ubuntu 版

`desktop/` 直接编译 `app/` 里的同一份源码，安卓的接口由 `desktop/shim/` 用 Skia、SQLite 等实现。依赖来自 Maven Central，少数几个 AndroidX 包取自 `offline/deps`，要先运行过 `offline/fetch_deps.py`。

```
cd desktop
gradle run                                   # 或 test
gradle installLibs
JPACKAGE_JDK=/path/to/jdk21 pkg/build_deb.sh # 成品在 desktop/build/package/
```

`JPACKAGE_JDK` 请用 Temurin、Microsoft 等可移植的 JDK，它会被裁剪后装进安装包。

### 签名

发布密钥备份在 `keystore/duiye-release.p12`（别名 `duiye`），有口令保护。仓库是公开的，所以口令没有放进来。构建发布版时在根目录新建 `keystore.properties`：

```
storePassword=你的口令
```

或者设置环境变量 `DUIYE_STOREPASSWORD`。换了密钥的安装包不能覆盖安装旧版本，请保管好口令。

## 代码结构

| 目录 | 内容 |
| --- | --- |
| `core/` | 纯 Kotlin，不依赖安卓：书籍解析、双语对齐、位置换算、断行排版 |
| `reader/` | 阅读页：分页、翻页、滚动、对照、手势、查词卡片 |
| `timer/` | 计时规则与到点提醒 |
| `ai/` | DeepSeek 接口与查词提示词 |
| `data/` | 书库、设置、生词本 |
| `ui/` | 书架、导入、生词、定时、设置 |
| `platform/` | 与系统打交道的部分；桌面版在 `desktop/src/platform/` 有对应的一份 |

测试：`core/`、`timer/`、`ai/` 有单元测试。设置 `DUIYE_EVAL_DIR` 指向放有样书的目录，可以另外跑对齐准确率和 MOBI 解析测试。

## 许可

字体：Noto Serif SC、霞鹜文楷、Literata（均为 SIL OFL 1.1）。词典数据：ECDICT（MIT）。图标：Lucide（ISC）。英文断词规则：hyph-en-us。完整清单见应用内“设置 → 开源许可”。
