package com.lisitede.preset.android.permission

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.hjq.permissions.XXPermissions
import java.util.WeakHashMap

/**
 * Checks and requests permissions without performing any business operation.
 * Both terminal callbacks run on the main thread. All permissions must be granted for success.
 */
class PermissionController {
    /** Checks the current system state without showing any authorization UI. */
    fun check(
        context: Context,
        permissions: Array<String>,
        onSuccess: () -> Unit,
        onFailure: (PermissionFailure) -> Unit
    ) {
        val requested = permissions.distinct()
        val appContext = context.applicationContext
        onMain {
            val result = PermissionResultCallback(onSuccess, onFailure)
            if (!validate(requested, result)) return@onMain
            try {
                val denied = XXPermissions.getDenied(appContext, requested)
                if (denied.isEmpty()) {
                    result.succeed()
                } else {
                    result.fail(PermissionFailure(PermissionFailureReason.NOT_GRANTED, denied.toList()))
                }
            } catch (exception: RuntimeException) {
                if (result.isCompleted) throw exception
                result.fail(PermissionFailure(PermissionFailureReason.REQUEST_FAILED, requested))
            }
        }
    }

    /** Already granted permissions succeed immediately; otherwise XXPermissions requests them. */
    fun request(
        activity: Activity,
        permissions: Array<String>,
        onSuccess: () -> Unit,
        onFailure: (PermissionFailure) -> Unit
    ) {
        val requested = permissions.distinct()
        onMain {
            val result = PermissionResultCallback(onSuccess, onFailure) {
                activeRequests.remove(activity)?.let { pending ->
                    activity.application.unregisterActivityLifecycleCallbacks(pending.observer)
                }
            }
            // Validate before registering this request, without removing an existing request.
            if (requested.isEmpty() || requested.any { it.isBlank() }) {
                onFailure(PermissionFailure(PermissionFailureReason.INVALID_REQUEST, requested))
                return@onMain
            }
            if (activity.isFinishing || activity.isDestroyed) {
                onFailure(PermissionFailure(PermissionFailureReason.ACTIVITY_UNAVAILABLE, requested))
                return@onMain
            }
            if (activeRequests.containsKey(activity)) {
                onFailure(PermissionFailure(PermissionFailureReason.REQUEST_IN_PROGRESS, requested))
                return@onMain
            }

            val observer = object : Application.ActivityLifecycleCallbacks {
                override fun onActivityDestroyed(destroyed: Activity) {
                    if (destroyed === activity) {
                        result.fail(PermissionFailure(PermissionFailureReason.ACTIVITY_UNAVAILABLE, requested))
                    }
                }

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityStarted(activity: Activity) = Unit
                override fun onActivityResumed(activity: Activity) = Unit
                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivityStopped(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            }
            activeRequests[activity] = PendingRequest(observer)
            activity.application.registerActivityLifecycleCallbacks(observer)
            try {
                XXPermissions.with(activity)
                    .permission(requested)
                    .request(result)
            } catch (exception: RuntimeException) {
                if (result.isCompleted) throw exception
                result.fail(PermissionFailure(PermissionFailureReason.REQUEST_FAILED, requested))
            }
        }
    }

    private fun validate(permissions: List<String>, result: PermissionResultCallback): Boolean {
        if (permissions.isEmpty() || permissions.any { it.isBlank() }) {
            result.fail(PermissionFailure(PermissionFailureReason.INVALID_REQUEST, permissions))
            return false
        }
        return true
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post { block() }
    }

    private class PendingRequest(val observer: Application.ActivityLifecycleCallbacks)

    private companion object {
        val mainHandler = Handler(Looper.getMainLooper())
        // Accessed only from the main thread, shared across controller instances.
        val activeRequests = WeakHashMap<Activity, PendingRequest>()
    }
}
