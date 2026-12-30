package com.lisitede.preset.android.permission

/**
 * 与输入数组中同一位置的业务权限对应，SDK 额外申请的原生权限不单独返回。
 *
 * @property permission 调用方传入的定位权限名称。
 * @property granted 本次调用是否满足该项权限要求。
 * @property reason 检查结果为 "GRANTED" 或 "NOT_GRANTED"。申请结果为
 * "ALREADY_GRANTED"（已授权，跳过申请）、"GRANTED_AFTER_REQUEST"（申请后授权）
 * 或 "DENIED"（申请被拒绝）。流程失败时返回 "INVALID_REQUEST"（不支持申请）、
 * "ACTIVITY_UNAVAILABLE"、"REQUEST_IN_PROGRESS" 或 "REQUEST_FAILED"。
 * @property doNotAskAgain 申请被拒绝时原样返回 XXPermissions 的本次请求标记。
 * 仅授予模糊定位时该值可能为 true，系统仍可能允许后续升级到精确定位。
 * @property skipRequest XXPermissions 是否跳过申请流程。检查或未收到申请完成信息时为 null。
 */
data class PermissionReason(
    val permission: String,
    val granted: Boolean,
    val reason: String,
    val doNotAskAgain: Boolean = false,
    val skipRequest: Boolean? = null
)
