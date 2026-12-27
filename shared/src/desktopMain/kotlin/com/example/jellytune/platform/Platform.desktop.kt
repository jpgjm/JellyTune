package com.example.jellytune.platform

actual fun platformDescription(): String =
    "${System.getProperty("os.name")} ${System.getProperty("os.version")} (${System.getProperty("os.arch")}), " +
        "Java ${System.getProperty("java.version")}"

actual fun platformLog(level: String, tag: String, message: String) = println("$level $tag: $message")
