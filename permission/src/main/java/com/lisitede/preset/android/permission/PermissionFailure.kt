package com.lisitede.preset.android.permission

/** An authorization result only; the caller decides how to handle it. */
data class PermissionFailure(
    val reason: PermissionFailureReason,
    val permissions: List<String>,
    val doNotAskAgain: Boolean = false
)

enum class PermissionFailureReason {
    NOT_GRANTED,
    DENIED,
    INVALID_REQUEST,
    ACTIVITY_UNAVAILABLE,
    REQUEST_IN_PROGRESS,
    REQUEST_FAILED
}
