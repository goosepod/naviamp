plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.multiplatform.library) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.sqldelight) apply false
    alias(libs.plugins.kover)
}

dependencies {
    kover(project(":core:app"))
    kover(project(":core:audio-tags"))
    kover(project(":core:bootstrap"))
    kover(project(":core:domain"))
    kover(project(":core:presentation"))
    kover(project(":core:storage"))
    kover(project(":core:testkit"))
    kover(project(":core:tls-testkit"))
    kover(project(":core:ui"))
    kover(project(":providers:jellyfin"))
    kover(project(":providers:navidrome"))
    kover(project(":platforms:desktop"))
    kover(project(":apps:desktop"))
}

// Custom hierarchy selectors must recognize the Android-KMP plugin's target type.
// Otherwise a main compilation can silently become NO-SOURCE and publish an empty AAR.
tasks.register("verifySharedAndroidSourceGraph") {
    group = "verification"
    description = "Checks that shared Android compilations retain common production and test sources."
    doLast {
        val checked = mutableListOf<String>()
        subprojects.forEach { module ->
            val multiplatform = module.extensions.findByType<org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension>()
                ?: return@forEach
            multiplatform.targets.filter {
                it.platformType == org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType.androidJvm
            }.forEach { target ->
                target.compilations.forEach { compilation ->
                    val required = if (compilation.name == "main") "commonMain" else "commonTest"
                    check(compilation.allKotlinSourceSets.any { it.name == required }) {
                        "${module.path}:${compilation.name} lost $required; check the Android target hierarchy selector."
                    }
                    checked += "${module.path}:${compilation.name}"
                }
            }
        }
        check(checked.isNotEmpty()) { "No shared Android compilations were inspected." }
        logger.lifecycle("Verified common source ownership for ${checked.size} shared Android compilations.")
    }
}

kover {
    reports {
        filters {
            excludes {
                classes("app.naviamp.storage.NaviampStorageDatabase*")
                classes("app.naviamp.storage.*Queries*")
                classes("*.generated.resources.*")
            }
        }
        verify {
            rule("Aggregate line coverage") {
                minBound(60)
            }
        }
    }
}

val commonProductionSources = fileTree(layout.projectDirectory) {
    include("core/*/src/commonMain/**/*.kt")
    include("providers/*/src/commonMain/**/*.kt")
}

val hostProductionSources = fileTree(layout.projectDirectory) {
    include("apps/android/src/main/kotlin/**/*.kt")
    include("apps/desktop/src/desktopMain/kotlin/**/*.kt")
    include("platforms/android/src/main/kotlin/**/*.kt")
    include("platforms/desktop/src/desktopMain/kotlin/**/*.kt")
    include("apps/ios/src/iosMain/kotlin/**/*.kt")
    include("platforms/ios/src/iosMain/kotlin/**/*.kt")
    include("platforms/apple/src/appleMain/kotlin/**/*.kt")
    include("platforms/apple-media/src/appleMain/kotlin/**/*.kt")
    include("platforms/tvos/src/tvosMain/kotlin/**/*.kt")
    include("apps/tvos/src/tvosMain/kotlin/**/*.kt")
}

val existingHostProductDebt = emptySet<String>()
// MediaRouteButton is an Android SDK view; this adapter only opens its native Cast picker.
val nativeHostBoundaryExceptions = setOf(
    "apps/android/src/main/kotlin/app/naviamp/android/AndroidNaviampCastRoutePickerEffect.kt",
)

tasks.register("verifyCoreFirstArchitecture") {
    group = "verification"
    description = "Rejects platform APIs in common code and new host-owned product surfaces."
    inputs.files(commonProductionSources, hostProductionSources)
    inputs.property("existingHostProductDebt", existingHostProductDebt.sorted())
    inputs.property("nativeHostBoundaryExceptions", nativeHostBoundaryExceptions.sorted())

    doLast {
        val failures = mutableListOf<String>()
        val forbiddenCommonImport = Regex(
            """^\s*import\s+(?:android\.|androidx\.(?!compose\.)|java\.|javax\.|sun\.|com\.sun\.|platform\.|kotlinx\.cinterop\.)""",
        )
        // These lifecycle APIs ship common Kotlin implementations and compile on JVM, Android, and iOS.
        // Keep this list exact: Android-only androidx APIs remain forbidden in common production code.
        val sharedLifecycleImports = setOf(
            "androidx.lifecycle.Lifecycle",
            "androidx.lifecycle.LifecycleEventObserver",
            "androidx.lifecycle.compose.LocalLifecycleOwner",
        )
        commonProductionSources.files.sorted().forEach { source ->
            source.readLines().forEachIndexed { index, line ->
                val importedType = line.trim().removePrefix("import ").substringBefore(" as ")
                if (forbiddenCommonImport.containsMatchIn(line) && importedType !in sharedLifecycleImports) {
                    failures += "${source.relativeTo(projectDir).invariantSeparatorsPath}:${index + 1}: $line"
                }
            }
        }

        val productFileName = Regex(".*(?:Route|Actions|AppState|StateMachine).*\\.kt")
        hostProductionSources.files
            .map { it.relativeTo(projectDir).invariantSeparatorsPath }
            .filter { productFileName.matches(it.substringAfterLast('/')) }
            .filterNot(existingHostProductDebt::contains)
            .filterNot(nativeHostBoundaryExceptions::contains)
            .sorted()
            .forEach { path -> failures += "$path: new host-owned product surface is not allowlisted" }

        val forbiddenHostDeclaration = Regex(
            """^\s*(?:(?:data|sealed)\s+)?(?:class|interface|object|enum\s+class)\s+(?:SharedRoute|NaviampCoreCommand|NaviampAppShellActions|NaviampCoreState|NaviampCoreApp)\b""",
        )
        hostProductionSources.files.sorted().forEach { source ->
            source.readLines().forEachIndexed { index, line ->
                if (forbiddenHostDeclaration.containsMatchIn(line)) {
                    failures += "${source.relativeTo(projectDir).invariantSeparatorsPath}:${index + 1}: $line"
                }
            }
        }

        val forbiddenPortableHostStorageDeclaration = Regex(
            """^\s*(?:(?:data|internal)\s+)?class\s+(?:Android|Desktop)(?:AudioStore|AudioWaveformStore|LibraryIndexStore|LyricsOffsetStore|LyricsSidecarStore|ObjectByteStore|PendingProviderActionStore|PlaybackStore|ProviderResponseStore|RadioDjPresetStore|SidecarStatusStore|MediaSourceStorage|CacheMaintenanceRepository)\b""",
        )
        val forbiddenGeneratedStorageImport = Regex(
            """^\s*import\s+app\.naviamp\.storage\.(?:NaviampStorageQueries|Cached_audio|Downloaded_audio|Playback_history)\b""",
        )
        hostProductionSources.files.sorted().forEach { source ->
            source.readLines().forEachIndexed { index, line ->
                if (forbiddenPortableHostStorageDeclaration.containsMatchIn(line)) {
                    failures += "${source.relativeTo(projectDir).invariantSeparatorsPath}:${index + 1}: portable storage owner must live in core:storage"
                }
                if (forbiddenGeneratedStorageImport.containsMatchIn(line)) {
                    failures += "${source.relativeTo(projectDir).invariantSeparatorsPath}:${index + 1}: generated SQL rows/queries must be mapped in core:storage"
                }
            }
        }

        if (failures.isNotEmpty()) {
            throw GradleException(
                buildString {
                    appendLine("Core-first architecture guard failed:")
                    failures.forEach { appendLine("- $it") }
                    append("Move product code into common Core or document a genuine OS/API exception in the guard.")
                },
            )
        }
    }
}
