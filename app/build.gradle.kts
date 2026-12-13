import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val signingPropertiesFile = providers.gradleProperty("signingProperties").orNull
    ?.let(::file)
    ?: providers.environmentVariable("SIGNING_PROPERTIES").orNull?.let(::file)
    ?: rootProject.file("signing.properties").let { if (it.isFile) it else rootProject.file("../signing.properties") }
val signingProperties = Properties().apply {
    if (signingPropertiesFile.isFile) {
        signingPropertiesFile.inputStream().use { load(it) }
    }
}
val releaseSigningAvailable = signingPropertiesFile.isFile &&
    signingProperties.getProperty("storeFile").orEmpty().isNotBlank()

gradle.taskGraph.whenReady {
    if (allTasks.any { it.name == "assembleRelease" } && !releaseSigningAvailable) {
        throw GradleException("Release signing is not configured. Set the SIGNING_* secrets.")
    }
}

val gpsMockTest = providers.gradleProperty("uacGpsMockTest").orNull == "true"
if (gpsMockTest) {
    layout.buildDirectory.set(rootProject.layout.buildDirectory.dir("gps-mock-test/app"))
}

android {
    namespace = "com.uacspoofer.mobile"
    compileSdk = 35
    buildToolsVersion = "35.0.0"
    ndkVersion = "26.3.11579264"

    defaultConfig {
        applicationId = "app.simorgh.vpn"
        minSdk = 24
        targetSdk = 35
        versionCode = 9
        versionName = "1.0.5"

        // ABI-independent version code for the forced-update gate. defaultConfig.versionCode is
        // overridden per-ABI (base*10 + abi suffix) at output time, so the installed manifest code
        // is 101/102/103 for this build; the gate must compare on this flat BASE code instead, or a
        // lower-ABI split would be wrongly blocked. Keep it equal to versionCode above.
        buildConfigField("int", "BASE_VERSION_CODE", "9")
        buildConfigField("boolean", "TV_MODE", "false")
        buildConfigField(
            "String",
            "SIGNING_CERT_SHA256",
            "\"" + (providers.gradleProperty("signingCertSha256").orNull
                ?: "BB:0A:4F:E8:DC:12:DD:E8:36:30:18:7E:E7:FC:08:26:AC:E1:B2:46:4C:D3:49:64:49:A8:EA:AB:76:88:7E:ED") + "\"",
        )
        buildConfigField("boolean", "GPS_MOCK_TEST", "false")
        // Ed25519 public key (base64 of the raw 32 bytes) that signs engines.json for in-app engine
        // downloads. From -PenginesPubkey=... or the ENGINES_PUBKEY environment variable; empty
        // turns in-app downloads off (the add-on APK path keeps working). See docs/engine-download.md.
        val enginesPubkey = (providers.gradleProperty("enginesPubkey").orNull
            ?: providers.environmentVariable("ENGINES_PUBKEY").orNull).orEmpty().trim()
        check(enginesPubkey.matches(Regex("^[A-Za-z0-9+/=]*$"))) { "enginesPubkey must be base64" }
        buildConfigField("String", "ENGINES_PUBKEY", "\"" + enginesPubkey + "\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (releaseSigningAvailable) {
            create("release") {
                storeFile = signingPropertiesFile.parentFile.resolve(signingProperties.getProperty("storeFile"))
                storePassword = signingProperties.getProperty("storePassword")
                keyAlias = signingProperties.getProperty("keyAlias")
                keyPassword = signingProperties.getProperty("keyPassword")
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = false
            }
        }
    }

    buildTypes {
        debug {
            if (gpsMockTest) {
                buildConfigField("boolean", "GPS_MOCK_TEST", "true")
            }
            if (releaseSigningAvailable) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        // Release optimization with isolated render fixtures; never shipped as release.
        create("benchmark") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
        }
        create("tv") {
            initWith(getByName("debug"))
            buildConfigField("boolean", "TV_MODE", "true")
            matchingFallbacks += listOf("debug")
        }
    }

    sourceSets.getByName("debug").java.srcDir("src/renderBenchmark/java")
    if (gpsMockTest) {
        sourceSets.getByName("debug").manifest.srcFile("src/gpsMockTest/AndroidManifest.xml")
    }
    sourceSets.getByName("benchmark") {
        java.srcDirs("src/renderBenchmark/java", "src/release/java")
        manifest.srcFile("src/debug/AndroidManifest.xml")
    }

    compileOptions {
        // java.time is used by traffic/protected-time stores; minSdk 24 needs desugaring.
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions { unitTests { isIncludeAndroidResources = true } }
    buildFeatures {
        compose = true
        buildConfig = true
    }

    // One APK per ABI (no universal APK): Blackdey-<version>-armeabi-v7a.apk and -arm64-v8a.apk.
    // The split list also limits the CMake build to these two ABIs.
    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a")
            isUniversalApk = true
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }


    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/versions/**/OSGI-INF/MANIFEST.MF"
        }
    }
}

/** Per-ABI version codes so each split updates over the previous build: base*10 + 1 (v7a) / + 2 (v8a). */
val abiVersionSuffix = mapOf("armeabi-v7a" to 1, "arm64-v8a" to 2, "universal" to 3)

android.applicationVariants.configureEach {
    val version = versionName
    val baseCode = versionCode
    outputs.configureEach {
        val apkOutput = this as com.android.build.gradle.internal.api.ApkVariantOutputImpl
        val abi = apkOutput.getFilter("ABI") ?: "universal"
        apkOutput.versionCodeOverride = baseCode * 10 + (abiVersionSuffix[abi] ?: 0)
        if (gpsMockTest && buildType.name == "debug") {
            apkOutput.outputFileName = "Blackdey-${version}-gps-mock-test-${abi}.apk"
        } else if (buildType.name == "release") {
            apkOutput.outputFileName = "Blackdey-${version}-${abi}.apk"
        }
    }
}

// ---------------------------------------------------------------------------
// Forced-update gate manifest. The app fetches this from the MAIN public repo
// (raw.githubusercontent.com/luciferee6ih/blackdey/main/version.json) on launch;
// a build whose BASE_VERSION_CODE < minVersionCode is hard-blocked. Generated
// here from the gradle version fields so it never drifts. Owner commits the file
// to the repo's main branch. See UpdateGate.kt and docs/hardening.md.
val generateVersionJson = tasks.register("generateVersionJson") {
    val base = android.defaultConfig.versionCode ?: 0
    val name = android.defaultConfig.versionName
    val outFile = layout.buildDirectory.file("outputs/version.json")
    outputs.file(outFile)
    doLast {
        val json = """
            {
              "minVersionCode": $base,
              "latestVersionCode": $base,
              "latestVersionName": "$name",
              "url": "https://github.com/luciferee6ih/blackdey/releases/latest"
            }
        """.trimIndent() + "\n"
        val f = outFile.get().asFile
        f.parentFile.mkdirs()
        f.writeText(json)
        println("Wrote forced-update manifest -> ${f.absolutePath}")
    }
}
tasks.matching { it.name == "assembleRelease" || it.name == "assembleDebug" }
    .configureEach { finalizedBy(generateVersionJson) }

tasks.register("copyTvApkNextToDebug") {
    dependsOn("assembleTv")
    doLast {
        copy {
            from(layout.buildDirectory.dir("outputs/apk/tv")) {
                include("*armeabi-v7a*.apk")
                rename { "app-tv-armeabi-v7a.apk" }
            }
            into(layout.buildDirectory.dir("outputs/apk/debug"))
        }
    }
}

val generatedPowAars = layout.buildDirectory.dir("generated/pow-aars")

val isolatePsiphonAar = tasks.register<Exec>("isolatePsiphonAar") {
    val out = generatedPowAars.map { it.file("psiphontunnel-isolated.aar") }
    inputs.file(file("libs/psiphontunnel-2.0.39.aar"))
    inputs.file(rootProject.file("scripts/isolate_psiphon_aar.py"))
    inputs.dir(rootProject.file("scripts/psiphon_patch/classes"))
    outputs.file(out)
    commandLine("python", rootProject.file("scripts/isolate_psiphon_aar.py").absolutePath)
    environment("POW_PSIPHON_SRC", file("libs/psiphontunnel-2.0.39.aar").absolutePath)
    environment("POW_PSIPHON_DST", out.get().asFile.absolutePath)
}

val patchV2raySeqAar = tasks.register<Exec>("patchV2raySeqAar") {
    val out = generatedPowAars.map { it.file("libv2ray-seqpatched.aar") }
    inputs.file(file("libs/libv2ray-native-tun.aar"))
    inputs.file(rootProject.file("scripts/patch_v2ray_seq.py"))
    outputs.file(out)
    commandLine("python", rootProject.file("scripts/patch_v2ray_seq.py").absolutePath)
    environment("POW_V2RAY_SRC", file("libs/libv2ray-native-tun.aar").absolutePath)
    environment("POW_V2RAY_DST", out.get().asFile.absolutePath)
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")

    implementation(isolatePsiphonAar.map { it.outputs.files })
    implementation(patchV2raySeqAar.map { it.outputs.files })
    implementation("com.facebook.fresco:fresco:3.6.0")
    implementation("com.facebook.fresco:animated-webp:3.6.0")
    implementation("com.facebook.fresco:webpsupport:3.6.0")

    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    // ProxyController: the Mozilla sign-in WebView through the loopback split-ClientHello relay.
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.78.1")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.3")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    // Local screenshot runs on aarch64 Linux pass -ProbolectricVersion=4.18.1 (its native
    // graphics runtime has a linux/aarch64 build); CI keeps 4.14.1 and its seeded android-all jar.
    testImplementation("org.robolectric:robolectric:" + (providers.gradleProperty("robolectricVersion").orNull ?: "4.14.1"))
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.40.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.40.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}

val nativeCoreAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64")
val coreLibraries = mapOf("Pow" to "libaether.so", "Direct" to "libDirect.so")
val nativeNoticeAssets = layout.buildDirectory.dir("generated/nativeCoreNotices/assets")
val copyNativeCoreNotices = tasks.register<Sync>("copyNativeCoreNotices") {
    from(rootProject.file("THIRD_PARTY_NOTICES.md"))
    from(rootProject.file("NOTICE.md"))
    from(rootProject.file("core/direct/LICENSE")) { rename { "AGPL-3.0.txt" } }
    from(rootProject.file("core/aether/TRADEMARK.md")) { rename { "AETHER-TRADEMARK.md" } }
    into(nativeNoticeAssets.map { it.dir("licenses") })
}
android.sourceSets.getByName("main").assets.srcDir(nativeNoticeAssets)
tasks.named("preBuild").configure { dependsOn(copyNativeCoreNotices) }

for ((core, library) in coreLibraries) {
    for (abi in nativeCoreAbis) {
        val output = file("src/main/jniLibs/$abi/$library")
        if (output.isFile) continue
        val suffix = abi.split('-').joinToString("") { it.replaceFirstChar(Char::uppercase) }
        val task = tasks.register<Exec>("buildUac${core}Core$suffix") {
            group = "build"
            description = "Build the $core native core for $abi"
            val windows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
            val script = rootProject.file(if (windows) "core/build-android.ps1" else "core/build-android.sh")
            val command = if (windows) {
                listOf("powershell.exe", "-ExecutionPolicy", "Bypass", "-File", script.absolutePath)
            } else {
                listOf("bash", script.absolutePath)
            }
            commandLine(command + listOf("-Abi", abi, "-Core", core))
            environment("ANDROID_HOME", android.sdkDirectory.absolutePath)
            inputs.dir(rootProject.file("core/aether/src"))
            inputs.files(rootProject.file("core/aether/Cargo.toml"), rootProject.file("core/aether/Cargo.lock"), script)
            if (core == "Direct") {
                inputs.dir(rootProject.file("core/direct/src"))
                inputs.files(rootProject.file("core/direct/Cargo.toml"), rootProject.file("core/direct/Cargo.lock"))
            }
            outputs.file(output)
        }
        tasks.named("preBuild").configure { dependsOn(task) }
    }
}

tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    doLast {
        for ((core, library) in coreLibraries) {
            for (abi in nativeCoreAbis) {
                val binary = file("src/main/jniLibs/$abi/$library")
                val contents = if (binary.isFile) binary.readText(Charsets.ISO_8859_1) else ""
                val correctCore = if (core == "Direct") {
                    contents.contains("direct_start") && contents.contains("Direct IP sweep ") && !contents.contains("aether_start_json")
                } else {
                    contents.contains("aether_start_json") && !contents.contains("Direct IP sweep ")
                }
                check(correctCore) {
                    "Rebuild $library for $abi with core/build-android.ps1 -Abi $abi -Core $core."
                }
            }
        }
    }
}

tasks.withType<Test>().configureEach {
    // Shell screenshots (Robolectric). NATIVE graphics needs x86_64 (CI); elsewhere composition
    // still runs in LEGACY mode, which catches crashes but renders nothing useful.
    val arm = System.getProperty("os.arch").orEmpty().contains("aarch64")
    val armNative = providers.gradleProperty("robolectricVersion").isPresent
    systemProperty("robolectric.graphicsMode", if (arm && !armNative) "LEGACY" else "NATIVE")
    // Without the Roborazzi Gradle plugin, captureRoboImage only writes PNGs in record mode.
    systemProperty("roborazzi.test.record", "true")
    providers.gradleProperty("shotsDir").orNull?.let { systemProperty("simorgh.shots.dir", it) }
    // CI seeds the android-all jar into ~/.m2 (with curl retries), so Robolectric finds it locally.
    testLogging {
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
    maxHeapSize = "2g"
}
