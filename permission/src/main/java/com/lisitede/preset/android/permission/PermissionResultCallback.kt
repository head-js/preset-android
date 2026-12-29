package com.lisitede.preset.android.permission

import com.hjq.permissions.OnPermissionCallback
import java.util.concurrent.atomic.AtomicBoolean

/** XXPermissions can report partial grants before reporting the denied permissions. */
internal class PermissionResultCallback(
    private val onSuccess: () -> Unit,
    private val onFailure: (PermissionFailure) -> Unit,
    private val onFinished: () -> Unit = {}
) : OnPermissionCallback {
    private val completed = AtomicBoolean(false)

    val isCompleted: Boolean get() = completed.get()

    override fun onGranted(permissions: MutableList<String>, allGranted: Boolean) {
        if (allGranted) succeed()
    }

    override fun onDenied(permissions: MutableList<String>, doNotAskAgain: Boolean) {
        fail(PermissionFailure(PermissionFailureReason.DENIED, permissions.toList(), doNotAskAgain))
    }

    fun succeed() {
        if (completed.compareAndSet(false, true)) {
            onFinished()
            onSuccess()
        }
    }

    fun fail(failure: PermissionFailure) {
        if (completed.compareAndSet(false, true)) {
            onFinished()
            onFailure(failure)
        }
    }
}
