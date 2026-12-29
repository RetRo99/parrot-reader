plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.crashlytics)
    alias(libs.plugins.posthogAndroid)
    alias(libs.plugins.googleServices)
    alias(libs.plugins.baselineprofile)
}

import java.net.URI
import java.security.MessageDigest
import java.util.Properties

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use(::load)
    }
}
val releaseSigningKeys = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
val missingSigningKeys = releaseSigningKeys.filter { key ->
    keystoreProperties.getProperty(key).isNullOrBlank()
}
val releaseStoreFile = keystoreProperties.getProperty("storeFile")?.let(rootProject::file)
val releaseSigningProblem: String? = when {
    !keystorePropertiesFile.exists() -> "keystore.properties is missing at the repo root"
    missingSigningKeys.isNotEmpty() -> "keystore.properties lacks ${missingSigningKeys.joinToString()}"
    releaseStoreFile?.isFile != true -> "keystore file $releaseStoreFile does not exist"
    else -> null
}
val hasReleaseSigning = releaseSigningProblem == null

android {
    namespace = "com.retro99.parrot.android"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.lunariastudios.retro99.parrot"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        // One version for Android and web: gradle.properties.
        versionCode = providers.gradleProperty("parrot.versionCode").get().toInt()
        versionName = providers.gradleProperty("parrot.versionName").get()
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        getByName("debug") {
            // A second debug package beside the installed app for measuring runs: -PqaAppIdSuffix=.synthqa
            (project.findProperty("qaAppIdSuffix") as String?)?.let { applicationIdSuffix = it }
            // Test devices are arm64; the other ABIs' ONNX runtimes inflate debug installs
            // past what wireless adb can push. Release keeps its full ABI set.
            ndk {
                abiFilters += "arm64-v8a"
            }
        }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Never fall back to the debug key; see the release signing gate.
            signingConfig = signingConfigs.findByName("release")
            // Play wants symbols for the dependencies' native libraries (ONNX runtime and others)
            // to decode native crashes; they go inside the AAB as BUNDLE-METADATA.
            ndk {
                debugSymbolLevel = "SYMBOL_TABLE"
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(libs.versions.jdk.get().toInt())
        targetCompatibility = JavaVersion.toVersion(libs.versions.jdk.get().toInt())
        isCoreLibraryDesugaringEnabled = true
    }
    testOptions {
        // The QA fault fixture's tests build Android exception and Context stubs.
        unitTests.isReturnDefaultValues = true
    }
}

// PostHog error tracking reads release stack traces only with the R8 mapping uploaded. The PostHog Android Gradle
// plugin adds uploadPostHogProguardMappingsRelease after every minified build; it runs posthog-cli and needs a
// personal API key (scope: error tracking write), from the environment variable POSTHOG_CLI_API_KEY or the
// Gradle property parrot.posthogCliApiKey (~/.gradle/gradle.properties). Never committed. The upload never fails
// the build: without a key, without posthog-cli on the machine, or when the CLI or the network fails, it logs a
// warning and the build goes on (the release then stays unreadable in PostHog until the next upload).
// parrot.posthogCliExecutable names another CLI (the failing-command check in docs/manual-qa-evidence/2026-11-15/fix-posthog).
// Steps for the owner: docs/fix-posthog-report.txt.
// (In run { }: a lambda in a script's top level holds the whole script, which the configuration cache refuses.)
run {
    val postHogCliKey = providers.environmentVariable("POSTHOG_CLI_API_KEY")
        .orElse(providers.gradleProperty("parrot.posthogCliApiKey"))
        .map { it.trim() }
        .orElse("")
    val hasPostHogCliKey = postHogCliKey.map { it.isNotEmpty() }
    val cliExecutable = providers.gradleProperty("parrot.posthogCliExecutable").orElse("posthog-cli")
    // A missing CLI fails the task before it starts (Exec cannot ignore that), so ask for its version first.
    val cliRuns = cliExecutable.map { executable ->
        try {
            ProcessBuilder(executable, "--version").redirectErrorStream(true).start().also { it.inputStream.readBytes() }.waitFor() == 0
        } catch (_: java.io.IOException) {
            false
        }
    }
    val postHogMappingNotice = tasks.register("postHogMappingNotice") {
        onlyIf { !hasPostHogCliKey.get() || !cliRuns.get() }
        doLast {
            logger.warn(
                "PostHog: the R8 mapping was NOT uploaded (" +
                    (if (!hasPostHogCliKey.get()) "no POSTHOG_CLI_API_KEY or parrot.posthogCliApiKey" else "posthog-cli was not found") +
                    "). Release exceptions in PostHog stay unreadable until it is. See docs/fix-posthog-report.txt.",
            )
        }
    }
    val cliHost = providers.gradleProperty("parrot.posthogCliHost").orElse("https://eu.posthog.com")
    val cliProject = providers.gradleProperty("parrot.posthogCliProjectId").orElse("314294")
    tasks.matching { it.name.startsWith("uploadPostHog") }.configureEach {
        onlyIf { hasPostHogCliKey.get() && cliRuns.get() }
        finalizedBy(postHogMappingNotice)
        if (this is com.posthog.android.PostHogCliExecTask) {
            postHogApiKey.set(postHogCliKey)
            postHogHost.set(cliHost)
            postHogProjectId.set(cliProject)
            postHogExecutable.set(cliExecutable)
            // The CLI ran and failed (network, key, server): warn, do not fail the build.
            isIgnoreExitValue = true
            doLast {
                val exit = (this as org.gradle.api.tasks.Exec).executionResult.orNull?.exitValue
                if (exit != null && exit != 0) {
                    logger.warn("PostHog: the R8 mapping was NOT uploaded (posthog-cli exited with $exit). Release exceptions stay unreadable until it is.")
                }
            }
        }
    }
}

// "Your own voice" (OWN_VOICE in base): sherpa-onnx's JNI library with onnxruntime linked in (v2.0.1, Apache-2.0,
// https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.1), arm64-v8a only, 24 MB uncompressed. It ships only in a build made
// with -Pparrot.ownVoice=true; without that it is neither downloaded nor packaged, and the build refuses to run with
// OWN_VOICE = true. Downloaded once into build/sherpa and checked against this hash; it is not in git. Other ABIs have no own voice (OwnVoiceSupport asks the loader).
val ownVoiceNative = providers.gradleProperty("parrot.ownVoice").orNull == "true"
val sherpaArchiveSha256 = "fe1c9ceffd86770218a1d4bba6b410d6f726b2b8dda6a5488499b05250b53aea"
val sherpaArchiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.1/sherpa-onnx-v2.0.1-android-static-link-onnxruntime.tar.bz2"
val sherpaArchive = layout.buildDirectory.file("sherpa/sherpa-onnx-android-static.tar.bz2")
val fetchSherpaJni = tasks.register("fetchSherpaJni") {
    val archive = sherpaArchive.get().asFile
    val expected = sherpaArchiveSha256
    val address = sherpaArchiveUrl
    outputs.file(archive)
    doLast {
        fun sha(file: java.io.File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        if (!archive.exists() || sha(archive) != expected) {
            archive.parentFile.mkdirs()
            URI(address).toURL().openStream().use { input -> archive.outputStream().use { input.copyTo(it) } }
        }
        check(sha(archive) == expected) { "sherpa-onnx archive does not match its sha256" }
    }
}
val extractSherpaJni = tasks.register<Copy>("extractSherpaJni") {
    dependsOn(fetchSherpaJni)
    from(tarTree(resources.bzip2(sherpaArchive)))
    include("jniLibs/arm64-v8a/libsherpa-onnx-jni.so")
    eachFile { path = path.removePrefix("jniLibs/") }
    includeEmptyDirs = false
    into(layout.buildDirectory.dir("sherpa/jniLibs"))
}
if (ownVoiceNative) {
    android.sourceSets.getByName("main").jniLibs.directories.add(layout.buildDirectory.dir("sherpa/jniLibs").get().asFile.path)
    tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(extractSherpaJni) }
} else {
    val gate = rootProject.file("base/src/commonMain/kotlin/com/retro99/base/ownvoice/OwnVoiceGate.kt")
    tasks.matching { it.name == "preBuild" }.configureEach {
        doFirst {
            check(!Regex("""const val OWN_VOICE\s*=\s*true""").containsMatchIn(gate.readText())) {
                "OWN_VOICE is true but the native library is not packaged: build with -Pparrot.ownVoice=true"
            }
        }
    }
}

// The full host-test command runs `testAndroidHostTest` in every module. This module has build
// types instead, and its release tests prove the debug-only QA fault fixture is not shipped.
// AGP 9 makes unit tests for debug only, so release gets them here.
androidComponents {
    beforeVariants(selector().withBuildType("release")) { variant ->
        variant.hostTests[com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE]?.enable = true
    }
}
// NativeKeepRulesTest reads these files from disk: a change to them must rerun it.
tasks.withType<Test>().configureEach {
    inputs.files("proguard-rules.pro", "src/main/AndroidManifest.xml")
    systemProperty("parrot.ownVoice", ownVoiceNative.toString())
}
tasks.register("testAndroidHostTest") {
    dependsOn("testDebugUnitTest", "testReleaseUnitTest")
}

// Runs inside the release packaging tasks themselves, so `-x` cannot skip it,
// while debug builds, tests and IDE sync keep working without a keystore.
val releasePackagingTasks = setOf(
    "packageRelease",
    "packageReleaseBundle",
    "signReleaseBundle",
    "bundleRelease",
)
tasks.matching { task -> task.name in releasePackagingTasks }.configureEach {
    val problem = releaseSigningProblem
    doFirst {
        if (problem != null) {
            throw GradleException(
                "Release signing is not configured: $problem. Provide storeFile, " +
                    "storePassword, keyAlias and keyPassword in keystore.properties.",
            )
        }
    }
}

// The profile the generator in :baselineprofile writes ships in the release build (and in the AAB for Play);
// regenerate with `ANDROID_SERIAL=<device> ./gradlew :androidApp:generateReleaseBaselineProfile`.
baselineProfile {
    automaticGenerationDuringBuild = false
    saveInSrc = true
    dexLayoutOptimization = true
}

dependencies {
    implementation(libs.androidx.profileinstaller)
    baselineProfile(projects.baselineprofile)
    testImplementation(libs.kotlin.testJunit)
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(platform(libs.firebase.bom))
    implementation(projects.composeApp)
    implementation(projects.base)
    implementation(projects.feature.login.data)
    implementation(projects.feature.home.ui)
    implementation(projects.feature.onboarding.ui)
    implementation(projects.feature.onboarding.domain)
    implementation(projects.feature.reader.ui)
    // MainActivity reads the preparation notification's "Open queue" extra and asks
    // ChapterAudioQueueStatus, which lives here, for the sheet.
    implementation(projects.feature.reader.domain)
    // MainActivity hands a Dropbox sign-in callback to its registry; nothing else runs without an app key.
    implementation(projects.lib.serverDropbox)
    implementation(projects.feature.sync.domain)
    // Open-with and share-into-Parrot (IncomingBook) and the home-screen widget.
    implementation(projects.feature.books.domain)
    implementation(projects.feature.books.data)
    implementation(projects.feature.books.ui)
    implementation(projects.translations)
    implementation(libs.filekit.core)
    implementation(libs.compose.components.resources)
    implementation(projects.baseUi)
    implementation(projects.feature.statistics.domain)
    implementation(projects.lib.preferences.api)
    implementation(projects.lib.analytics.api)
    implementation(libs.coil.compose)
    implementation(libs.compose.material3)
    implementation(libs.compose.uiToolingPreview)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.work.runtime)
    implementation(libs.koin.android)
    implementation(libs.datetime)
    debugImplementation(libs.compose.uiTooling)
    // The synthesis timing probe (src/debug/.../qa/SynthProbeReceiver) builds ONNX sessions with other options; release never links it.
    debugImplementation("com.microsoft.onnxruntime:onnxruntime-android:1.29.0")
    // The QA fault fixture (src/debug/.../qa) wraps these; release never links it.
    debugImplementation(projects.lib.preferences.api)
    debugImplementation(projects.lib.g2p) // QA probe (SynthProbeReceiver) builds Kokoro itself
    debugImplementation(projects.lib.server.api)
    debugImplementation(projects.lib.serverKosync)
    debugImplementation(projects.lib.preferences.implementation)
    debugImplementation(projects.lib.database.implementation)
    // The debug-only Readwise base-URL override (a local mock for checks); release never links it.
    debugImplementation(projects.feature.saved.data)
    debugImplementation(projects.feature.saved.domain)
    debugImplementation(projects.lib.hardcover)
    debugImplementation(projects.lib.analytics.api)
    debugImplementation(libs.sqldelight.runtime)
    // The debug-only Dropbox proof action (src/debug/.../qa); release never links it.
    debugImplementation(libs.ktor.client.core)
    debugImplementation(libs.ktor.client.okhttp)
}
