package com.amrai.toolwindow.chat.parser

interface MessageParser {

    fun parse(input: String): List<Segment>
}