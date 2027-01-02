# preset-android 的 GitHub + JitPack 发布与接入

当前开发分支使用 [Java 21](BUILD.md)，演示应用只引用本地模块，不发布到 JitPack。Permission 和 DeviceInfo 使用独立的 JitPack Tag，每次只构建对应的库及辅助产物。以下保留 2026-12-29 的远程接入记录，示例版本为 [permission-0.0.2](https://jitpack.io/#head-js/preset-android/permission-0.0.2)，对应 Git 提交 [e019d5e](https://github.com/head-js/preset-android/commit/e019d5eefb653d77adabee33ed294bddbfe88d10)。[App 接入提交](https://github.com/head-js/preset-android/commit/a559eb37c2ae5752077d00c3a0f1c5c7d8f2415c) 在发布之后。

[SMS.md](SMS.md) 和 [Location.md](Location.md) 记录了权限接口与业务调用的早期设计。其中「未来发布」和旧源码目录描述的是当时的状态。当前发布方式、坐标和包名以本文为准。

## 1. 使用方如何接入 Permission

在使用方的 `settings.gradle.kts` 中合并以下仓库。本仓库已经配置 JitPack，无需重复添加。

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}
```

在应用模块的 `build.gradle.kts` 中只引用业务库。

```kotlin
dependencies {
    implementation("com.github.head-js.preset-android:permission:permission-0.0.2")
}
```

源码使用以下导入。

```kotlin
import com.lisitede.preset.android.permission.PermissionController
import com.lisitede.preset.android.permission.PermissionFailureReason
```

**不要将依赖简写为 `com.github.head-js:preset-android:permission-0.0.2`。** 这是该版本的[聚合 POM](https://jitpack.io/com/github/head-js/preset-android/permission-0.0.2/preset-android-permission-0.0.2.pom)，会同时引入 `permission` 和 `z-build-info`。单独引用 `permission` 才能排除辅助 JAR。

### 历史接入记录（permission-0.0.2）

- [app/build.gradle.kts](../app/build.gradle.kts) 将 `implementation(project(":permission"))` 替换为上述远程坐标。DeviceInfo 继续使用 `implementation(project(":deviceinfo"))`。
- [DetailPageFragment.kt](../app/src/main/java/com/lisitede/preset/android/app/pages/DetailPageFragment.kt) 只更新两条 import，原前缀为 `com.lisitede.preset.permission`。定位和短信的申请逻辑、回调、权限声明、App 包名、Namespace 和 Application ID 均未改动。
- [settings.gradle.kts](../settings.gradle.kts) 保留 `include(":permission")`，让 Gradle 能找到库的构建任务。App 通过自己的 `implementation` 选择依赖。仅保留 `include` 不会让 App 编译本地 Permission 源码。
- 本地修改 `permission/` 后，App 仍使用已固定的远程版本。验证发布结果时不要同时引入本地模块、配置依赖替换或用 `mavenLocal()` 兜底。

该历史版本的 Permission 使用 `compileSdk = 36`、`minSdk = 21`、Java/Kotlin JVM 17。公开接口包括 `PermissionController.check()`、`request()`、`PermissionFailure` 和 `PermissionFailureReason`。`PermissionResultCallback` 保持 `internal`。宿主负责声明所需权限和授权后的业务操作。库只检查或申请权限，成功与失败通过回调返回。

底层保留 `implementation("com.github.getActivity:XXPermissions:18.63")`，兼容基线见 [SMS.md](SMS.md)。[Permission POM](https://jitpack.io/com/github/head-js/preset-android/permission/permission-0.0.2/permission-permission-0.0.2.pom) 声明了 Kotlin 标准库和 XXPermissions 运行时依赖。无需把 XXPermissions 嵌入 AAR，也无需使用方再次声明它。

## 2. 仓库、包名和坐标的边界

开发和发布共用唯一的 [head-js/preset-android](https://github.com/head-js/preset-android) 仓库。Permission、DeviceInfo 和 preset-app 各自独立，共享 Git 历史不代表互相依赖或同步发版。App 是本地演示项目，通过 `project(":permission")` 和 `project(":deviceinfo")` 引用源码。

| 概念 | Permission 的取值 | 用途 |
| --- | --- | --- |
| GitHub 组织与仓库 | `head-js/preset-android` | 托管源码和 Git Tag |
| Gradle 子项目 | `:permission` | 本地目录和任务路径 |
| Kotlin 根包名及 Android Namespace | `com.lisitede.preset.android.permission` | 公开类的 import 和 Android 生成代码 |
| Maven groupId | `com.github.head-js.preset-android` | JitPack 多模块仓库定位 |
| Maven artifactId | `permission` | 区分同一仓库里的库 |
| 库内版本 | `0.0.3` | 代码审查时可见的语义版本 |
| Git Tag 及对外 version | `permission-0.0.3` | 定位仓库提交和构建版本 |

- 沿用已有的 [com.lisitede:framework-starter](https://mvnrepository.com/artifact/com.lisitede/framework-starter) 品牌命名空间。`com.lisitede` 表示品牌，`preset.android` 整体对应项目名 `preset-android`，`permission` 表示库。这里没有把 `preset` 和 `android` 拆成两个产品层级。
- Maven 坐标允许连字符。Java 包名中的标识符不能含连字符，`android` 可以合法地用作包名的一段。按 [Kotlin 包名惯例](https://kotlinlang.org/docs/coding-conventions.html#package-and-class-naming-rules) 使用小写，避免下划线。保留 `head-js` 和 `preset-android` 在发布坐标中的原始拼写。
- [Go module path](https://go.dev/ref/mod#module-path) 会成为包导入路径的前缀。Android 的 Gradle 坐标与源码包名可以分别演进。未来迁移托管位置时，目标是保持公开包名和 API 稳定，让使用者仅调整 Gradle 配置。当前不做自定义域名映射、拆库或 Maven Central 发布。
- iOS 项目 `preset-ios` 的对应模块约定为 `PresetIOSPermission`，以项目名前缀降低 Swift 模块重名风险。Android 已有完整包名，保留 `permission`。

| 模块 | 当前状态 | 后续边界 |
| --- | --- | --- |
| Permission | App 本地引用，独立发布 | 独立版本和 Tag |
| DeviceInfo | `com.lisitede.preset.android.deviceinfo`，minSdk 26 | 独立版本和 Tag，见[接入说明](#7-deviceinfo) |
| preset-app | 演示应用，包名、namespace 和 applicationId 均为 `com.lisitede.preset.android.app` | 不发布到 JitPack |

## 3. 为什么要额外生成 z-build-info

Gradle 使用 `groupId:artifactId:version` 表示依赖。前两项共同标识组件。只在 version 中区分库名，会让 Gradle 把两个库当作同一组件的不同版本，无法正常同时引入。

[JitPack 多模块规则](https://docs.jitpack.io/building/#multi-module-projects) 区分以下两种寻址方式。

| 用途 | 坐标格式 |
| --- | --- |
| 单模块或整个仓库的聚合依赖 | `com.github.User:Repo:Tag` |
| 多模块中的指定模块 | `com.github.User.Repo:Module:Tag` |

`com.github.head-js:preset-android-permission:permission-0.0.2` 在 Gradle 语法上合法，但按默认映射会指向另一个名为 `preset-android-permission` 的仓库。保留单仓库时，使用多模块格式。

### 方案演进与实际结果

| 阶段 | 做法与结果 |
| --- | --- |
| 初期 `permission-1.0.0` | 试发布时版本号误填。正式起始版本改为 `0.0.1`，并增加代码版本校验。 |
| `permission-0.0.1` | 只安装一个 AAR。日志里的 `Found artifact` 有 `permission`，最终 `Build artifacts` 却映射为 `com.github.head-js:preset-android:permission-0.0.1`。预期子模块 URL 返回 404，仓库级坐标可用。 |
| `permission-0.0.2` 初次构建 | 同一 Gradle 子项目创建两个不同 artifactId 的 publication。JitPack 保留模块坐标，网页默认选中了 `build-info`。 |
| `permission-0.0.2` 重建 | 把辅助 artifactId 改为 `z-build-info`。实际模块顺序为 `permission`、`z-build-info`，页面默认给出正确的 Permission 坐标。 |

**这是本仓库实测有效的变通方案。** 只在 settings 中包含多个子项目，或只指定 publication 的 groupId 和 artifactId，都未能让单产物构建保留子模块坐标。未找到强制多模块模式的公开配置开关。双 publication 的识别行为和网页排序都要在后续发版时复核。

[permission/build.gradle.kts](../permission/build.gradle.kts) 中的两个 publication 共用同一个 Git Tag。

| Gradle publication | artifactId | 内容 |
| --- | --- | --- |
| `release` | `permission` | 由 Android release 组件生成的 [AAR](https://jitpack.io/com/github/head-js/preset-android/permission/permission-0.0.2/permission-permission-0.0.2.aar) 和依赖元数据 |
| `buildInfo` | `z-build-info` | 独立的 [JAR](https://jitpack.io/com/github/head-js/preset-android/z-build-info/permission-0.0.2/z-build-info-permission-0.0.2.jar)，Manifest 中记录库名称、版本与 Tag，本次为 313 字节 |

辅助 JAR 具有独立的 POM 和 artifactId。普通 `sources.jar`、`javadoc.jar` 只是同一坐标的附属文件，不能替代第二个 publication。此方案没有新增物理子项目，也没有给 Permission 增加辅助库依赖。每个 Tag 多一份小产物，保留即可。发布 Permission 不会生成 DeviceInfo 的版本或 Tag。

## 4. 版本与构建约定

### 一个库一个版本序列

- 每个库独立采用 `MAJOR.MINOR.PATCH`。兼容修复递增 PATCH，兼容功能递增 MINOR，稳定 API 的破坏性变更（包括公开包名变更）递增 MAJOR。当前处于 `0.x` 初始开发阶段，破坏性变更要明确告知使用者。
- Tag 格式为 `<库名>-<版本>`，例如 `permission-0.0.2`。Git Tag 属于整个仓库，模块前缀让不同库各自拥有 `0.0.2`。不使用统一仓库版本、裸数字 Tag 或 `v` 前缀。App 的 versionCode 和 versionName 与库无关。
- 每个模块的 `build.gradle.kts` 声明 `libraryVersion`。Gradle 要求完整 Tag 与模块名和版本号一致，且版本号包含三个数字段。依赖坐标的版本保留完整 Tag。
- 普通构建不传 Tag 参数，不注册发布产物。分支、提交哈希、未知模块和带预发布后缀的版本不会通过校验。

### JitPack 执行的任务

根目录的 [jitpack.yml](../jitpack.yml) 使用 JDK 21，根据 JitPack 提供的 `VERSION` 选择一项 [自定义构建命令](https://docs.jitpack.io/building/#custom-commands)。

| Tag | Gradle 任务 | 版本参数 |
| --- | --- | --- |
| `permission-X.Y.Z` | `:permission:publishToMavenLocal` | `-PpermissionTag="$VERSION"` |
| `deviceinfo-X.Y.Z` | `:deviceinfo:publishToMavenLocal` | `-PdeviceinfoTag="$VERSION"` |

1. 维护者提交源码并推送 Tag。使用者首次请求依赖或在 JitPack 选择 **Get it** 可触发构建。仅推送 Tag 不保证已经生成产物。
2. JitPack 检出该 Tag 的提交，提供 `VERSION` 环境变量。`bash` 用于执行仓库中的 `gradlew`。任务只指向所选库，不打包演示应用或另一个库。
3. Android Gradle Plugin 通过 `singleVariant("release")` 暴露 release 组件。Gradle 官方 [maven-publish](https://docs.gradle.org/8.14.3/userguide/publishing_maven.html) 生成 POM、依赖元数据并安装两个 publication 到构建机的本地 Maven 仓库。JitPack 收集并托管这些产物。
4. 使用方的 Gradle 从 JitPack 解析已构建的 AAR 和元数据。使用者无需自行编译 Git 源码、手工安装 AAR 或登录 JitPack 下载公开依赖。

最初尝试过自定义 `prepareJitPack` 手写 POM 和复制 Maven 目录，现已移除。约束是**不向 Maven Central 或其他远程 Maven 仓库主动发布**。允许遵循 Maven 格式并使用 `publishToMavenLocal`。项目没有配置远程发布目标、发布凭证或签名流程。`mavenCentral()` 在此用于下载构建依赖。

## 5. 发版操作

### 5.1 准备要打 Tag 的提交

本地开发与远端构建使用同一份仓库源码。JitPack 会严格按 **Tag 所指提交** 中的配置下载 Gradle 和依赖，不能依赖维护者电脑的缓存。早期远程日志出现阿里云下载请求，来源就是仓库里的配置。两套源是本项目的约定。

| 配置文件 | `develop` 本地开发 | 新发布提交建议 |
| --- | --- | --- |
| [gradle-wrapper.properties](../gradle/wrapper/gradle-wrapper.properties) | 阿里云 Gradle 8.14.3 all 包 | [Gradle 官方 bin 包](https://services.gradle.org/distributions/gradle-8.14.3-bin.zip)，启用 URL 校验，配置匹配的 [SHA-256](https://services.gradle.org/distributions/gradle-8.14.3-bin.zip.sha256) |
| [settings.gradle.kts](../settings.gradle.kts) | 插件和依赖优先走阿里云镜像 | 使用 `google()`、`mavenCentral()`、`gradlePluginPortal()`，保留 JitPack 和必需的厂商仓库 |
| [build.gradle.kts](../build.gradle.kts) | buildscript 优先走阿里云镜像 | buildscript 直接使用 Maven Central |

建议在独立发布分支准备提交，保留 `develop` 的镜像设置。切分支前确认未提交改动，切分支本身不会隔离随工作区带过去的更改。逐项检查源配置差异，避免整文件套用旧 Tag 导致其他模块配置回退。升级 Wrapper 时同步更新对应发行包的校验值。

1. 选定库和版本，修改对应模块的 `libraryVersion`。确认此次只发布目标业务库及辅助产物。
2. 核对上述三处构建源、根目录 `jitpack.yml`、模块包名、依赖和版本检查。发布提交的配置与本地开发配置可以不同。
3. 可选地在临时 Maven 目录预检两个 publication。以下以 Permission 为例。检查 DeviceInfo 时使用上表中的任务、对应的参数名及模块版本。

```bash
tag=permission-0.0.3
repo="$(mktemp -d)"
bash ./gradlew :permission:publishToMavenLocal \
  -PpermissionTag="$tag" -Dmaven.repo.local="$repo"
find "$repo/com/github/head-js/preset-android" -type f
```

预期 `<模块名>/<Tag>/` 下有 AAR 和 POM，`z-build-info/<Tag>/` 下有 JAR 和 POM。本地验证只证明 Gradle 产物正确，仍需确认 JitPack 最终映射。

### 5.2 上传和触发

代码提交、推送、创建或删除 Tag 由维护者操作。Tag 只指向提交，不包含未提交的工作区改动。下面以假设的下一版为例，执行前先确保版本已更新并提交，目标 Tag 在本地和远程均未使用。

```bash
tag=permission-0.0.4
git status --short
git log -1 --oneline
git show HEAD:permission/build.gradle.kts | grep libraryVersion
git tag --list "$tag"
git ls-remote --tags origin "refs/tags/$tag"
```

确认发布提交正确后，推送选定提交上的单个 Tag。推送 Tag 会一并上传它引用的提交，无需推送其他库的标签。

```bash
git tag "$tag" HEAD
git push origin "refs/tags/$tag"
```

打开 [JitPack 仓库页](https://jitpack.io/#head-js/preset-android)，选择目标版本的 **Get it**。也可以通过请求仓库级 POM 触发首次构建，随后用模块坐标验收。首次构建可能超过普通 HTTP 请求的超时时间。

```bash
curl -fsSL "https://jitpack.io/com/github/head-js/preset-android/$tag/preset-android-$tag.pom"
```

请求聚合 POM 只用于触发或检查构建，App 中仍只引用业务模块。不要频繁重试。构建过程中请求超时或返回 HTTP 429 时，先查看任务状态，限流后暂停请求。

### 5.3 验收发布结果

以 `permission-0.0.2` 为例，验收时将链接中的版本替换为实际 Tag。

1. [仓库构建列表](https://jitpack.io/api/builds/com.github.head-js/preset-android) 可查看 `Building` 或 `ok`。构建中单版本接口可能暂时返回 `none`。
2. [版本 API](https://jitpack.io/api/builds/com.github.head-js/preset-android/permission-0.0.2) 应显示 `status = ok`，`commit` 匹配 Tag 对应提交，`modules` 含 `permission` 和 `z-build-info`。可用 `git rev-parse "permission-0.0.2^{commit}"` 核对本地 Tag 解引用后的提交。
3. [构建日志](https://jitpack.io/com/github/head-js/preset-android/permission-0.0.2/build.log) 末尾的 `Build artifacts` 应出现两个完整模块坐标。只看到 `BUILD SUCCESSFUL` 或 `Found artifact` 还不能证明最终坐标正确。
4. 点击 **Get it** 后，等待 [版本页](https://jitpack.io/#head-js/preset-android/permission-0.0.2) 加载。在 **Step 2. Add the dependency → Subproject** 查看 `permission` 和 `z-build-info`。仓库首页未选版本时可以没有该按钮。辅助模块不会作为第二个 Tag 出现在版本列表中。
5. 核对目标模块的 POM、AAR 和辅助 JAR 均能下载。若构建显示成功但模块 URL 返回 404，先检查模块列表和最终坐标，不要直接复用仓库级示例。

### 5.4 业务项目验证

在独立消费项目中声明新版本的远程依赖。保留本仓库演示应用的本地依赖。以下命令使用历史接入时的变体名，验证时按消费项目调整。

```bash
bash ./gradlew :app:dependencies --configuration devDebugRuntimeClasspath
bash ./gradlew :app:assembleDevDebug :app:compilePrdDebugKotlin
```

历史版本若在全新检出或临时副本中遇到 `BuildConfig.java` 的 `illegal start of expression`，先检查生成的字符串常量是否缺少值。本次临时副本缺少 `VITE_APP_APPSFLYER_KEY` 和 `VITE_APP_GUANCE_SITE`，仅为编译验证在未跟踪的 `local.properties` 中填入带引号的测试值后通过。实际运行使用本机配置，不要提交真实密钥。

历史版本 permission-0.0.2 接入已通过上述构建。运行时依赖树包含以下关系。

```text
com.github.head-js.preset-android:permission:permission-0.0.2
└── com.github.getActivity:XXPermissions:18.63
```

确认没有 `project :permission` 和 `z-build-info`。上述历史记录覆盖远程依赖解析、DevDebug APK 构建和 PrdDebug Kotlin 编译。本次切换未重新进行真机权限交互验证。需要运行时回归时，分别走定位和读取短信的授权、拒绝及永久拒绝路径。

## 6. 误删、重建与误发

**已对外使用的版本保留原 Tag 和产物，修复优先发新补丁版本。** 本次测试中确实把 `permission-0.0.2` 从 `97416b0` 改到 `e019d5e`，删除旧构建后重新触发并验证了新产物。这个实验不能保证所有使用者都能刷新同名版本的缓存。

| 情形 | 处理 |
| --- | --- |
| 误删 JitPack 构建，GitHub Tag 仍正确 | 直接请求该版本或点击 **Get it** 触发重建，无需重新打 Tag。核对新构建的提交和模块列表。 |
| 构建失败 | 检查日志。若源码正确且失败由网络引起，可登录 JitPack 清除失败记录后重试。需要改源码时优先发新版本。 |
| 只删除或移动 GitHub Tag | JitPack 可以继续提供已构建的产物。重打同名 Tag 不保证触发新构建。 |
| 误发且需要撤回 | 确认库、Tag、提交及影响范围。若仍允许删除，先移除 GitHub 对应 Tag，降低再次请求触发重建的风险，再由有权限的维护者在 JitPack 删除对应构建。核对在途构建和产物状态。 |
| 已冻结或已被用户缓存 | 不依赖覆盖旧版本解决问题。发布新版本并通知使用方升级，已下载的本地副本无法撤回。 |

按 [JitPack FAQ](https://docs.jitpack.io/faq/#can-artifacts-be-deleted-from-jitpack)，公开仓库产物发布 7 天后冻结，页面有雪花图标。前 7 天可重建，具体删除操作以页面权限和状态为准。管理构建需登录并具备仓库 Push 权限。普通公开仓库无需另行认领 Maven 命名空间。删除构建针对该 Tag 下的整次构建，不能靠删除辅助产物来切换网页默认选项。

## 7. DeviceInfo

[DeviceInfo](../deviceinfo/build.gradle.kts) 的首个候选版本为 `0.0.1`，对应 Tag 为 `deviceinfo-0.0.1`。以下是 JitPack 构建成功后的引用示例，尚未发布或远程验证。

```kotlin
dependencies {
    implementation("com.github.head-js.preset-android:deviceinfo:deviceinfo-0.0.1")
}
```

沿用第 1 节的仓库配置。源码使用 `com.lisitede.preset.android.deviceinfo` 及其子包。原来直接引用本地模块的项目需要同步修改导入，例如 `import com.lisitede.preset.android.deviceinfo.DeviceInfoRepository`。

验收时检查 JitPack 日志中的 `deviceinfo` 和 `z-build-info` 两个产物，确认该 Tag 下没有 `app` 或 `permission`。在独立消费项目中验证 AAR、传递依赖和设备信息读取，演示应用仍直接依赖本地模块。
