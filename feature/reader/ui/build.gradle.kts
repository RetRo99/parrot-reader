plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.koinCompilerPlugin)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinxSerialization)
    alias(libs.plugins.roborazzi)
}

version = "1.0"

val onnxRuntimeVersion = "1.29.0"

// "Your own voice" (OWN_VOICE in base): its model archive is unpacked with commons-compress. Like the native library
// (androidApp/build.gradle.kts), it ships only in a build made with -Pparrot.ownVoice=true; without it the code compiles
// against the library but the library is not packaged (the feature is off, so that code never runs).
val ownVoiceNative = providers.gradleProperty("parrot.ownVoice").orNull == "true"

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())

    androidLibrary {
        namespace = "com.retro99.feature.reader.ui"
        compileSdk = libs.versions.compileSdk.get().toInt()
        minSdk = libs.versions.minSdk.get().toInt()

        androidResources {
            enable = true
        }

        optimization {
            consumerKeepRules.file("consumer-rules.pro")
            consumerKeepRules.publish = true
        }

        // Screenshot tests (Roborazzi on Robolectric) need the Android resources.
        withHostTest { isIncludeAndroidResources = true }
    }

    // onnxruntime's C API for Kokoro and Supertonic on iPhone (OnnxSession.ios.kt).
    listOf(iosArm64() to "ios-arm64", iosSimulatorArm64() to "ios-arm64-simulator").forEach { (target, slice) ->
        target.compilations.getByName("main").cinterops.create("onnxruntime") {
            includeDirs(rootProject.file("iosApp/Frameworks/onnxruntime.xcframework/$slice/onnxruntime.framework/Headers"))
        }
        // os_proc_available_memory and task_vm_info for the neural-voice memory guard.
        target.compilations.getByName("main").cinterops.create("iosmemory")
    }

    sourceSets {
        commonMain.dependencies {
            implementation(projects.lib.dictionary)
            implementation(projects.lib.g2p)
            api("com.squareup.okio:okio:3.16.2")
            // Locks for the read-aloud cache on iPhone too; already in the build through kotlinx-coroutines.
            implementation("org.jetbrains.kotlinx:atomicfu:0.23.1")
            // Logs from the shared prepared-audio backup (R13).
            implementation(libs.kermit)
            implementation(libs.ktor.client.core)
            implementation(libs.koin.core)
            api(libs.koin.annotations)
            implementation(libs.koin.compose.viewmodel)
            implementation(libs.coroutines)
            implementation(libs.datetime)
            implementation(libs.serialization)
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(libs.compose.ui.backhandler)
            implementation(libs.androidx.lifecycle.viewmodelCompose)
            implementation(libs.navigation3.ui)
            implementation(libs.navigation3.viewmodel)
            implementation(projects.base)
            implementation(projects.baseUi)
            implementation(projects.translations)
            implementation(projects.feature.reader.domain)
            implementation(projects.lib.user.api)
            implementation(projects.feature.saved.domain)
            implementation(projects.feature.saved.ui)
            implementation(projects.lib.epub.api)
            implementation(projects.lib.epub.implementation)
            implementation(projects.feature.sync.domain)
            implementation(projects.feature.books.domain)
            implementation(projects.feature.books.ui)
            // Read aloud stops for a real Parrot Cloud sign-out (ReadAloudPlaceStore).
            implementation(projects.feature.cloudAccount.domain)
            implementation(projects.feature.statistics.domain)
            implementation(projects.feature.onboarding.domain)
            implementation(projects.lib.analytics.api)
            // The chapter-audio preparation queue's table lives in the profile's database.
            implementation(projects.lib.database.api)
            implementation(projects.lib.preferences.api)
            implementation(projects.lib.preferences.implementation)
            implementation(libs.reorderable)
        }

        androidMain.dependencies {
            // The narrated EPUB the pairing makes is imported as a file.
            implementation(libs.filekit.core)
            implementation("org.jsoup:jsoup:1.23.2")
            implementation(libs.readium.navigator)
            implementation(libs.readium.navigatorMedia)
            implementation(libs.readium.shared)
            implementation(libs.readium.streamer)
            implementation(libs.readium.adapterExoplayer)
            implementation(libs.readium.adapterPdfium)
            implementation(libs.androidPdfViewer)
            implementation(libs.media3.exoplayer)
            implementation(libs.media3.datasource)
            implementation(libs.media3.session)
            implementation(libs.coroutines.guava)
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.core.ktx)
            implementation(libs.androidx.fragment)
            implementation(libs.androidx.lifecycle.process)
            implementation(projects.feature.reader.data)
            implementation(projects.lib.server.api)
            // Prepared audio goes to the user's own Dropbox (Run 3); only Android sends; lib/server-dropbox does have a wasmJs target (the root build adds one to every module), the web just does not send yet.
            implementation(projects.lib.serverDropbox)
            // Prepared-chapter backup reads the cloud account's own switches
            // and attestation; the upload itself goes through books.domain.
            implementation(projects.feature.cloudAccount.domain)
            implementation(projects.lib.user.api)
            implementation("com.microsoft.onnxruntime:onnxruntime-android:$onnxRuntimeVersion")
            // Unpacks the own-voice model's .tar.bz2 (Apache-2.0); packaged only with -Pparrot.ownVoice=true.
            if (ownVoiceNative) implementation("org.apache.commons:commons-compress:1.27.1")
            else compileOnly("org.apache.commons:commons-compress:1.27.1")
        }
        // wasmJsMain follows the default hierarchy: the web asks which profile is active (prepared audio needs a cloud link).
        wasmJsMain.dependencies {
            implementation(projects.lib.user.api)
        }
        iosMain.dependencies {
            // Fetching chapters prepared on Android reads the same cloud account facts (R7b).
            implementation(projects.feature.cloudAccount.domain)
            implementation(projects.lib.user.api)
            // Preparing on iPhone (R16): the queue reads the cached book file and the device id.
            implementation(projects.feature.reader.data)
            implementation(projects.lib.server.api)
        }

        commonTest.dependencies {
            implementation(projects.lib.preferences.testing)

            implementation(projects.lib.analytics.testing)
            implementation(libs.coroutines.test)
            implementation(libs.ktor.client.mock)
            implementation(libs.kotlin.test)
            implementation(libs.xmlutil.serialization)
        }

        named("androidHostTest") {
            dependencies {
                implementation(projects.baseUi.testing)
                // Exercise both reading and listening checkpoints through the real position merge and SQLite.
                implementation(projects.lib.server.implementation)
                implementation(projects.lib.database.implementation)
                implementation(libs.sqldelight.sqlite.driver)
                implementation(libs.kotlin.testJunit)
                implementation(libs.junit)
                implementation(libs.robolectric)
                // HiddenReaderCloseTest builds the real ReaderViewModel (some fifty collaborators) on relaxed mocks.
                implementation(libs.mockk)
                implementation(libs.roborazzi)
                implementation(libs.roborazzi.compose)
                implementation(libs.compose.uiTestJunit4)
                // The desktop build of the same Java API runs the real models in host tests.
                implementation("com.microsoft.onnxruntime:onnxruntime:$onnxRuntimeVersion")
                // OwnVoicePackTest builds and unpacks real archives.
                implementation("org.apache.commons:commons-compress:1.27.1")
            }
        }
    }
}

// Host tests run the desktop onnxruntime; the Android AAR's classes would shadow it without
// its native library.
configurations.matching { it.name.contains("HostTest") && it.name.endsWith("RuntimeClasspath") }.configureEach {
    exclude(group = "com.microsoft.onnxruntime", module = "onnxruntime-android")
}

// Reference images are test inputs, so a changed image re-runs the comparison (not a cache hit).
tasks.withType<Test>().configureEach {
    // mockk (HiddenReaderCloseTest) attaches byte-buddy's agent to the test JVM at run time; that attach timed out in two full parallel runs
    // (2026-11-18, "Unable to open socket file ... doesn't respond"). Loading the agent at JVM start needs no attach.
    // A missing jar fails the run with a message (round 6): the agent is part of the test setup, never skipped silently.
    doFirst {
        val agent = classpath.files.firstOrNull { it.name.startsWith("byte-buddy-agent") }
            ?: throw GradleException("No byte-buddy-agent jar on the test classpath of $path: mockk would attach it at run time and time out in parallel runs")
        jvmArgs("-javaagent:${agent.absolutePath}")
    }
    inputs.dir("src/androidHostTest/screenshots").withPathSensitivity(PathSensitivity.RELATIVE)
    // BundledFontWeightsTest reads the font files and the web reader's declared weights.
    inputs.dir("src/androidMain/assets/reader-fonts/bundled").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(rootProject.file("web/app/src/wasmJsMain/resources/reader-fit.mjs"))
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
