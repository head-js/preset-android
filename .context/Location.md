# 定位权限、显式采集接口与 DetailPage 验证经验

记录日期：2026-12-26。最终状态：用户反馈“简单验收通过”。本文记录本次定位演示的最终设计、真机证据、排查结论及方案阶段的教训。

## 1. 最终范围与职责边界

- 当前项目只实现 Android 侧，通过 DetailPage 的定位业务演示 `permission` 的通用成功、失败回调。
- `permission` 只检查和申请权限。权限通过后是否读取数据，由调用方决定；位置读取、位置模型、缓存、来源选择都不属于权限库。
- 定位业务、按钮、结果展示和诊断日志都放在 `app/src/main/java/com/lisitede/preset/android/app/pages/DetailPageFragment.kt`，没有新增定位 Repository、Reader 或定位业务模块。
- 不改动 `deviceinfo`，不改动已有短信业务；短信相关经验见 [SMS.md](SMS.md)。
- 不引入 Compose、地图 SDK、Google Play services 定位依赖、后台定位权限或定位前台服务。
- 沿用既有权限库和 UniApp X 兼容基线。版本、GitHub + JitPack 未来设计及 UTS 边界参见 `SMS.md`；本次未实施发布配置或 UTS 接口。
- 按用户要求，不编写测试源码、不新增测试依赖。采用必要的编译和人工验证。

## 2. 必须显式区分的两个维度

### 来源：调用哪个 provider

- `fused`：Android 系统的融合定位 provider。
- `network`：Android 系统的网络定位 provider。

二者都返回位置数据，但调用来源必须明确。`fused` 的底层输入由系统决定，不能凭返回的 `provider=fused` 宣称此次一定来自 GPS、Wi-Fi 或某个单一传感器。

系统 `LocationManager.FUSED_PROVIDER` 与 Google Play services 的 `FusedLocationProviderClient` 是不同 API。当前项目使用系统 API，没有接入后者，不能将后者的参数和行为直接套用到本项目。

### 读取方式：获取当前位置还是读取最近已知位置

| 操作 | 业务侧独立方法 | 实际 API | 数据语义 |
| --- | --- | --- | --- |
| 读取当前位置 | `readCurrentLocation` | `LocationManagerCompat.getCurrentLocation` | 单次请求当前位置；系统可以采用足够新的已有位置，也可能等待后返回空值 |
| 读取最近已知位置 | `readLastKnownLocation` | `LocationManager.getLastKnownLocation` | 直接读取指定 provider 已有的缓存，不主动发起新的定位计算；缓存可能很旧或不存在 |

这两种读取方式必须是独立接口。不能将其藏在一个含糊的“读取地理位置”操作后，也不能自动在两种语义之间切换。

“当前位置”不保证每次都重新启动传感器并生成一个点击之后的定位点；这是系统 API 的既定语义。调用方仍需查看返回位置的实际时间和年龄。

参考：[LocationManager](https://developer.android.com/reference/android/location/LocationManager)、[LocationManagerCompat](https://developer.android.com/reference/androidx/core/location/LocationManagerCompat)。

## 3. 最终四组显式入口

| DetailPage 按钮 | 权限后业务方法 | 指定来源 |
| --- | --- | --- |
| 读取当前位置（fused） | `readCurrentLocation` | `fused` |
| 读取最近已知位置（fused） | `readLastKnownLocation` | `fused` |
| 读取当前位置（network） | `readCurrentLocation` | `network` |
| 读取最近已知位置（network） | `readLastKnownLocation` | `network` |

- 四组分别持有读取按钮、结果、日志和复制日志按钮。结果不会被另一组调用覆盖。
- 页面有独立的 `requestAndReadCurrentLocation`、`requestAndReadLastKnownLocation` 入口。它们只复用授权准备和展示代码，各自进入明确的业务读取方法。
- 所有入口均通过 `PermissionController.request()` 申请 `ACCESS_COARSE_LOCATION`。已授权时直接进入成功回调，未授权时执行正常申请流程。
- 没有自动切换 provider，没有自动并行请求多个来源，也没有将当前位置的空结果自动替换为缓存结果。
- 最近已知位置读取没有额外年龄过滤；页面如实展示返回位置的年龄。后续若需要限制年龄，必须作为明确的业务要求设计。
- 当前实现对系统 `fused` 入口采用 Android 12 / API 31 及以上的公开接口基线，低版本显示不支持，不改用其他来源。

## 4. 当前实现行为

### 当前位置

1. 用户显式点击指定来源的“当前位置”按钮。
2. 通过权限成功回调后，检查系统定位开关、指定 provider 是否存在及开启。
3. 仅对该 provider 调用一次 `getCurrentLocation`。
4. 有位置则展示；系统回调为空则明确显示“定位回调已返回，但没有位置结果”。
5. 应用设置独立的 **35 秒等待上限**。超过上限仍未收到结果时，记录应用主动取消，而不是伪装成系统返回空值。
6. 页面停止或 View 销毁时取消仍在等待的请求，向系统传递 `CancellationSignal`。

35 秒是页面的等待策略，不是定位成功保证，也不是所有 Android 系统的统一时限。

### 最近已知位置

1. 用户显式点击指定来源的“最近已知位置”按钮。
2. 权限通过后，仅调用该 provider 的 `getLastKnownLocation`。
3. 直接展示缓存或“没有可读取的最近已知位置”，不会因空值或缓存较旧而发起当前位置请求。
4. 此路径没有等待新定位、35 秒计时或来源回退。也没有因 provider 当前未开启而在业务侧提前过滤已有缓存，最终以系统实际返回为准。

### 结果字段

每组结果显示：读取接口、数据年龄、授权精度、经纬度、定位精度、定位时间、请求来源和返回来源。

- 定位时间来自 `Location.time`，不是按钮点击时间或结果展示时间。
- 数据年龄使用 `elapsedRealtimeNanos` 与系统单调时钟计算，页面按秒显示，避免用可调整的墙上时钟判断新旧。
- 当前只申请近似定位权限；`accuracy` 是系统报告的位置精度估计，不等于应用已取得精确定位权限。
- 权限拒绝、系统开关关闭、来源缺失、来源关闭、系统返回空值、应用超时和生命周期取消分别处理。

## 5. 真机现象与证据

真机环境：Xiaomi `21091116C`，Android 13 / API 33，app targetSdk 36。

多次日志中，以下状态保持正常：

- `coarse=true`、`fine=false`，标准 coarse AppOps 为 `ALLOWED(0)`。
- 页面处于前台，Fragment 与 View 均为 `RESUMED`。
- 定位总开关开启，指定 provider 存在且开启。
- Wi-Fi 网络具备互联网访问能力，未开启省电模式。

这些状态能证明已记录的前置条件，不保证 provider 当前有可返回的位置。`fine` AppOps 显示允许，也不能替代 `ACCESS_FINE_LOCATION` 的实际授权状态。

### 排查过程中区分出的三类情况

| 阶段 | 观察结果 | 能够得出的结论 |
| --- | --- | --- |
| 初期 20 秒等待上限 | 请求注册后无回调，第 20 秒出现 `TimeoutCancellationException` 并取消 | 应用提前结束等待；尚未观察到系统最终结果 |
| 改为 35 秒，显式请求 fused | `elapsedMs=30013`，`provider.callback ... result=null`，正常完成 | 系统约 30 秒后回调空值；没有触发应用的 35 秒取消 |
| 独立请求 network | 同样约 30 秒回调 `null`，正常完成 | 空结果也出现在 network 请求，不能只归因于 fused 独有问题 |

早期额外诊断曾读到约 **32.5 秒前、精度约 2000 米**的位置缓存。这证明当时系统能够返回一条历史位置，不能据此认定该位置满足当前位置接口的新鲜度要求。

用户最初观察到“授权后似乎重启 App 才成功”，后续确认不重启也可能成功或失败。因此没有证据支持“首次定位授权必须重启 App”。

## 6. 为什么有缓存仍可能得到空值

“存在历史位置”与“存在满足本次当前定位请求的位置”是不同条件。

核对 Android 13 AOSP 的 `LocationProviderManager` 后确认，其实现包含：

- 单次当前位置请求可立即使用的位置年龄门槛约为 **30 秒**。
- 单次当前位置请求的系统等待上限约为 **30 秒**。
- 只有近似定位权限时，请求被调整为低功耗，最小请求间隔按 **10 分钟**处理。
- 新请求可能根据已有位置和请求间隔推迟底层请求，以避免反复添加、删除请求导致频繁定位。
- 近似位置缓存自身也有降低更新频率的处理。

因此可以出现：缓存已经超过“当前可用”的年龄门槛，不能立即采用；等待期间又没有新位置到来，系统最终回调空值。缓存新鲜度、底层调度、其他活跃定位请求及实际定位条件变化，都可能使相同调用表现为有时快速返回、有时等待后为空。

AOSP 的融合定位在低功耗请求且存在网络定位来源时，不会主动启用 GPS。因而“GPS 开关开启”和“Wi-Fi 能上网”本身不保证当前这次近似定位能够产生坐标。

**以上是有源码依据、与现象相符的解释，不是对这台 MIUI 内部行为的逐次确认。** 30 秒和 10 分钟是所核对 AOSP 版本的实现细节，不应宣传为所有厂商、系统版本的统一 API 契约，也不表示每次必须等 10 分钟或每 10 分钟只能成功一次。当前应用日志没有系统服务内部的完整调度证据，不能将每一次失败都定性为限频。

参考：[Android 13 LocationProviderManager 源码](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android-13.0.0_r1/services/core/java/com/android/server/location/provider/LocationProviderManager.java)、[Android 13 FusedLocationProvider 源码](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-13.0.0_r1/packages/FusedLocation/src/com/android/location/fused/FusedLocationProvider.java)。

## 7. 官方 API 的做法与本项目的选择

官方分别提供最近已知位置、单次当前位置和持续更新接口。应先明确业务的数据新鲜度、来源、精度及等待要求，再选择操作；授权成功不意味着任一种操作都有数据。

Google Play services 的 `CurrentLocationRequest` 允许显式设置最大历史位置年龄、等待时长、优先级和精度粒度。Google 官方建议需要“合格缓存，否则计算新位置”时使用这一单次请求接口表达要求。

该能力属于 Google Play services，不能据此声称当前原生 `LocationManager` 也有同一个 `maxUpdateAgeMillis` 配置项。当前项目没有引入 GMS，最终选择保留两种原生读取方式的独立入口，由用户显式操作。

参考：[Google 官方定位接口](https://developers.google.com/android/reference/com/google/android/gms/location/FusedLocationProviderClient)、[CurrentLocationRequest](https://developers.google.com/android/reference/com/google/android/gms/location/CurrentLocationRequest)、[官方最近已知位置指南及 GMS 依赖说明](https://developer.android.com/develop/sensors-and-location/location/retrieve-current)。

## 8. 诊断日志的约定

- 当前保留四组独立日志和复制按钮；再次点击某组读取按钮时，只重置该组日志。
- 每次记录请求标识、开始时间、相对耗时、明确的 provider 与操作名称。
- 记录授权前后状态、权限回调、AppOps、生命周期、前台状态、省电状态、网络状态、系统定位开关和指定 provider 属性。
- 当前定位记录注册、等待、回调、取消原因、系统空值及应用超时；最近已知位置记录直接读取及返回耗时。
- 日志可以包含位置时间、年龄、精度和模拟位置标记，但不记录经纬度；页面结果按需求展示经纬度。
- 日志同时输出到 Logcat，标签为 `LocationDemo`；不连接 ADB 也能从页面复制。
- 已移除诊断阶段附带读取其他来源缓存的操作。读取缓存必须由“最近已知位置”入口显式触发。

## 9. 方案阶段必须吸取的教训

1. **先定义数据语义。** 初始方案只说“读取地理位置”，没有把来源与读取方式拆开，也没有说明新鲜度、空值和历史数据。这是设计遗漏，不能等真机排查时才补充。
2. **不能擅自优化成“尽快拿到任意位置”。** 曾加入 fused → network 顺序回退，随后改为并行取先返回的结果；二者都偏离了用户要求的明确来源采集，现已全部删除。
3. **两种原生读取方式必须对应两个独立业务接口。** 当前定位失败不能自动切换为最近已知位置；缓存为空也不能自动发起新定位。复用授权和展示代码不等于合并业务语义。
4. **分别描述权限结果与数据结果。** `permission.onSuccess` 只说明权限流程通过；位置为空不应反向变成权限失败，也不能在权限库中通过读取业务数据猜测授权状态。
5. **先识别是谁结束请求。** 应用等待超时、系统回调空值、系统抛出异常及页面主动取消，是不同事实。延长等待时间只能帮助观察，不能被宣称为已修复定位成功率问题。
6. **源码机制与设备根因分开写。** AOSP 能解释一种可能路径；模拟器可验证代码调用边界。二者都不能替代 MIUI 真机内部证据。
7. **任何额外数据读取都要明确。** 包括排查时的缓存读取。不能以诊断或兼容为由隐藏数据采集动作。

## 10. 验证结果与验收范围

- 开发包构建通过：Java 17 下执行 `bash ./gradlew :app:assembleDevDebug --console=plain`。
- 模拟器通过系统模拟位置验证了 network 的最近已知位置与当前位置两条独立入口。
- 同一 fused 来源中，约 **41.5 秒前**的位置经 `getLastKnownLocation` 在约 **11 毫秒**内返回；随后单独调用 `getCurrentLocation`，约 **30 秒**后回调空值。该实验验证了接口分离及两种数据语义的差别。
- 各次调用日志分别标明 provider、操作和实际 API；没有自动读取其他来源或切换读取方式。
- 本次定位实现未改动 `permission`、`deviceinfo`，未新增测试源码或第三方定位 SDK。
- 用户最终反馈：**“简单验收通过”**。

验收通过表示当前显式接口、页面演示满足本次基本验证要求，不代表所有厂商定位行为已经覆盖，不代表当前位置可以保证成功，也不代表缓存一定存在。此前真机成功与失败交替出现的每一次内部原因仍未逐次确认。
