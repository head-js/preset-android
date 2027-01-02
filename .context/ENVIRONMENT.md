# macOS Android 开发环境

项目版本、JDK 21 配置、Gradle Sync、构建和验收命令见 [BUILD.md](BUILD.md)。

## Android Studio 与 Java

通过 JetBrains Toolbox 管理 Android Studio Otter 3 Feature Drop 2025.2.3。IDE 使用内置 JBR 21。命令行和 Gradle 推荐 Amazon Corretto 21，使用 `/usr/libexec/java_home -V` 查看本机 JDK。升级 IDE 后请复查本机 Gradle JDK 路径。

## Android SDK

通过 Android Studio SDK Manager 管理 SDK。macOS 默认目录为 `~/Library/Android/sdk`，本地 `local.properties` 中的 `sdk.dir` 可指向同一目录。安装 Platform 36、Build Tools 35.0.0、Platform Tools，按需安装 Command-line Tools、Emulator 和 API 26 等系统镜像。

可在当前 shell 中设置以下变量。

```bash
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$PATH:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools"
```

可通过 SDK Manager 查看许可状态，或使用已安装的命令行工具，例如 `"$ANDROID_HOME/cmdline-tools/19.0/bin/sdkmanager" --licenses`。首次同步请关闭 Gradle Offline Mode。

## Maven 仓库配置

| 配置位置 | 当前仓库及用途 |
|---|---|
| `settings.gradle.kts` → `pluginManagement.repositories` | 插件解析：优先阿里云 google / central / gradle-plugin，其后保留 Google、Maven Central、Gradle Plugin Portal |
| `settings.gradle.kts` → `dependencyResolutionManagement.repositories` | 模块依赖：优先阿里云 google / central，其后保留 Google、Maven Central，以及荣耀、华为、JitPack 仓库 |
| `build.gradle.kts` → `buildscript.repositories` | TheRouter 构建插件依赖：阿里云 central、Maven Central |

- 模块依赖仓库采用 `FAIL_ON_PROJECT_REPOS`，统一在 `settings.gradle.kts` 管理，不在模块或 `allprojects` 中重复声明。
- 镜像及仓库地址维护在项目内；当前 Mac 未配置全局 Gradle `gradle.properties` 或初始化脚本。
- Gradle 仓库以以上配置为准，Maven 的 `~/.m2/settings.xml` 不控制本项目的仓库解析。
- 官方源和厂商仓库是当前配置的一部分，下载时可能直连对应站点。
