# 对页

把一本书的英文版和中文版合成一本来读。读英文累了，双击正在看的那句话，就换成中文，从同一句接着读；再换回来也一样。

安卓应用，支持手机竖屏、平板横屏与竖屏，Android 8.0 以上。

## 能做什么

**随时换语言，停在同一句**

- 双击一句话，切到它在另一种语言里的对应句；点右下角的 EN / 中，从当前页开头切换，没翻页前再点一次会回到原来那一页。
- 两个版本在手机上自动对齐，不联网。篇幅越长越久，可以看到进度。译者合并、拆分、删减段落，或者只有一边有序言和注释，都能处理。
- 对照模式：平板横屏左英右中，竖屏一段英文一段中文。
- 进度、书签按内容记录，用哪种语言读都是同一个百分比。

**查词**

- 长按英文单词，按住拖动可以选短语。内置六万五千词的离线词典，立刻给出释义。
- 接入 DeepSeek 后，会解释它在这句话里的意思和容易误解的地方；没有误解点就不写。
- 长按中文句子，看对应的英文原句。
- 查过的词连同原句、译文记入生词本，可导出为表格，再导入 Anki。

**定时**

- 设定每次最多读多久、读完至少休息多久。时间到了停在休息页，休息够了弹通知提醒。
- 只有停在阅读页时才计时。严格模式下，休息期间不能提前开始。

支持 EPUB、MOBI、AZW3（无 DRM）、TXT、HTML，以及中英混排的单个文件。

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

测试：`core/`、`timer/`、`ai/` 有单元测试。设置 `DUIYE_EVAL_DIR` 指向放有样书的目录，可以另外跑对齐准确率和 MOBI 解析测试。

## 许可

字体：Noto Serif SC、霞鹜文楷、Literata（均为 SIL OFL 1.1）。词典数据：ECDICT（MIT）。图标：Lucide（ISC）。英文断词规则：hyph-en-us。完整清单见应用内“设置 → 开源许可”。
