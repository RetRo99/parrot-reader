plugins {
    // this is necessary to avoid the plugins to be loaded multiple times
    // in each subproject's classloader
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.androidKotlinMultiplatformLibrary) apply false
    alias(libs.plugins.androidTest) apply false
    alias(libs.plugins.baselineprofile) apply false
    alias(libs.plugins.composeHotReload) apply false
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.composeCompiler) apply false
    alias(libs.plugins.kotlinMultiplatform) apply false
    alias(libs.plugins.koinCompilerPlugin) apply false
    alias(libs.plugins.crashlytics) apply false
    alias(libs.plugins.posthogAndroid) apply false
    alias(libs.plugins.googleServices) apply false
    alias(libs.plugins.roborazzi) apply false
}

// src/nonAndroidMain in any multiplatform module holds what iPhone and web share (iPhone only
// without -Pweb), so neither keeps its own copy.
subprojects {
    pluginManager.withPlugin("org.jetbrains.kotlin.multiplatform") {
        extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension> {
            applyHierarchyTemplate(org.jetbrains.kotlin.gradle.plugin.KotlinHierarchyTemplate.default) {
                common { group("nonAndroid") { group("ios"); withWasmJs() } }
            }
        }
    }
}

// Compose 1.13.0-alpha02 fixes the iOS accessibility disposal crash (CMP-10615).
// Remove this override when the shared Compose version includes the fix.
// https://github.com/JetBrains/compose-multiplatform-core/pull/3385
val nativeArchitecture = org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget.konanTargetAttribute
val iosArchitectures = setOf("ios_arm64", "ios_simulator_arm64")
// Keep iOS consumers aligned because Foundation alpha01 still calls a text input API removed from UI alpha02.
val iosComposeModules = setOf(
    "org.jetbrains.compose.components:components-resources",
    "org.jetbrains.compose.foundation:foundation",
    "org.jetbrains.compose.ui:ui",
)
subprojects {
    configurations.configureEach {
        val targetAttributes = attributes
        resolutionStrategy.eachDependency {
            if ("${requested.group}:${requested.name}" in iosComposeModules &&
                targetAttributes.getAttribute(nativeArchitecture) in iosArchitectures
            ) {
                useVersion("1.13.0-alpha02")
                because("CMP-10615 iOS accessibility fix with matched Compose libraries")
            }
        }
    }
}

// Compose's ui-uikit swiftUtils klib links -lswiftCompatibility51 with a search path into
// JetBrains' /Applications/Xcode_26.4.app, which this Mac lacks, so iPhone test binaries failed
// to link. Point them at this Mac's own Xcode toolchain, found when the build is configured.
val xcodeDeveloperDir: String? = if (org.gradle.internal.os.OperatingSystem.current().isMacOsX) {
    providers.exec { commandLine("xcode-select", "-p"); isIgnoreExitValue = true }
        .standardOutput.asText.get().trim().ifEmpty { null }
} else null
// gitlive Firebase klibs link -framework FirebaseCore etc.; only the Xcode/CocoaPods build makes them.
// Use a simulator Products dir (-Pparrot.podProducts=<dir>, else any worktree's build/ios-dd one);
// no dir found means no flags and the Firebase-linking test binaries stay unlinkable.
val podFrameworkDirs: List<String> = run {
    val root: File = rootProject.projectDir
    val candidates: List<File> = generateSequence<File>(root) { it.parentFile }.toList()
        .flatMap { d -> File(d, ".claude/worktrees").listFiles().orEmpty().toList() + d }
        .map { File(it, "build/ios-dd/Build/Products/Debug-iphonesimulator") }
    val products: File? = providers.gradleProperty("parrot.podProducts").orNull?.let { File(it) }
        ?: candidates.firstOrNull { File(it, "FirebaseCore/FirebaseCore.framework").isDirectory }
    // Pods land in <Products>/<Pod>/ (source pods) or <Products>/XCFrameworkIntermediates/<Pod>/<Slice>/ (binary pods).
    val dirs: List<File> = products?.let { p ->
        val level1 = p.listFiles().orEmpty().filter { it.isDirectory }
        val level2 = level1.flatMap { it.listFiles().orEmpty().toList() }.filter { it.isDirectory }
        level1 + level2 + level2.flatMap { it.listFiles().orEmpty().toList() }.filter { it.isDirectory } + p
    }.orEmpty()
    // Skip built app bundles: their Frameworks/ hold embedded dylibs (e.g. an old onnxruntime) with temp install names.
    dirs.filter { d -> !d.path.contains(".app/") && !d.name.endsWith(".app") }
        .filter { d -> d.listFiles().orEmpty().any { it.name.endsWith(".framework") } }.map { it.absolutePath }
}
val podFrameworkNames: List<String> = podFrameworkDirs.flatMap { d ->
    File(d).listFiles().orEmpty().map { it.name }.filter { it.endsWith(".framework") }.map { it.removeSuffix(".framework") }
}.filter { Regex("(Firebase|Google|FBL|nanopb|Promises).*").matches(it) }.distinct()
if (xcodeDeveloperDir != null) {
    subprojects {
        pluginManager.withPlugin("org.jetbrains.kotlin.multiplatform") {
            extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension> {
                targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget>().configureEach {
                    val sdk = if (name.contains("Simulator")) "iphonesimulator" else "iphoneos"
                    binaries.withType<org.jetbrains.kotlin.gradle.plugin.mpp.TestExecutable>().configureEach {
                        linkerOpts("-L$xcodeDeveloperDir/Toolchains/XcodeDefault.xctoolchain/usr/lib/swift/$sdk")
                        if (sdk == "iphonesimulator") {
                            podFrameworkDirs.forEach { linkerOpts("-F$it", "-rpath", it) }
                            // Firebase pods the Kotlin klibs do not name, needed by the static Analytics binaries.
                            podFrameworkNames.forEach { linkerOpts("-framework", it) }
                            if (podFrameworkNames.isNotEmpty()) linkerOpts("-lsqlite3", "-lz", "-framework", "StoreKit", "-framework", "AdSupport")
                            // onnxruntime (static) for feature/reader/ui's cinterop; the app links it in Xcode.
                            // By full path, so no -F above can swap in another build's onnxruntime.framework.
                            linkerOpts("${rootDir}/iosApp/Frameworks/onnxruntime.xcframework/ios-arm64-simulator/onnxruntime.framework/onnxruntime", "-lc++", "-framework", "CoreML")
                        }
                    }
                }
            }
        }
    }
}

// Web spike: -Pweb adds a browser target to every multiplatform module, so no module's own
// build file changes and Android and iPhone builds never see it.
if (providers.gradleProperty("web").isPresent) {
    // Their shared code needs Firebase, which has no browser build; the web app wires its own.
    val notOnWeb = setOf(":composeApp", ":lib:analytics:implementation")
    val ktorJs = "io.ktor:ktor-client-js:${libs.versions.ktor.get()}"
    val webOnlyDependencies = mapOf(
        // kotlinx-browser: org.w3c.fetch types for the Ktor engine's fetch setting (Parrot Connector).
        ":lib:network:implementation" to listOf(ktorJs, "org.jetbrains.kotlinx:kotlinx-browser:0.5.0"),
        // StorageSettings uses the DOM Storage type for the sealed preferences adapter.
        ":lib:preferences:implementation" to listOf("org.jetbrains.kotlinx:kotlinx-browser:0.5.0"),
        // lib/network's browser engine for the Parrot Cloud clients (PlatformCloudModule.wasmJs.kt).
        ":lib:cloud:implementation" to listOf(ktorJs, ":lib:network:implementation"),
    )
    // Plain Files, computed here: a closure that reaches for a Project cannot be stored by the configuration cache.
    val webpackConfigDir = file("web/test-config/webpack.config.d")
    val karmaConfigDir = file("web/test-config/karma.config.d")
    subprojects {
        val projectPath = path
        if (projectPath in notOnWeb) return@subprojects
        val module = this
        // A Compose module's UI test dependency makes the Compose plugin ask for a bundled Skiko (CMP-4906, QA-BUG-0226).
        module.pluginManager.withPlugin("org.jetbrains.compose") {
            module.pluginManager.withPlugin("org.jetbrains.kotlin.multiplatform") {
                module.extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension> { wasmJs { binaries.executable() } }
            }
        }
        pluginManager.withPlugin("org.jetbrains.kotlin.multiplatform") {
            extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension> {
                if (projectPath in setOf(":web:app", ":web:mobi-worker")) {
                    wasmJs { browser() }
                } else wasmJs {
                    browser {
                        // One webpack and karma setup for every module's web tests (skiko stub, inflate glue, mocha timeout).
                        // Not the two bundles that ship: their webpack config must stay as it is.
                        commonWebpackConfig { configDirectory = webpackConfigDir }
                        testTask { useKarma { useChromeHeadless(); useConfigDirectory(karmaConfigDir) } }
                    }
                }
                // The inflate glue (karma.config.d/parrot-inflate.js) uses the same fflate as the web app.
                sourceSets.named("wasmJsTest") { dependencies { implementation(npm("fflate", "0.8.2")) } }
                sourceSets.named("wasmJsMain") {
                    dependencies {
                        if (projectPath != ":web:shims") implementation(project(":web:shims"))
                        webOnlyDependencies[projectPath].orEmpty().forEach { implementation(if (it.startsWith(":")) project(it) else it) }
                    }
                }
            }
        }
    }
}
