# preset-android 构建指南

## 模块与版本

| 模块 | 包名和 namespace | 用途 |
| --- | --- | --- |
| `:app` | `com.lisitede.preset.android.app` | 演示应用，applicationId 同包名，依赖本地两个库，不发布到 JitPack |
| `:permission` | `com.lisitede.preset.android.permission` | 权限库，使用独立 Tag 发布 AAR |
| `:deviceinfo` | `com.lisitede.preset.android.deviceinfo` | 设备信息库，使用独立 Tag 发布 AAR |

三个模块使用 JDK 21、Java 源码和字节码目标 21、Kotlin JVM 21、compileSdk 36、minSdk 26。演示应用的 targetSdk 为 36。构建使用 Gradle Wrapper 8.14.3、AGP 8.10.1、Kotlin 和 KAPT 2.2.0。无需单独安装 Gradle 或 Kotlin。

## 配置开发环境

1. 安装 JDK 21，推荐 Amazon Corretto 21。安装 Android Studio Otter 3 Feature Drop 2025.2.3 和 Android SDK Platform 36、Build Tools 35.0.0、Platform Tools。macOS 的 SDK 路径和仓库说明见 [ENVIRONMENT.md](ENVIRONMENT.md)。
2. 在终端配置 JDK。下列命令适用于 macOS，在项目根目录执行。

```bash
export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
export PATH="$JAVA_HOME/bin:$PATH"
java -version
javac -version
./gradlew --version
```

3. 在 Android Studio 的 Settings → Build, Execution, Deployment → Build Tools → Gradle 中选择项目 Wrapper，Gradle JDK 选择 JDK 21。使用 `GRADLE_LOCAL_JAVA_HOME` 时，确认本地 `.gradle/config.properties` 的 `java.home` 指向有效的 JDK 21。IDE 自身可以继续使用内置 JBR。执行 Sync Project with Gradle Files。
4. 确认命令行的 Launcher JVM、Daemon JVM 和 Android Studio 的 Gradle JDK 都使用 Java 21。三个模块通过 `jvmToolchain(21)` 选择编译器。不要提交个人 JDK 路径。
5. 使用 `ANDROID_HOME` 或本地 `local.properties` 的 `sdk.dir` 指定 SDK。构建演示应用时，Secrets 插件读取 `local.properties`，缺失项回退到 `local.defaults.properties`。需要实际服务时在本地配置 `VITE_APP_APPSFLYER_KEY` 和 `VITE_APP_GUANCE_SITE`，不要提交密钥。

## 构建与运行

旧检出目录可能保留 TheRouter 生成的路由表。首次迁移时，若下列文件仍含旧类名，先备份并移出源码目录，避免出现 `Multiple Activity to single Url`。Gradle clean 不会移除 assets 中的文件。

```bash
routes=app/src/main/assets/therouter/routeMap.json
if [ -f "$routes" ] && grep -Fq 'com.lisitede.preset.preset.' "$routes"; then
    mv "$routes" "$(mktemp -d)/routeMap.json"
fi
./gradlew clean
./gradlew :app:assembleDevDebug :app:assemblePrdDebug \
  :app:assembleDevRelease :app:assemblePrdRelease \
  :deviceinfo:assembleRelease :permission:assembleRelease
./gradlew :app:lintDevDebug :app:lintPrdDebug :deviceinfo:lintDebug :permission:lintDebug
```

APK 位于 `app/build/outputs/apk/<flavor>/<buildType>/`，AAR 位于各库的 `build/outputs/aar/`。Release 沿用原有签名设置。安装调试包并启动演示应用可执行以下命令。

```bash
./gradlew :app:installDevDebug
adb shell am start -W -n com.lisitede.preset.android.app/.SplashActivity
```

应用 ID 变更后，旧应用和新应用可以共存，数据与权限各自独立。dev 和 prd 仍共用一个应用 ID。检查首页、登录、详情、个人中心、计划页面及返回路径，确认路由表与导航图使用相同的类名。涉及外部服务时另行检查新应用 ID 的登记情况。

## 字节码与低版本运行

```bash
for module in app deviceinfo permission; do
    file=$(find "$module/build/tmp/kotlin-classes" -name '*.class' -print -quit)
    javap -verbose "$file" | grep 'major version'
done
javap -verbose "$(find app/build/intermediates/javac -name BuildConfig.class -print -quit)" | grep 'major version'
```

预期 JVM class 的 major version 为 65。两个库的源码均为 Kotlin，Java 编译任务可能显示 NO-SOURCE。检查发布产物时解压 AAR 中的 classes.jar。APK 内为 DEX，不能直接用 javap 检查。

Java 21 的编译目标不保证 Android 8.0 提供所有 JDK API。关注 Lint 的 NewApi 报告，尤其是集合方法在不同 API 上的解析。回归时覆盖 API 26 和目标 API，检查权限、媒体访问和设备信息。

## JitPack 构建

演示应用通过 `project(":permission")` 和 `project(":deviceinfo")` 直接使用源码。两个库各自维护 `libraryVersion`，Tag 分别为 `permission-X.Y.Z` 和 `deviceinfo-X.Y.Z`。每次 JitPack 构建只处理 Tag 指定的库和对应的 `z-build-info`。

`publishToMavenLocal` 在 JitPack 构建机上准备 AAR 和元数据，供 JitPack 收集。项目没有单独的远程 Maven 发布流程。具体坐标、版本校验与接入说明见 [JitPack.md](JitPack.md)。
