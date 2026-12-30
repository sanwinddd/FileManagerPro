# 📁 FileManager Pro — Android Java 原生实现

> **基于 Godot 文件管理器 v6 的完整 Android 原生移植，使用 Java + Material Design 3**

---

## ✨ 已实现功能

| 模块 | 类文件 | 功能描述 |
|------|--------|----------|
| 📂 **文件管理** | `FileManagerFragment.java` | 三视图(列表/网格/详情)、多选、复制/剪切/粘贴、重命名、删除、搜索、排序、面包屑导航、前进/后退 |
| 🗂️ **侧边栏** | `SidebarFragment.java` | 存储根路径、书签(最多30条)、最近访问(50条)、存储进度条、快捷工具入口 |
| 🏠 **主界面** | `MainActivity.java` | DrawerLayout 抽屉、底部 4-Tab 导航、权限申请(Android 11 MANAGE_EXTERNAL_STORAGE)、深/浅主题切换 |
| ✏️ **代码编辑器** | `CodeEditorActivity.java` | 多语言语法高亮(Java/Kotlin/Python/JS/GDScript/C++/Rust/Shell 等)、行号、查找替换、跳转行、撤销/重做 |
| 🔬 **Hex 编辑器** | `HexEditorActivity.java` | 512字节分块加载、字节编辑、十六进制序列搜索、偏移跳转、写回保存 |
| 💻 **终端** | `TerminalActivity.java` | Android Shell (`/system/bin/sh`)、命令历史(↑↓)、ANSI颜色去除、cd路径同步、快捷键条 |
| 📊 **存储分析** | `StorageAnalyzerActivity.java` | 磁盘总/已用/可用、8类文件分类统计、Top 10 大文件、后台扫描 |
| 🗜️ **ZIP 工具** | `ZipToolActivity.java` | 树形文件浏览、全部解压、条目大小显示 |
| 📦 **APK 工具** | `ApkToolActivity.java` | 文件树浏览、文本/二进制查看、resources.arsc 解析、AndroidManifest 字符串提取、签名信息展示 |
| 🤖 **AI 助手** | `AIAssistantActivity.java` | DeepSeek/Grok/Gemini/GPT-4o/GLM 多模型、对话历史、Function Calling(目录列表/文件读取)、API Key 管理 |

### 工具类
| 类 | 功能 |
|----|------|
| `FileItem.java` | 文件模型、类型检测(15+类型)、格式化大小/日期/Emoji |
| `ThemeManager.java` | MD3 深色/浅色主题色彩令牌(完整 colorSurface/colorPrimary 等) |
| `FileUtils.java` | 复制/移动/删除(递归)、ZIP创建/解压、文本读写、文件搜索、MIME类型 |
| `Prefs.java` | 书签/历史/排序/视图/AI Key 等所有设置持久化 |
| `FileAdapter.java` | RecyclerView 适配器，支持列表/网格/详情三视图，多选 |

---

## 🚀 编译说明

### 环境要求
- Android Studio Hedgehog 2023.1.1+
- JDK 17+
- Android SDK 34
- Gradle 8.4（项目已自带 Gradle Wrapper，首次运行会自动下载，无需单独安装）

### 导入步骤
1. 在 Android Studio 中选择 **Open** → 选择本项目根目录
2. 等待 Gradle sync 完成（会自动下载依赖）
3. 连接 Android 7.0+ 设备或模拟器
4. 点击 **Run** (▶)

### 命令行构建

```powershell
# Windows
.\gradlew.bat assembleDebug

# macOS / Linux
./gradlew assembleDebug
```

构建产物位于 `app/build/outputs/apk/debug/app-debug.apk`。

### 权限说明
- **Android 11+**: 需要授予"管理所有文件"权限（`MANAGE_EXTERNAL_STORAGE`），应用启动时会引导用户前往系统设置授权
- **Android 7-10**: 应用会在运行时请求 `READ/WRITE_EXTERNAL_STORAGE`

---

## 📦 依赖

```gradle
implementation 'com.google.android.material:material:1.12.0'  // MD3 组件
implementation 'com.squareup.okhttp3:okhttp:4.12.0'           // AI 网络请求
implementation 'com.google.code.gson:gson:2.11.0'             // JSON 序列化
implementation 'androidx.drawerlayout:drawerlayout:1.2.0'     // 侧边栏抽屉
```

---

## 🗂️ 项目结构

```
FileManagerPro/
├── build.gradle / settings.gradle / gradle.properties
└── app/
    ├── build.gradle
    ├── proguard-rules.pro
    └── src/main/
        ├── AndroidManifest.xml
        ├── java/com/filemanager/
        │   ├── R.java                          ← 资源 ID 桩
        │   ├── models/
        │   │   └── FileItem.java
        │   ├── utils/
        │   │   ├── ThemeManager.java           ← MD3 颜色令牌
        │   │   ├── FileUtils.java              ← 文件操作工具
        │   │   └── Prefs.java                  ← SharedPreferences 封装
        │   ├── adapters/
        │   │   └── FileAdapter.java            ← RecyclerView 适配器
        │   ├── fragments/
        │   │   ├── FileManagerFragment.java    ← 主文件浏览器
        │   │   └── SidebarFragment.java        ← 侧边栏
        │   └── activities/
        │       ├── MainActivity.java           ← 入口 Activity
        │       ├── CodeEditorActivity.java     ← 代码编辑器
        │       ├── HexEditorActivity.java      ← Hex 编辑器
        │       ├── TerminalActivity.java       ← Shell 终端
        │       ├── StorageAnalyzerActivity.java← 存储分析
        │       ├── ZipToolActivity.java        ← ZIP 工具
        │       ├── ApkToolActivity.java        ← APK 工具
        │       └── AIAssistantActivity.java    ← AI 助手
        └── res/
            ├── values/
            │   ├── strings.xml
            │   └── styles.xml                  ← MD3 主题
            └── xml/
                └── file_provider_paths.xml     ← FileProvider 路径
```

---

## 🤖 AI 配置

在 AI 助手界面点击 ⚙️，为每个服务商配置 API Key：

| 服务商 | API Key 获取地址 | 支持模型 |
|--------|-----------------|----------|
| DeepSeek | platform.deepseek.com | deepseek-chat, deepseek-reasoner |
| xAI (Grok) | console.x.ai | grok-3-mini, grok-3 |
| Google | aistudio.google.com | gemini-2.0-flash, gemini-2.5-pro |
| OpenAI | platform.openai.com | gpt-4o |
| 智谱 AI | open.bigmodel.cn | glm-4-flash |

---

## 🔧 扩展开发建议

与 Godot 版不同，原生 Android 版可以轻松扩展以下功能：

- **视频/音频播放**: 使用 `ExoPlayer` 或系统 `VideoView`
- **图片预览**: 使用 `Glide` 或 `Coil` 加载并显示缩略图
- **3D 模型查看**: 集成 `Sceneview` (ARCore based) 查看 GLB/GLTF
- **ELF/SO 分析**: 解析 ELF 头结构 (已有 `HexEditorActivity` 基础)
- **Root 功能**: 通过 `libsu` 库执行 root 命令
- **FTP/SMB**: 使用 `Apache Commons Net` 或 `SMBJ` 库
- **像素画编辑器**: 使用自定义 `Canvas` View 实现

---

## ⚠️ 注意事项

1. **Android 10+ 分区存储**: 部分系统目录可能无法访问，即使有 `MANAGE_EXTERNAL_STORAGE` 权限
2. **APK 编辑**: resources.arsc 和二进制 AndroidManifest.xml 是 Android 私有格式，完整解析需要 aapt2 或专用库
3. **Shell 命令**: 非 root 设备某些命令会受限，`su` 需要设备已 root
4. **AI API**: 各服务商 API 格式可能随时更新，建议在实际使用前验证端点

---

## 📄 许可

Apache License 2.0
