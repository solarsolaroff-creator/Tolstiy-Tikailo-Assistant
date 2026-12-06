package com.tolstiy.tikailo

data class ChatMessage(
    val text: String,
    val fromUser: Boolean,
    val pending: Boolean = false
)
