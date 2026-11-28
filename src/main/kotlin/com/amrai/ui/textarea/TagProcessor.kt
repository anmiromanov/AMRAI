package com.amrai.ui.textarea

import com.amrai.conversations.message.Message

fun interface TagProcessor {
    fun process(message: Message, promptBuilder: StringBuilder)
}
