package com.amrai.toolwindow.chat

import com.amrai.conversations.message.Message
import com.amrai.psistructure.models.ClassStructure
import com.amrai.toolwindow.ToolWindowInitialState

fun interface InitialMessageSubmitHandler {
    fun submitInitialMessage(
        message: Message,
        psiStructure: Set<ClassStructure>,
        initialState: ToolWindowInitialState
    )
}
