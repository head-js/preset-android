# 短信权限与 detail 页面验证

记录日期：2026-12-26。本文记录本次讨论最终确定的范围、现有实现、真机排查结果及后续边界。

## 1. 最终需求与边界

- 参照 `deviceinfo` 的目录组织方式，新增独立 Android Library 模块 `permission`。
- `permission` 只检查和申请权限，提供成功或失败回调。调用方后续执行什么业务，与权限库无关。
- 本期通过 `android.permission.READ_SMS` 验证权限流程，不扩展其他业务功能。
- detail 页面增加“读取短信”按钮：权限申请成功后，由页面自己的业务代码查询和展示短信。
- 短信读取、数据类型和展示逻辑都放在 `DetailPageFragment.kt` 内，不单独创建 `SmsRepository`、`SmsReader` 或短信业务模块。
- 不依赖 Compose，不要求调用方采用特定 UI 框架；本次只设计和实现 Android 侧，不设计 UTS 接口。
- 不改动 `deviceinfo` 的代码、接口、依赖和职责，也不依赖它实现短信功能。
- 保留 GitHub + JitPack 的未来发布设计，本期不添加或修改发布配置。
- 按使用方明确要求，不编写测试文件；此前新增的 `PermissionResultCallbackTest.kt` 及测试专用 JUnit 依赖已删除。

## 2. 底层选型与版本

底层确定使用 **XXPermissions**。moko-permissions 等库只用于学习调用语法和职责划分，不作为本次新增依赖。

版本优先跟随 UniApp X，已检查本机环境：

| 项目 | 版本 |
| --- | --- |
| HBuilderX | `5.34.2026102909` |
| Vapor Launcher 插件 | `5.34.2026102817.4212` |
| Vapor Android 标准基座 | `5.34.101387` |
| 本期 XXPermissions 基线 | `18.63` |

版本依据：

- 本机 `/Applications/HBuilderX.app/Contents/Info.plist`。
- 本机 `plugins/uniappx-vapor-launcher/base/version.txt` 和插件 `package.json`。
- 标准基座 APK 中确认包含 XXPermissions 的旧版字符串权限接口，但 APK 没有保留明确的依赖版本字段。
- HBuilderX 构建日前的 DCloud 官方源码配置（2026-10-27）声明 `com.github.getActivity:XXPermissions:18.63`。

因此以 `18.63` 为兼容基线，不将它擅自升级到接口不同的 28.x。构建时已通过 Gradle `dependencyInsight` 确认实际解析为 `18.63`。

当前 `permission` 模块采用：`compileSdk = 36`、`minSdk = 21`、Java/Kotlin JVM target 17。

### 调用语法的参考

| 参考库 | 调用方式 | 借鉴点 |
| --- | --- | --- |
| XXPermissions | `with(activity).permission(...).request(callback)` | 上下文、权限列表和执行动作清楚 |
| PermissionX | `init(activity).permissions(...).request { ... }` | Kotlin Lambda 回调简洁 |
| KPermissions | `permissionsBuilder(...).build().send { ... }` | 请求构建与执行分开，可选协程扩展 |
| moko-permissions 0.20.1 | `isPermissionGranted()`、`providePermission()`、`getPermissionState()` | 查询与确保授权分开，区分普通拒绝、永久拒绝和取消 |

moko-permissions 的上述查询和申请接口采用 `suspend`；`providePermission()` 正常返回表示授权成功，拒绝通过异常表达。捕获时应先处理 `DeniedAlwaysException`，再处理其父类 `DeniedException`。Android 侧使用 `PermissionsController(applicationContext)` 创建控制器，并通过 `bind(activity)` 绑定 `ComponentActivity`。Compose 是可选扩展，不是其核心接口的必要条件。本项目学习这些语义，实际保持普通回调接口，不引入其 KMP、协程或 Compose 依赖。

### 未来发布设计（本期未实施）

GitHub 保存源码，JitPack 按固定 tag 构建普通 AAR，通过 Maven/POM 传递 XXPermissions 依赖，不将第三方类嵌入自己的 AAR。该方式是从 GitHub 源码构建并消费产物，不等于调用方在本地直接编译 Git 源码。若将来需要本地源码消费，可另行提供 Gradle module / `includeBuild` 接入方式。本期没有新增 `maven-publish`、`jitpack.yml` 或发布流水线。

## 3. 权限接口约定

对外采用两个独立的函数回调参数：

```kotlin
fun check(
    context: Context,
    permissions: Array<String>,
    onSuccess: () -> Unit,
    onFailure: (PermissionFailure) -> Unit
)

fun request(
    activity: Activity,
    permissions: Array<String>,
    onSuccess: () -> Unit,
    onFailure: (PermissionFailure) -> Unit
)
```

### Context 与 Activity

- `check()` 只查询权限状态，不显示授权 UI，Application Context 就够用。
- `request()` 需要有效的 Activity，用于系统授权 UI 和请求生命周期处理。
- Activity 是 Context 的子类，因此检查时也能传入 Activity；接口选择 Context 是为了保持最小宿主要求。

### 两种回调与完成语义

早期提案采用一个 `PermissionCallback` 对象，内部包含 `onSuccess()` 和 `onFailure()` 两个方法。实际实现已改为上述两个独立函数参数。

- 所有请求权限通过，才调用 `onSuccess()`。
- 只通过部分权限，最终走 `onFailure()`。
- 每次调用只产生一次最终成功或失败回调；回调在主线程执行。
- `check()` 不弹窗；存在未授权权限时返回 `NOT_GRANTED`。
- `request()` 已全部授权时直接成功，否则交给 XXPermissions 申请。
- 同一 Activity 已有本库的请求进行时，后续请求返回 `REQUEST_IN_PROGRESS`，当前没有请求排队机制。
- Activity 销毁时结束等待中的请求并释放生命周期监听。
- 不将本地缓存的授权结果视为系统当前状态；标准权限由系统实时查询。
- 仅查询时不能可靠区分首次未授权与永久拒绝，不根据空结果或申请历史擅自推断永久拒绝。

失败类型：

```kotlin
data class PermissionFailure(
    val reason: PermissionFailureReason,
    val permissions: List<String>,
    val doNotAskAgain: Boolean = false
)
```

`PermissionFailureReason` 当前包含：`NOT_GRANTED`、`DENIED`、`INVALID_REQUEST`、`ACTIVITY_UNAVAILABLE`、`REQUEST_IN_PROGRESS`、`REQUEST_FAILED`。

XXPermissions 的部分授权回调可能先于拒绝回调到达，`PermissionResultCallback` 负责归并结果，避免调用方提前或重复执行成功逻辑。

“调用方不写 if，直接申请”由 `request()` 满足，不表示强制系统每次弹窗。XXPermissions 18.63 的 `.unchecked()` 只是关闭错误检查，不是强制弹窗或跳过系统授权状态。

## 4. 当前实现位置

```text
permission/
├─ build.gradle.kts
└─ src/main/
   ├─ AndroidManifest.xml
   └─ java/com/lisitede/preset/permission/
      ├─ PermissionController.kt
      ├─ PermissionFailure.kt
      └─ PermissionResultCallback.kt

app/src/main/
├─ AndroidManifest.xml                       # 业务侧声明 READ_SMS
├─ java/com/lisitede/preset/android/app/pages/
│  └─ DetailPageFragment.kt                   # 按钮、短信查询、展示
└─ res/
   ├─ layout/page_detail.xml
   └─ values/strings.xml
```

权限库的 Manifest 不声明短信业务权限；`READ_SMS` 由 app 声明。权限库不读取短信，不持有短信模型，不自动调用业务函数。

detail 页面当前流程：

1. 用户点击“读取短信”。
2. 调用 `PermissionController.request()`，传入 `READ_SMS`。
3. 成功回调中调用页面私有的短信查询方法；失败回调中显示权限失败提示。
4. 查询在 `Dispatchers.IO` 执行，跟随页面 View 生命周期取消，Cursor 在内部关闭。
5. 读取 `Telephony.Sms.CONTENT_URI`，不设置筛选条件，按 `date DESC, _id DESC` 排序，默认最多展示最近 20 条。
6. 当前仅查询 SMS Provider，不查询 MMS 或 RCS，也不实现发送短信、监听新短信等功能。

此前单独创建的 `app/.../sms/SmsReader.kt` 已删除，其逻辑和私有 `SmsMessage` 类型已经移入 `DetailPageFragment.kt`。

## 5. 排查结束后的清理

小米真机原因已经确认，临时短信诊断日志、日志预览、复制按钮及额外收件箱／已发送箱探测查询已移除。detail 页面保留权限申请、正常短信读取、结果展示和错误提示。排查所得证据与结论保留在下一节。

## 6. 小米真机问题与已确认原因

### 现象

用户确认手机中有短信，但页面最初显示“权限已通过，没有可读取的短信”。

真机诊断记录：

| 项目 | 结果 |
| --- | --- |
| 厂商 / 型号 | Xiaomi / `21091116C` |
| Android | 13 / API 33 |
| targetSdk | 36 |
| `READ_SMS` | `granted=true` |
| 标准 AppOps | `ALLOWED(0)` |
| 用户空间 | `UserHandle{0}`，非工作资料，用户已解锁 |
| 默认短信角色 | `false` |
| 总短信查询 | Cursor 非 null，`count=0` |
| 收件箱 / 已发送箱 | 均为 `count=0` |
| 查询异常 | 没有异常 |

用户在系统设置中开启 **“通知类短信”** 后，确认短信读取恢复正常。本次问题已由该真机操作确认，不应继续归因于没有短信、未声明 `READ_SMS` 或 SQL 筛选条件。

### “通知类短信”是什么

这是小米系统额外增加的短信访问控制，通常涉及验证码、银行、快递、运营商等服务短信。“通知”指短信类别，不是通知栏权限，也不是 `POST_NOTIFICATIONS`。

标准 `READ_SMS` 与标准 `android:read_sms` AppOps 都允许，不代表该厂商开关已经开启。系统仍可过滤这类短信，所以标准检查成功后，查询可能返回空结果。

本次遗漏是：初始实现覆盖了标准 Android 权限流程，但没有覆盖小米额外开关的说明和设置引导；最初页面的“权限已通过”文案也容易被理解为所有数据访问条件都已经满足。

该开关不能直接当作普通 Android 运行时权限，依靠 `requestPermissions()` 可靠申请。通常需由用户在系统设置中手动允许。

参考设置路径，具体菜单以系统版本为准：

```text
设置 → 应用设置 → 应用管理 → Preset Android → 权限管理
  ├─ 短信：允许，并检查“空白通行证”是否关闭
  └─ 其他权限 → 通知类短信：允许
```

“空白通行证”也是排查候选项，但本次用户明确确认解决问题的是“通知类短信”，不能将二者混为已确认原因。

### 结论与后续边界

- 权限库成功回调只表示所请求的标准权限通过，不承诺一定存在或能够读取业务数据。
- 空列表只能表示 Provider 本次返回零条，不能证明手机没有短信，也不能单凭它断定某个厂商开关被关闭。
- `defaultSmsRole=false` 本身不足以认定必须将应用设为默认短信应用；本次问题通过开启厂商开关解决。
- 页面空结果文案目前已改为“权限接口已通过，系统短信查询返回 0 条记录”。
- 后续若增强小米适配，应提供明确说明和用户主动触发的设置入口。当前尚未实现自动检测“通知类短信”开关或其专用设置跳转。
- 保持权限判断与业务读取解耦，不把短信查询放进 `permission` 库用于猜测授权状态。

## 7. 验证记录与限制

- 已完成开发包构建，并确认运行时依赖为 XXPermissions `18.63`。
- 曾在 Android 13 模拟器上验证拒绝、允许及已授权后再次调用；允许后能读取 app 侧查询到的合成短信。
- 合成短信已清理。模拟器验证不能证明所有厂商权限都已覆盖。
- 用户要求删除测试后，不再保留测试源码或 JUnit 依赖；后续只做必要的构建和人工验证。
- 小米真机的最终恢复结果由用户反馈确认。

## 8. 参考资料

- [DCloud 历史权限模块配置：XXPermissions 18.63](https://github.com/dcloudio/uni-app/blob/9405dc6ed808a1951db4fc96923b196f6c4d84cd/src/uni_modules/uni-requestSystemPermission/utssdk/app-android/config.json)
- [XXPermissions 18.63 源码](https://github.com/getActivity/XXPermissions/tree/18.63)
- [moko-permissions：学习查询、确保授权及失败区分的语义](https://github.com/icerockdev/moko-permissions)
- [Android Telephony.Sms](https://developer.android.com/reference/android/provider/Telephony.Sms)
- [Android READ_SMS 权限定义](https://developer.android.com/reference/android/Manifest.permission#READ_SMS)
- [华为官方：小米手机短信克隆不完整，检查短信、空白通行证及通知类短信](https://consumer.huawei.com/cn/support/content/zh-cn16031287/)
- [小米官方 MIUI 短信指南：通知类、验证码类短信分类](https://cdn.cnbj1.fds.api.mi-img.com/ics-resources/articles/6050240d5078534fd7621f94.html)
