import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask

val generatedNaviampVersionSources = layout.buildDirectory.dir("generated/naviampVersion/commonMain")
val generateNaviampVersion by tasks.registering {
    val versionFile = rootProject.layout.projectDirectory.file("VERSION")
    val buildNumberFile = rootProject.layout.projectDirectory.file("VERSION_CODE")
    val outputDir = generatedNaviampVersionSources
    inputs.file(versionFile)
    inputs.file(buildNumberFile)
    outputs.dir(outputDir)
    doLast {
        val version = versionFile.asFile.readText().trim()
        val buildNumber = buildNumberFile.asFile.readText().trim()
        val escapedVersion = version.replace("\\", "\\\\").replace("\"", "\\\"")
        val packageDir = outputDir.get().file("app/naviamp/domain/network").asFile
        packageDir.mkdirs()
        packageDir.resolve("NaviampClientIdentity.kt").writeText(
            """
            package app.naviamp.domain.network

            const val NaviampAppVersion = "$escapedVersion"
            const val NaviampAppBuildNumber = "$buildNumber"
            const val NaviampClientName = "Naviamp"
            const val NaviampUserAgent = "Naviamp/$escapedVersion"
            const val NaviampProjectUserAgent = "Naviamp/$escapedVersion (https://github.com/goosepod/naviamp)"
            """.trimIndent(),
        )
    }
}

// External-service keys come from a Gradle property or environment variable at build time and are
// never committed. A missing key generates an empty constant, and the matching lookups are skipped.
val generatedNaviampServiceKeySources = layout.buildDirectory.dir("generated/naviampServiceKeys/commonMain")
val fanartTvProjectKey = providers.gradleProperty("naviamp.fanartTv.projectKey")
    .orElse(providers.environmentVariable("NAVIAMP_FANARTTV_PROJECT_KEY"))
    .orElse("")
val generateNaviampServiceKeys by tasks.registering {
    val outputDir = generatedNaviampServiceKeySources
    val key = fanartTvProjectKey
    inputs.property("fanartTvProjectKey", key)
    outputs.dir(outputDir)
    doLast {
        // fanart.tv keys are hexadecimal; anything else is dropped so the value cannot break the source.
        val value = key.get().trim().filter { it.isLetterOrDigit() }
        val packageDir = outputDir.get().file("app/naviamp/domain/artwork").asFile
        packageDir.mkdirs()
        packageDir.resolve("NaviampServiceKeys.kt").writeText(
            """
            package app.naviamp.domain.artwork

            /** Build-time fanart.tv project key; empty when the build had none. */
            internal const val NaviampFanartTvProjectKey: String = "$value"
            """.trimIndent(),
        )
    }
}

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.multiplatform.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kover)
}

kotlin {
    android {
        namespace = "app.naviamp.domain"
        compileSdk = 37
        minSdk = 26
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
        withHostTest {}
    }
    jvm()
    iosArm64()
    iosSimulatorArm64()
    val tvosEnabled = providers.gradleProperty("naviamp.tvos.enabled").orNull == "true"
    if (tvosEnabled) {
        tvosArm64()
        tvosSimulatorArm64()
        applyDefaultHierarchyTemplate()
    }

    sourceSets {
        commonMain {
            kotlin.srcDir(generatedNaviampVersionSources)
            kotlin.srcDir(generatedNaviampServiceKeySources)
            dependencies {
                api(project(":core:audio-tags"))
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.ktor.client.core)
            }
        }

        commonTest.dependencies {
            implementation(project(":core:audio-tags-fixtures"))
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }

        androidMain.dependencies {
            implementation(libs.ktor.client.cio)
        }

        jvmMain.dependencies {
            implementation(libs.ktor.client.cio)
        }

        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
        if (tvosEnabled) getByName("tvosMain").dependencies {
            implementation(libs.ktor.client.darwin)
        }
    }
}

tasks.withType<KotlinCompilationTask<*>>().configureEach {
    dependsOn(generateNaviampVersion, generateNaviampServiceKeys)
}
