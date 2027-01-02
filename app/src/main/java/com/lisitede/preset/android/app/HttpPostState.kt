package com.lisitede.preset.android.app

data class HttpPostState(
    val isLoading: Boolean = false,
    val response: String = "",
    val error: String? = null
)
