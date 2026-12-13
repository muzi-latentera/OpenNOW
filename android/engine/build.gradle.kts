// CreteOS embedded engine: the OpenNOW client built as a library from the app's own sources, for the CreteOS
// app to include (one APK; the client runs in CreteOS's ":gfn" process). Kept beside the app module so upstream
// merges only touch app/. CreteOS applies the WebRTC class transforms (buildSrc) itself: they must run where
// WebRTC is packaged, which for a library is the consuming app.
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val appSources = rootProject.file("app/src")

android {
    namespace = "com.opencloudgaming.opennow"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        minSdk = 24
        consumerProguardFiles(rootProject.file("app/proguard-rules.pro"))
        // Fields the app module's BuildConfig provides and the shared sources read.
        buildConfigField("String", "APPLICATION_ID", "\"com.opencloudgaming.opennow\"")
        buildConfigField("String", "VERSION_NAME", "\"2.6.6-creteos\"")
        buildConfigField("int", "VERSION_CODE", "222")
        buildConfigField("boolean", "APK_UPDATES_SUPPORTED", "false")
        buildConfigField("boolean", "PLAY_STORE_RELEASE", "false")
        buildConfigField("boolean", "LOCAL_APP_LAUNCHER_SUPPORTED", "false")
        // Ads never initialise here (CreteBuild.active); Google's test units keep the code compiling.
        buildConfigField("String", "CATALOG_TOP_NATIVE_AD_UNIT_ID", "\"ca-app-pub-3940256099942544/2247696110\"")
        buildConfigField("String", "CATALOG_INLINE_NATIVE_AD_UNIT_ID", "\"ca-app-pub-3940256099942544/2247696110\"")
        buildConfigField("String", "COLOURS_REWARDED_AD_UNIT_ID", "\"ca-app-pub-3940256099942544/5224354917\"")
        buildConfigField("String", "QUEUE_BANNER_AD_UNIT_ID", "\"ca-app-pub-3940256099942544/9214589741\"")
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    sourceSets {
        getByName("main") {
            manifest.srcFile("src/main/AndroidManifest.xml")
            kotlin.directories.add(appSources.resolve("main/java").absolutePath)
            java.directories.add(appSources.resolve("main/java").absolutePath)
            // No Boosteroid or APK updater inside CreteOS: the Play-bundle stubs.
            kotlin.directories.add(appSources.resolve("playBundle/java").absolutePath)
            res.directories.add(appSources.resolve("main/res").absolutePath)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    externalNativeBuild {
        cmake {
            path = appSources.resolve("main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
}

// The same generated inputs as the app (see app/build.gradle.kts).
val appProject = project(":app")
val touchButtonResources = appProject.layout.buildDirectory.dir("generated/touchButtonResources")
android.sourceSets.getByName("main").res.directories.add(touchButtonResources.get().asFile.absolutePath)
val changelogAssets = appProject.layout.buildDirectory.dir("generated/changelogAssets")
android.sourceSets.getByName("main").assets.directories.add(changelogAssets.get().asFile.absolutePath)
val nvstJniOutput = appProject.layout.buildDirectory.dir("generated/nvstJniLibs")
android.sourceSets.getByName("main").jniLibs.directories.add(nvstJniOutput.get().asFile.absolutePath)
tasks.named("preBuild").configure {
    dependsOn(":app:generateTouchButtonResources", ":app:packageChangelog", ":app:buildNvst")
}

val webrtcSource: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}
dependencies { webrtcSource("io.github.webrtc-sdk:android:150.7871.10@aar") }
val patchWebRtc = tasks.register<com.opencloudgaming.buildlogic.WebRtcAarPatchTask>("patchWebRtc") {
    sourceAar.fileProvider(webrtcSource.elements.map { it.single().asFile })
    patchedAar.set(layout.buildDirectory.file("webrtc/webrtc-150.7871.10-opennow.aar"))
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        languageVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_1_9)
        freeCompilerArgs.add("-Xbackend-threads=0")
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.browser:browser:1.10.0")
    implementation("androidx.fragment:fragment:1.9.1")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.core:core:1.19.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.media3:media3-common:1.11.1")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-ui:1.11.1")
    implementation("androidx.work:work-runtime:2.12.0")
    implementation("io.coil-kt.coil3:coil-compose:3.6.3")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.6.3")
    implementation("com.squareup.okhttp3:logging-interceptor:5.5.1")
    implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:5.5.1")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("com.google.android.play:app-update:2.1.0")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    implementation("com.google.android.gms:play-services-ads:25.5.0")
    implementation("com.google.android.ump:user-messaging-platform:4.0.0")
    implementation("com.google.mlkit:language-id:17.0.6")
    implementation("com.google.mlkit:genai-prompt:1.0.0")
    // WebRTC with the app's audio/texture adjustments applied ahead of time (patchWebRtc below), so the
    // consuming app (CreteOS) needs no class transform of its own.
    implementation(files(patchWebRtc.flatMap { it.patchedAar }))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.snakeyaml:snakeyaml-engine:3.2")
}

// The engine's sources are OpenNOW's own app sources, linted there. Analysing them again for CreteOS's lint ran out of
// memory in OpenNowStreamSurface.kt (13 Dec, 10 GB heap), so the library takes no lint analysis of its own.
tasks.configureEach {
    if (name.startsWith("lintAnalyze") || name.startsWith("generate") && name.endsWith("LintModel")) enabled = false
}
