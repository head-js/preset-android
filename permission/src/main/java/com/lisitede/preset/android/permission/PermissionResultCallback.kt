package com.lisitede.preset.android.permission

import android.app.Activity
import com.hjq.permissions.OnPermissionCallback
import com.hjq.permissions.OnPermissionInterceptor
import java.util.concurrent.atomic.AtomicBoolean

internal fun List<String>.failure(reason: String) =
    Array(size) { PermissionReason(this[it], false, reason) }

/** 仅保存本次申请的回调信息。XXPermissions 18.63 在最后的 finish 回调中提供 skipRequest。 */
internal class PermissionResultCallback(
    private val requested: List<String>,
    private val required: List<List<String>>,
    private val onGranted: (Array<PermissionReason>) -> Unit,
    private val onDenied: (Array<PermissionReason>) -> Unit,
    private val onFinished: () -> Unit
) : OnPermissionCallback, OnPermissionInterceptor {
    private val completed = AtomicBoolean(false)
    private var grantedPermissions: List<String> = emptyList()
    private var doNotAskAgain = false

    val isCompleted: Boolean get() = completed.get()

    override fun onGranted(permissions: MutableList<String>, allGranted: Boolean) {
        grantedPermissions = permissions.toList()
    }

    override fun onDenied(permissions: MutableList<String>, doNotAskAgain: Boolean) {
        this.doNotAskAgain = doNotAskAgain
    }

    override fun finishPermissionRequest(
        activity: Activity,
        allPermissions: MutableList<String>,
        skipRequest: Boolean,
        callback: OnPermissionCallback?
    ) {
        // 精确定位申请可能同时收到 COARSE 授权和 FINE 拒绝，只向调用方返回一次失败。
        complete(Array(requested.size) { index ->
            if (grantedPermissions.containsAll(required[index])) {
                PermissionReason(
                    requested[index], true,
                    if (skipRequest) "ALREADY_GRANTED" else "GRANTED_AFTER_REQUEST",
                    skipRequest = skipRequest
                )
            } else {
                PermissionReason(requested[index], false, "DENIED", doNotAskAgain, skipRequest)
            }
        })
    }

    fun fail(reason: String) = complete(requested.failure(reason))

    private fun complete(reasons: Array<PermissionReason>) {
        if (!completed.compareAndSet(false, true)) return
        onFinished()
        if (reasons.all { it.granted }) onGranted(reasons) else onDenied(reasons)
    }
}
