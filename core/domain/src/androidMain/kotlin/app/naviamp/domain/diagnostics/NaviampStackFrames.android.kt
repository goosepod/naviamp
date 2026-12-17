package app.naviamp.domain.diagnostics

internal actual fun naviampStackFrames(throwable: Throwable): List<String> =
    throwable.stackTrace.map { frame -> "${frame.className}.${frame.methodName}(${frame.fileName}:${frame.lineNumber})" }
