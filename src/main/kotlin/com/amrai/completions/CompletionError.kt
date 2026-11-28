package com.amrai.completions

data class CompletionError @JvmOverloads constructor(
    val message: String,
    val code: String? = null
)
