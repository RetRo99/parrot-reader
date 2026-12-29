import java.security.MessageDigest

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.koinCompilerPlugin)
}

// Web spike: the browser entry point. It compiles composeApp's shared start-up code (navigation,
// wiring, App) as it is, with a Firebase-free analytics module in place of the real one.
kotlin {
    wasmJs {
        outputModuleName.set("parrot")
        browser {
            commonWebpackConfig { outputFileName = "parrot.js" }
        }
        binaries.executable()
    }

    sourceSets {
        commonMain {
            kotlin.srcDir("../../composeApp/src/commonMain/kotlin")
            // Same list as composeApp's commonMain, analytics swapped.
            dependencies {
                implementation(projects.lib.dictionary)
                implementation(libs.compose.runtime)
                implementation(libs.compose.foundation)
                implementation(libs.compose.material3)
                implementation(libs.compose.ui)
                implementation(libs.compose.components.resources)
                implementation(libs.compose.uiToolingPreview)
                implementation(libs.androidx.lifecycle.viewmodelCompose)
                implementation(libs.androidx.lifecycle.runtimeCompose)
                implementation(libs.koin.core)
                api(libs.koin.annotations)
                implementation(libs.koin.compose)
                implementation(libs.koin.compose.viewmodel)
                implementation(libs.navigation3.ui)
                implementation(libs.navigation3.viewmodel)
                implementation(libs.coil.network.ktor)
                implementation(projects.base)
                implementation(projects.baseUi)
                implementation(projects.lib.network.api)
                implementation(projects.lib.network.implementation)
                implementation(projects.lib.preferences.api)
                implementation(projects.lib.preferences.implementation)
                implementation(projects.lib.analytics.api)
                implementation(project(":web:analytics"))
                implementation(projects.lib.database.api)
                implementation(projects.lib.database.implementation)
                implementation(projects.lib.epub.api)
                implementation(projects.lib.epub.implementation)
                implementation(projects.lib.server.api)
                implementation(projects.lib.server.implementation)
                implementation(projects.lib.serverStoryteller)
                implementation(projects.lib.serverKosync)
                implementation(projects.lib.hardcover)
                implementation(projects.lib.serverOpds)
                implementation(projects.lib.serverWebdav)
                implementation(projects.lib.serverAudiobookshelf)
                implementation(projects.lib.serverLocal)
                implementation(projects.lib.serverParrotCloud)
                implementation(projects.lib.serverDropbox)
                implementation(projects.lib.user.api)
                implementation(projects.lib.user.implementation)
                implementation(projects.lib.cloud.implementation)
                implementation(projects.feature.cloudAccount.domain)
                implementation(projects.feature.cloudAccount.data)
                implementation(projects.feature.cloudAccount.ui)
                implementation(projects.feature.sync.domain)
                implementation(projects.feature.sync.data)
                implementation(projects.feature.catalogue.domain)
                implementation(projects.feature.catalogue.data)
                implementation(projects.feature.catalogue.ui)
                implementation(projects.feature.dropbox.ui)
                implementation(projects.feature.auth.domain)
                implementation(projects.feature.auth.data)
                implementation(projects.feature.login.ui)
                implementation(projects.feature.login.domain)
                implementation(projects.feature.login.data)
                implementation(projects.feature.home.ui)
                implementation(projects.feature.onboarding.ui)
                implementation(projects.feature.onboarding.domain)
                implementation(projects.feature.home.data)
                implementation(projects.feature.books.ui)
                implementation(projects.feature.books.domain)
                implementation(projects.feature.books.data)
                implementation(projects.feature.reader.ui)
                implementation(projects.feature.reader.domain)
                implementation(projects.feature.reader.data)
                implementation(projects.feature.settings.ui)
                implementation(projects.feature.statistics.ui)
                implementation(projects.feature.statistics.domain)
                implementation(projects.feature.statistics.data)
                implementation(projects.feature.saved.domain)
                implementation(projects.feature.saved.data)
                implementation(projects.feature.saved.ui)
            }
        }
        named("wasmJsMain") {
            dependencies {
                // Main.kt loads one string before the first frame (see loadEarlyStrings).
                implementation(projects.translations)
                implementation(npm("sql.js", "1.14.2"))
                implementation(npm("@readium/navigator", "2.12.1"))
                implementation(npm("@readium/shared", "2.8.0"))
                implementation(npm("fflate", "0.8.2"))
                // Cleans a chapter of anything that could run code (book-files.mjs).
                // 3.4.16 (2026-09-23): 3.4.17's three advisories need settings Parrot does not use
                // (docs/web-release-build-plan.txt, item 9). Pin a version at least 14 days old.
                implementation(npm("dompurify", "3.4.16"))
                // PDFs (pdf-glue.mjs), loaded only when one is opened or imported. 6.3.289 (2026-08-29):
                // 6.4.299 was 13 days old when added. Pin a version at least 14 days old.
                implementation(npm("pdfjs-dist", "6.3.289"))
                // The Kokoro voice (voice-pack.mjs), only its WebAssembly build, copied as files into
                // ort-<version>/ below and loaded only when Kokoro speaks. 1.30.0 (2026-09-14). Pin a
                // version at least 14 days old; a new one also changes ORT_DIR in voice-pack.mjs.
                implementation(npm("onnxruntime-web", "1.30.0"))
                // One replaceable, lazily loaded module for the chapter converter's encoder worker.
                implementation(npm("@breezystack/lamejs", "1.2.7"))
                // Main.kt wraps a fetched file the way the file picker does.
                implementation(libs.filekit.core)
                // The kept screen is written as JSON (SessionSavedState.kt).
                implementation(libs.serialization)
            }
        }
    }
}

// The reader's fonts are the files Android ships: seven in the Android app's assets, three inside
// Readium's Android navigator (with the two licence files that travel with them). Resolved from
// the dependency Android already uses; nothing is downloaded from anywhere else.
val readiumAndroidNavigator = libs.readium.navigator.get().let { navigator ->
    configurations.detachedConfiguration(dependencies.create("${navigator.module}:${navigator.version}@aar"))
}

// The release switch: -Pweb.release on the production distribution makes a build that talks only to
// the real Parrot Cloud project (cloud-config.js), has isDebug false (it reads
// globalThis.parrotRelease) and carries no sample books. Without it every build is as before.
val webRelease = providers.gradleProperty("web.release").map { it != "false" }.getOrElse(false)
// The resources are shared with the development build, which must never come out as a release.
gradle.taskGraph.whenReady {
    if (webRelease && allTasks.any { it.path.startsWith(":web:app:wasmJsBrowserDevelopment") }) {
        throw GradleException("-Pweb.release is for the production distribution (wasmJsBrowserDistribution) only")
    }
}

// Function names in error traces. Binaryen, which optimises the production .wasm, drops the compiler's
// name section unless asked (-g); the production distribution does not ask: the section was 6.8 MB of a
// 26.3 MB file (QA-BUG-0398), and web stack traces show function numbers instead of names (owner's
// choice, 2026-11-13). Binaryen's symbol map is kept instead, outside the served folder (release-symbols/,
// next to it). Reading a trace: node web/tools/wasm-symbols.mjs map <symbol map> <trace>.
val releaseSymbols = layout.buildDirectory.dir("wasm-release-symbols")
tasks.withType<org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenExec>().configureEach {
    val symbols = releaseSymbols.get().asFile
    outputs.dir(symbols)
    // After the optimisations, so the indexes are those of the shipped file. --minimize-rec-groups comes
    // last of the passes: Kotlin's own pipeline leaves the types in a few huge recursion groups and any
    // later pass keeps them, and splitting them takes 1.27 MB off the main .wasm (25,060,024 to 23,785,805
    // bytes, QA-BUG-2994; web/tools/wasm-breakdown.mjs, docs/manual-qa-evidence/2026-12-05/web-wasm-size/).
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    perFileBinaryenArguments.putAll(
        inputFiles.elements.map { files ->
            files.associate { it.asFile to listOf("--minimize-rec-groups", "--symbolmap=" + symbols.resolve(it.asFile.nameWithoutExtension + ".symbols.txt").absolutePath) }
        },
    )
}
// The map is named after the served .wasm (its name is a hash of its content, and a trace shows it).
val postHogCliKey = providers.environmentVariable("POSTHOG_CLI_API_KEY")
    .orElse(providers.gradleProperty("parrot.posthogCliApiKey"))
val postHogCliHost = providers.gradleProperty("parrot.posthogCliHost").orElse("https://eu.posthog.com")
val postHogCliProjectId = providers.gradleProperty("parrot.posthogCliProjectId").orElse("314294")
val postHogCliExecutable = providers.gradleProperty("parrot.posthogCliExecutable").orElse("posthog-cli")
tasks.named("wasmJsBrowserDistribution") {
    val symbols = releaseSymbols.get().asFile
    val release = webRelease
    val cliKey = postHogCliKey
    val cliHost = postHogCliHost
    val cliProjectId = postHogCliProjectId
    val cliExecutable = postHogCliExecutable
    doLast {
        val folder = outputs.files.files.first { it.isDirectory }
        val wasm = folder.listFiles { file -> file.name.endsWith(".wasm") }!!.maxBy { it.length() }
        val map = symbols.listFiles { file -> file.name.endsWith(".symbols.txt") }!!.single()
        val target = folder.parentFile.resolve("release-symbols").apply { mkdirs() }
        map.copyTo(target.resolve(wasm.name + ".symbols.txt"), overwrite = true)
        // The scripts' source maps are for developer tools and PostHog error tracking only: in a
        // release they are injected and uploaded when credentials are present, kept beside the
        // symbol map, never served, and dangling sourceMappingURL comments are stripped
        // (docs/web-before-release.txt item 19; web/tools/release-check.mjs checks).
        if (release) {
            val token = cliKey.orNull?.takeIf { it.isNotBlank() }
            if (token == null) {
                logger.warn("PostHog: web source maps were NOT uploaded (no POSTHOG_CLI_API_KEY or parrot.posthogCliApiKey). Release JS traces stay unreadable in PostHog.")
            } else {
                try {
                    val process = ProcessBuilder(cliExecutable.get(), "sourcemap", "process", "--directory", folder.absolutePath)
                        .apply {
                            environment()["POSTHOG_CLI_TOKEN"] = token
                            environment()["POSTHOG_CLI_ENV_ID"] = cliProjectId.get()
                            environment()["POSTHOG_CLI_HOST"] = cliHost.get()
                            redirectErrorStream(true)
                        }
                        .start()
                    val output = process.inputStream.bufferedReader().readText()
                    val exit = process.waitFor()
                    if (exit != 0) {
                        logger.warn("PostHog: web source maps were NOT uploaded (posthog-cli exited with $exit): $output")
                    }
                } catch (error: Exception) {
                    logger.warn("PostHog: web source maps were NOT uploaded (${error.message}). Release JS traces stay unreadable in PostHog.")
                }
            }
            folder.walkTopDown().filter { it.isFile && it.name.endsWith(".map") }.toList().forEach {
                it.copyTo(target.resolve("source-maps/" + it.relativeTo(folder).invariantSeparatorsPath), overwrite = true)
                it.delete()
            }
            val sourceMapComment = Regex("""(?m)^//# sourceMappingURL=.*\.map[ \t]*\r?\n?""")
            folder.walkTopDown().filter { it.isFile && (it.name.endsWith(".js") || it.name.endsWith(".mjs")) }.forEach { script ->
                val text = script.readText()
                val cleaned = sourceMapComment.replace(text, "")
                if (cleaned != text) script.writeText(cleaned)
            }
        }
    }
}

// The app's version, one value for Android and web (gradle.properties); Settings shows it.
val appVersionName = providers.gradleProperty("parrot.versionName").get()
val appVersionCode = providers.gradleProperty("parrot.versionCode").get().toInt()

// sql.js ships a script and a .wasm file; put both next to index.html.
tasks.named<Copy>("wasmJsProcessResources") {
    dependsOn(rootProject.tasks.named("kotlinWasmNpmInstall"))
    // Pages accepts at most 25 MiB per asset. Both halves are verified by the offline manifest.
    val dictionaryPath = "composeResources/com.retro99.dictionary.resources/files/english.sqlite"
    val dictionary = rootProject.file("lib/dictionary/src/commonMain/composeResources/files/english.sqlite")
    exclude(dictionaryPath)
    inputs.file(dictionary)
    val asyncifyWasm = rootProject.layout.buildDirectory.file("wasm/node_modules/onnxruntime-web/dist/ort-wasm-simd-threaded.asyncify.wasm")
    inputs.file(asyncifyWasm)
    doLast {
        val first = destinationDir.resolve(dictionaryPath)
        first.parentFile.mkdirs()
        val bytes = dictionary.readBytes()
        val half = bytes.size / 2
        first.outputStream().use { it.write(bytes, 0, half) }
        first.resolveSibling("english.sqlite.part2").outputStream().use { it.write(bytes, half, bytes.size - half) }
        // voice-worker.mjs joins these two for onnxruntime (env.wasm.wasmBinary); web/tools/launch-check.mjs needs both.
        val asyncify = asyncifyWasm.get().asFile.readBytes()
        val ortDirectory = destinationDir.resolve("ort-1.30.0").also { it.mkdirs() }
        val asyncifyHalf = asyncify.size / 2
        ortDirectory.resolve("ort-wasm-simd-threaded.asyncify.wasm.part1").outputStream().use { it.write(asyncify, 0, asyncifyHalf) }
        ortDirectory.resolve("ort-wasm-simd-threaded.asyncify.wasm.part2").outputStream().use { it.write(asyncify, asyncifyHalf, asyncify.size - asyncifyHalf) }
    }
    inputs.property("webRelease", webRelease)
    inputs.property("appVersion", "$appVersionName ($appVersionCode)")
    // Every build, as web/tools/version-check.mjs reads it back. A local value: the filter must not
    // capture the script (configuration cache).
    val versionLine = "globalThis.parrotVersion = { name: \"$appVersionName\", code: $appVersionCode };"
    filesMatching("cloud-config.js") {
        filter { line -> line.replace("globalThis.parrotVersion = { name: \"unset\", code: 0 };", versionLine) }
    }
    from(rootProject.layout.buildDirectory.dir("wasm/node_modules/sql.js/dist")) {
        include("sql-wasm.js", "sql-wasm.wasm")
    }
    // onnxruntime-web for the Kokoro voice, outside the bundle (voice-pack.mjs imports it from here).
    from(rootProject.layout.buildDirectory.dir("wasm/node_modules/onnxruntime-web/dist")) {
        // The JSPI build (ort.jspi.*) is the WebGPU runtime: the others are over the host's 25 MiB file limit.
        include("ort.wasm.min.mjs", "ort-wasm-simd-threaded.mjs", "ort-wasm-simd-threaded.wasm",
            "ort.jspi.min.mjs", "ort-wasm-simd-threaded.jspi.mjs", "ort-wasm-simd-threaded.jspi.wasm")
        // The asyncify build (WebGPU without JSPI, desktop Safari): its .wasm is 26.8 MB, so it is written in two parts below.
        include("ort.webgpu.min.mjs", "ort-wasm-simd-threaded.asyncify.mjs")
        into("ort-1.30.0")
    }
    from(rootProject.layout.buildDirectory.dir("wasm/node_modules/@breezystack/lamejs")) {
        include("dist/lamejs.js", "LICENSE")
        into("lamejs-1.2.7")
    }
    from(rootProject.files(
        "website/public/fonts/figtree_regular.ttf",
        "website/public/fonts/figtree_bold.ttf",
        "website/public/fonts/fraunces_semibold.ttf",
        "website/public/fonts/OFL-Figtree.txt",
        "website/public/fonts/OFL-Fraunces.txt",
    )) { into("ebook-audiobook-fonts") }
    // The MOBI converter, a module of its own for its Web Worker (mobi-convert.mjs). Not through
    // webpack: the page must not load it, and the worker imports these files by their own names.
    dependsOn(":web:mobi-worker:compileProductionExecutableKotlinWasmJsOptimize")
    from(rootProject.file("web/mobi-worker/build/compileSync/wasmJs/main/productionExecutable/optimized")) {
        include("*.mjs", "*.wasm")
        into("mobi-worker")
    }
    // Spike aid: packed sample books for `?import=sample/<name>.epub` (see Main.kt).
    if (!webRelease) {
        from(
            rootProject.files(
                "iosApp/iosApp/sample-books/PrideAndPrejudice.epub",
                "feature/reader/ui/src/androidMain/assets/reader-preview/sample.epub",
            ),
        ) { into("sample") }
    }
    // Same rule as web/tools/release-check.mjs: the local stack's lines go, the switch turns on.
    if (webRelease) {
        filesMatching("cloud-config.js") {
            filter { line ->
                if (line.contains("// not in a release")) "" else line.replace("const release = false;", "const release = true;")
            }
        }
        doLast {
            val config = destinationDir.resolve("cloud-config.js").readText()
            // No Dropbox key in a release yet (docs/web-dropbox-signin-plan.md): its line must be gone.
            val dropboxKeyLine = config.lines().any { it.trimStart().startsWith("dropboxKey = \"") }
            if (!config.contains("const release = true;") || config.contains("127.0.0.1:54321") || dropboxKeyLine) {
                throw GradleException("cloud-config.js did not come out as a release")
            }
        }
    }
    from(rootProject.files("feature/reader/ui/src/androidMain/assets/reader-fonts/bundled")) { into("reader-fonts") }
    // The Display preview's page: Android's sample chapter, out of its .epub (reader-preview.mjs).
    from({ zipTree(rootProject.file("feature/reader/ui/src/androidMain/assets/reader-preview/sample.epub")) }) {
        include("OEBPS/chapter.xhtml", "OEBPS/style.css")
        eachFile { path = "reader-preview/$name" }
        includeEmptyDirs = false
    }
    from({ zipTree(readiumAndroidNavigator.singleFile) }) {
        include("assets/readium/fonts/OpenDyslexic-Regular.otf", "assets/readium/readium-css/fonts/*")
        eachFile { path = "reader-fonts/$name" }
        includeEmptyDirs = false
    }
}

// The development bundle wraps each module in eval, so only that build's page policy allows it
// (page-policy.js; docs/web-page-policy-plan.txt).
tasks.named<AbstractCopyTask>("wasmJsBrowserDevelopmentExecutableDistribution") {
    filesMatching("page-policy.js") { filter { it.replace("const development = false;", "const development = true;") } }
}

// Offline: the list of the built folder's files (path, size, sha256) that sw.js keeps for use
// with no network, and "build", a hash over all of them (docs/web-offline-plan.txt). Not listed:
// the sample books, onnxruntime-web (ort-*/, 14 MB that only the Kokoro voice uses: kept with its
// pack instead, voice-pack.mjs), the list
// itself, sw.js, the production build's source maps (about 3 MB that only the browser's developer
// tools read) and the host's rule files, which it never serves.
tasks.matching { it.name.startsWith("wasmJsBrowser") && it.name.endsWith("Distribution") }.configureEach {
    doLast {
        val folder = outputs.files.files.first { it.isDirectory }
        fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val files = folder.walkTopDown().filter { it.isFile }
            .map { it.relativeTo(folder).invariantSeparatorsPath to it }
            .filter { (path, _) -> !path.startsWith("sample/") && !path.startsWith("ort-") && path !in setOf("offline-files.json", "sw.js", "_headers", "_redirects") && !path.endsWith(".DS_Store") && !path.endsWith(".map") }
            .sortedBy { it.first }
            .map { (path, file) -> Triple(path, file.length(), sha256(file.readBytes())) }
            .toList()
        val build = sha256(files.joinToString("\n") { "${it.first} ${it.third}" }.toByteArray()).take(16)
        folder.resolve("offline-files.json").writeText(
            groovy.json.JsonOutput.toJson(
                mapOf("build" to build, "files" to files.map { mapOf("path" to it.first, "size" to it.second, "sha256" to it.third) }),
            ),
        )
    }
}

// Same setting, and reason, as composeApp: the compile-time check cannot see definitions found by
// scanning other modules and reports false missing definitions.
koinCompiler {
    compileSafety = false
}
