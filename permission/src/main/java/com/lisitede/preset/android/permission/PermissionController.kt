package com.lisitede.preset.android.permission

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.hjq.permissions.XXPermissions
import java.util.WeakHashMap

/**
 * 只检查和申请定位权限，不读取位置。调用方按实际需要分别传入以下名称。
 *
 * - "LOCATION.COARSE.WHEN_IN_USE" 前台模糊定位
 * - "LOCATION.FINE.WHEN_IN_USE" 前台精确定位
 * - "LOCATION.COARSE.ALWAYS" 后台模糊定位，仅支持检查
 * - "LOCATION.FINE.ALWAYS" 后台精确定位，仅支持检查
 *
 * 两个接口都在主线程回调一次。全部满足时调用 onGranted，否则调用 onDenied。
 * 两个回调的 reasons 都与入参逐项对齐。权限结果只代表本次调用时的状态。
 * 不支持的名称（包括原生权限字符串）在调用线程直接抛出 IllegalArgumentException。
 */
class PermissionController {
    /** 实时检查上述四种权限，不弹出授权窗口。 */
    fun check(
        context: Context,
        permissions: Array<String>,
        onGranted: (reasons: Array<PermissionReason>) -> Unit,
        onDenied: (reasons: Array<PermissionReason>) -> Unit
    ) {
        val requested = permissions.toList()
        val required = requested.map { resolve(it, requesting = false) }
        val appContext = context.applicationContext
        onMain {
            val reasons = try {
                Array(requested.size) { index ->
                    val granted = XXPermissions.isGranted(appContext, required[index])
                    PermissionReason(requested[index], granted, if (granted) "GRANTED" else "NOT_GRANTED")
                }
            } catch (exception: RuntimeException) {
                onDenied(requested.failure("REQUEST_FAILED"))
                return@onMain
            }
            if (reasons.isNotEmpty() && reasons.all { it.granted }) {
                onGranted(reasons)
            } else {
                onDenied(reasons)
            }
        }
    }

    /**
     * 申请前台模糊或精确定位。已授权时 XXPermissions 直接完成申请。
     * 两种 ALWAYS 均回调 onDenied，原因为 "INVALID_REQUEST"，不申请后台权限。
     */
    fun request(
        activity: Activity,
        permissions: Array<String>,
        onGranted: (reasons: Array<PermissionReason>) -> Unit,
        onDenied: (reasons: Array<PermissionReason>) -> Unit
    ) {
        val requested = permissions.toList()
        val required = requested.map { resolve(it, requesting = true) }
        onMain {
            if (required.isEmpty() || required.any { it.isEmpty() }) {
                onDenied(requested.failure("INVALID_REQUEST"))
                return@onMain
            }
            if (activity.isFinishing || activity.isDestroyed) {
                onDenied(requested.failure("ACTIVITY_UNAVAILABLE"))
                return@onMain
            }
            if (activeRequests.containsKey(activity)) {
                onDenied(requested.failure("REQUEST_IN_PROGRESS"))
                return@onMain
            }

            val result = PermissionResultCallback(requested, required, onGranted, onDenied) {
                activeRequests.remove(activity)?.let {
                    activity.application.unregisterActivityLifecycleCallbacks(it)
                }
            }
            val observer = object : Application.ActivityLifecycleCallbacks {
                override fun onActivityDestroyed(destroyed: Activity) {
                    if (destroyed === activity) result.fail("ACTIVITY_UNAVAILABLE")
                }

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityStarted(activity: Activity) = Unit
                override fun onActivityResumed(activity: Activity) = Unit
                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivityStopped(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            }
            activeRequests[activity] = observer
            activity.application.registerActivityLifecycleCallbacks(observer)
            try {
                XXPermissions.with(activity)
                    .permission(required.flatten().distinct())
                    .interceptor(result)
                    .request(result)
            } catch (exception: RuntimeException) {
                if (result.isCompleted) throw exception
                result.fail("REQUEST_FAILED")
            }
        }
    }

    // 空列表表示该名称只允许检查。Android 8–9 没有单独的后台定位权限。
    private fun resolve(p: String, requesting: Boolean): List<String> {
        if (p == "LOCATION.COARSE.WHEN_IN_USE") {
            return listOf("android.permission.ACCESS_COARSE_LOCATION")
        } else if (p == "LOCATION.FINE.WHEN_IN_USE") {
            // Android 12 起，从模糊升级到精确时也要同时申请两项。
            if (requesting && Build.VERSION.SDK_INT >= 31) {
                return listOf(
                    "android.permission.ACCESS_COARSE_LOCATION",
                    "android.permission.ACCESS_FINE_LOCATION"
                )
            }
            return listOf("android.permission.ACCESS_FINE_LOCATION")
        } else if (p == "LOCATION.COARSE.ALWAYS") {
            if (requesting) return emptyList()
            if (Build.VERSION.SDK_INT >= 29) {
                return listOf(
                    "android.permission.ACCESS_COARSE_LOCATION",
                    "android.permission.ACCESS_BACKGROUND_LOCATION"
                )
            }
            return listOf("android.permission.ACCESS_COARSE_LOCATION")
        } else if (p == "LOCATION.FINE.ALWAYS") {
            if (requesting) return emptyList()
            if (Build.VERSION.SDK_INT >= 29) {
                return listOf(
                    "android.permission.ACCESS_FINE_LOCATION",
                    "android.permission.ACCESS_BACKGROUND_LOCATION"
                )
            }
            return listOf("android.permission.ACCESS_FINE_LOCATION")
        } else {
            throw IllegalArgumentException("Unsupported permission: $p")
        }
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post { block() }
    }

    private companion object {
        val mainHandler = Handler(Looper.getMainLooper())
        // 仅在主线程访问，同一 Activity 的所有 Controller 实例共用。
        val activeRequests = WeakHashMap<Activity, Application.ActivityLifecycleCallbacks>()
    }
}
