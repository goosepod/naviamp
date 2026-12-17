package app.naviamp.domain.diagnostics

import kotlin.experimental.ExperimentalNativeApi

@OptIn(ExperimentalNativeApi::class)
internal actual fun naviampStackFrames(throwable: Throwable): List<String> =
    throwable.getStackTrace().map(String::trim)
