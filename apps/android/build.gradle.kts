import java.util.zip.ZipFile
import org.gradle.api.tasks.Sync
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

val composeVersion = libs.versions.compose.get()
val naviampVersionName = rootProject.file("VERSION").readText().trim()
val naviampVersionCode = rootProject.file("VERSION_CODE").readText().trim().toInt()
val androidReleaseKeystore = providers.environmentVariable("NAVIAMP_ANDROID_KEYSTORE")
val androidReleaseKeystorePassword = providers.environmentVariable("NAVIAMP_ANDROID_KEYSTORE_PASSWORD")
val androidReleaseKeyAlias = providers.environmentVariable("NAVIAMP_ANDROID_KEY_ALIAS")
val androidReleaseKeyPassword = providers.environmentVariable("NAVIAMP_ANDROID_KEY_PASSWORD")
val signDebugWithReleaseKey = providers.gradleProperty("naviamp.android.signDebugWithReleaseKey")
    .map(String::toBoolean)
    .orElse(false)
val connectDebugHost = providers.gradleProperty("naviamp.connect.debugHost").orElse("")
val hasAndroidReleaseSigning = listOf(
    androidReleaseKeystore,
    androidReleaseKeystorePassword,
    androidReleaseKeyAlias,
    androidReleaseKeyPassword,
).all { it.isPresent }

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "app.naviamp.android"
    compileSdk = 37
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "app.naviamp.android"
        minSdk = 26
        targetSdk = 36
        versionCode = naviampVersionCode
        versionName = naviampVersionName
        resValue("string", "app_name", "Naviamp")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "NAVIAMP_CONNECT_DEBUG_HOST", "\"\"")
        externalNativeBuild {
            cmake { arguments += "-DANDROID_STL=c++_shared" }
        }
    }

    signingConfigs {
        if (hasAndroidReleaseSigning) {
            create("release") {
                storeFile = file(androidReleaseKeystore.get())
                storePassword = androidReleaseKeystorePassword.get()
                keyAlias = androidReleaseKeyAlias.get()
                keyPassword = androidReleaseKeyPassword.get()
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".v2test"
            versionNameSuffix = "-v2test"
            resValue("string", "app_name", "Naviamp v2 Test")
            val escapedConnectDebugHost = connectDebugHost.get()
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
            buildConfigField("String", "NAVIAMP_CONNECT_DEBUG_HOST", "\"$escapedConnectDebugHost\"")
            if (hasAndroidReleaseSigning && signDebugWithReleaseKey.get()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            if (hasAndroidReleaseSigning) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            ndk.debugSymbolLevel = "SYMBOL_TABLE"
        }
        create("benchmark") {
            initWith(getByName("release"))
            applicationIdSuffix = ".benchmark"
            versionNameSuffix = "-benchmark"
            resValue("string", "app_name", "Naviamp v2 Benchmark")
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            isProfileable = true
            matchingFallbacks += listOf("release")
        }
        create("profileable") {
            initWith(getByName("release"))
            applicationIdSuffix = ".v2test"
            versionNameSuffix = "-v2test-profileable"
            resValue("string", "app_name", "Naviamp v2 Profileable")
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            isProfileable = true
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { buildConfig = true; resValues = true }

    sourceSets.getByName("main").jniLibs.srcDir(
        project.layout.projectDirectory.dir("../../native/bass-jni/vendor/android"),
    )
    externalNativeBuild {
        cmake { path = project.layout.projectDirectory.file("../../native/bass-jni/CMakeLists.txt").asFile }
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

androidComponents {
    // Keep the existing release-unit-test CI gate when AGP creates only debug host tests by default.
    beforeVariants(selector().withBuildType("release")) { variant ->
        variant.hostTests.getValue(com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE).enable = true
    }
}

dependencies {
    implementation(project(":platforms:android"))
    implementation(project(":core:domain"))
    implementation(project(":core:presentation"))
    implementation(project(":core:ui"))
    implementation(libs.activity.compose)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.media)
    implementation(libs.androidx.profileinstaller)
    implementation("org.jetbrains.compose.foundation:foundation:$composeVersion")
    implementation(libs.compose.material3)
    implementation("org.jetbrains.compose.runtime:runtime:$composeVersion")
    implementation("org.jetbrains.compose.ui:ui:$composeVersion")
    implementation(libs.kotlinx.coroutines.core)
    implementation("com.google.android.gms:play-services-cast-framework:22.3.1")
    // Connect QR scanning (#715): camera preview and decoding without Google Play Services.
    implementation(libs.zxing.android.embedded)
    implementation(libs.androidx.lifecycle.runtime.compose)

    testImplementation(project(":core:testkit"))
    testImplementation(kotlin("test-junit"))
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(project(":core:testkit"))
    androidTestImplementation(libs.sqldelight.android.driver)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(kotlin("test-junit"))
    androidTestImplementation(libs.ktor.client.core)
    androidTestImplementation("org.jetbrains.compose.ui:ui-test:$composeVersion")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
}

tasks.register("verifyDebugBassNativePackage") {
    group = "verification"
    description = "Verifies that the debug APK contains Naviamp JNI plus BASS native libraries for each packaged ABI."
    dependsOn("assembleDebug")
    val apkFile = layout.buildDirectory.file("outputs/apk/debug/android-debug.apk")
    inputs.file(apkFile)
    doLast {
        val apk = apkFile.get().asFile
        check(apk.isFile) { "Debug APK was not found at ${apk.absolutePath}" }
        val requiredAbis = listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
        val requiredLibraries = listOf(
            "libnaviamp_bass.so",
            "libbass.so",
            "libbass_ssl.so",
            "libbassmix.so",
            "libbass_aac.so",
            "libbass_ac3.so",
            "libbass_mpc.so",
            "libbassalac.so",
            "libbassape.so",
            "libbassdsd.so",
            "libbassflac.so",
            "libbasshls.so",
            "libbassmidi.so",
            "libbassopus.so",
            "libbasswebm.so",
            "libbasswv.so",
            "libc++_shared.so",
        )
        val entries = ZipFile(apk).use { zip -> zip.entries().asSequence().map { it.name }.toSet() }
        val missing = requiredAbis.flatMap { abi ->
            requiredLibraries.mapNotNull { library -> "lib/$abi/$library".takeUnless(entries::contains) }
        }
        check(missing.isEmpty()) { "Debug APK is missing native playback libraries: ${missing.joinToString()}" }
        val expectedBassLibraries = requiredLibraries.filter { it.startsWith("libbass") }.toSet()
        val unexpected = requiredAbis.flatMap { abi ->
            entries.asSequence()
                .filter { it.startsWith("lib/$abi/libbass") && it.endsWith(".so") }
                .map { it.substringAfterLast('/') }
                .filterNot(expectedBassLibraries::contains)
                .map { "lib/$abi/$it" }
                .toList()
        }
        check(unexpected.isEmpty()) {
            "Debug APK contains unexpected BASS libraries: ${unexpected.joinToString()}"
        }
    }
}

tasks.register<Sync>("stageReleaseArtifacts") {
    group = "distribution"
    description = "Stages one phone/tablet/TV Android release as an APK and Google Play App Bundle."
    dependsOn("assembleRelease", "bundleRelease")
    from(layout.buildDirectory.dir("outputs/apk/release")) {
        include("*.apk")
        rename { "Naviamp-$naviampVersionName-android.apk" }
    }
    from(layout.buildDirectory.dir("outputs/bundle/release")) {
        include("*.aab")
        rename { "Naviamp-$naviampVersionName-android.aab" }
    }
    from(layout.buildDirectory.file("outputs/mapping/release/mapping.txt")) {
        rename { "Naviamp-$naviampVersionName-android-mapping.txt" }
    }
    from(layout.buildDirectory.file("outputs/native-debug-symbols/release/native-debug-symbols.zip")) {
        rename { "Naviamp-$naviampVersionName-android-native-debug-symbols.zip" }
    }
    into(layout.buildDirectory.dir("release-artifacts"))
    doLast {
        listOf(
            "Naviamp-$naviampVersionName-android.apk",
            "Naviamp-$naviampVersionName-android.aab",
            "Naviamp-$naviampVersionName-android-mapping.txt",
            "Naviamp-$naviampVersionName-android-native-debug-symbols.zip",
        ).forEach { filename ->
            val artifact = layout.buildDirectory.file("release-artifacts/$filename").get().asFile
            check(artifact.isFile) { "Versioned Android release artifact was not produced: ${artifact.absolutePath}" }
            check(artifact.length() > 0L) { "Versioned Android release artifact is empty: ${artifact.absolutePath}" }
        }
    }
}

tasks.register("verifyReleaseOptimization") {
    group = "verification"
    description = "Builds the Android release and verifies R8 and diagnostic artifacts."
    dependsOn("stageReleaseArtifacts")
    doLast {
        val artifactDirectory = layout.buildDirectory.dir("release-artifacts").get().asFile
        val apk = artifactDirectory.resolve("Naviamp-$naviampVersionName-android.apk")
        val mapping = artifactDirectory.resolve("Naviamp-$naviampVersionName-android-mapping.txt")
        val usage = layout.buildDirectory.file("outputs/mapping/release/usage.txt").get().asFile
        val nativeSymbols = artifactDirectory.resolve(
            "Naviamp-$naviampVersionName-android-native-debug-symbols.zip",
        )

        val dexBytes = ZipFile(apk).use { zip ->
            zip.entries().asSequence()
                .filter { it.name.endsWith(".dex") }
                .sumOf { it.size }
        }
        check(dexBytes in 1 until 20_000_000) {
            "Optimized release DEX size must remain below 20 MB; found $dexBytes bytes"
        }
        check(mapping.readText().lineSequence().any {
            it == "app.naviamp.android.playback.AndroidBassJni -> app.naviamp.android.playback.AndroidBassJni:"
        }) {
            "R8 mapping does not preserve the name-based AndroidBassJni boundary"
        }
        val callbackClass = "app.naviamp.domain.playback.BassEndSyncCallback"
        val callbackHeader = "$callbackClass -> $callbackClass:"
        val mappingLines = mapping.readLines()
        val callbackStart = mappingLines.indexOf(callbackHeader)
        check(callbackStart >= 0) { "R8 mapping does not preserve the shared JNI end callback class" }
        val callbackMembers = mappingLines.drop(callbackStart + 1)
            .takeWhile { it.isBlank() || it.startsWith(" ") || it.startsWith("#") }
        check(callbackMembers.any { it.contains("void onEndSync(int)") && it.endsWith(" -> onEndSync") }) {
            "R8 mapping does not preserve the shared JNI end callback method"
        }
        check(usage.isFile && usage.length() > 0L) { "R8 did not report removed release code" }
        check(ZipFile(nativeSymbols).use { it.size() > 0 }) {
            "Android native debug-symbol archive is empty"
        }
    }
}

// Preserve existing local automation while routing every distribution build through one owner.
tasks.register("stageReleaseApk") {
    group = "distribution"
    description = "Compatibility alias for stageReleaseArtifacts (Android APK and App Bundle)."
    dependsOn("stageReleaseArtifacts")
}

// Crash-acceptance hook: only compiled in when explicitly requested; normal builds never contain it.
if (providers.gradleProperty("naviamp.crashTestHook").orNull == "true") {
    listOf("release", "benchmark").forEach { buildType ->
        android.sourceSets.getByName(buildType) {
            kotlin.directories += "src/crashTest/kotlin"
            manifest.srcFile("src/crashTest/AndroidManifest.xml")
        }
    }
}
