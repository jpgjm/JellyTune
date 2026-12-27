import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21) } }

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

dependencies {
    implementation(project(":shared"))
    // CMP 1.13 publishes one desktop artifact with the natives of every OS (currentOs is deprecated)
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.vlcj)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    testImplementation(kotlin("test"))
}

val appName = providers.gradleProperty("app.name").get()

compose.desktop {
    application {
        mainClass = "com.example.jellytune.desktop.MainKt"
        // HotSpot writes hsperfdata_<user> to GetTempPath() (%TEMP%) while running (OpenJDK perfMemory_windows.cpp);
        // turning it off keeps the portable app out of %TEMP% (only jstat-style monitoring is lost)
        jvmArgs += listOf("-XX:-UsePerfData")
        nativeDistributions {
            targetFormats(TargetFormat.AppImage)
            packageName = appName
            packageVersion = providers.gradleProperty("app.version").get()
            vendor = appName
            // The modules :desktopApp:suggestRuntimeModules listed (2026-12-27)
            modules("java.instrument", "java.management", "jdk.unsupported")
            // Windows-PRNG for the default SecureRandom (DefaultSecureRandom.kt); the module exists only in
            // Windows JDKs, and jpackage builds the Windows image on Windows
            if (System.getProperty("os.name").startsWith("Windows")) modules("jdk.crypto.mscapi")
            windows {
                iconFile.set(project.file("icons/app.ico"))
            }
        }
    }
}
