package com.lagradost.cloudstream4

import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.lagradost.cloudstream4.next.NextHome

fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = "CloudStream Next") {
        NextHome()
    }
}
