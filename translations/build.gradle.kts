plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.composeMultiplatform)
}

version = "1.0"

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())

    androidLibrary {
        namespace = "com.retro99.translations"
        compileSdk = libs.versions.compileSdk.get().toInt()
        minSdk = libs.versions.minSdk.get().toInt()

        androidResources {
            enable = true
        }

        withHostTest {}
    }

    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(compose.components.resources)
            implementation(compose.runtime)
        }

        named("androidHostTest") {
            dependencies {
                implementation(libs.kotlin.testJunit)
            }
        }
    }
}

compose.resources {
    publicResClass = true
    generateResClass = always
    packageOfResClass = "resources.translations"
}

// The generated accessors list one ResourceItem (language, path, offset, size) per string per
// language in code: 90,124 of them, about 5 MB of the web app's main .wasm, which Cloudflare Pages
// refuses over 25 MiB (QA-BUG-NEW-release-1-0-0-3). After the plugin has written them, every
// accessor is rewritten to `translationItems(<index>)` and the offsets and sizes go into
// TranslationTables.kt as a few long texts (TranslationItems.kt reads them back). The same Set of
// ResourceItems comes out at run time, so nothing else changes. A line the rewrite does not
// understand fails the build: a plugin update that changes the generated code must be looked at.
tasks.matching { it.name == "generateResourceAccessorsForCommonMain" }.configureEach {
    doLast {
        // Only this task's own state is used in here: the configuration cache cannot store script references.
        val accessorsDir = outputs.files.singleFile
        val chunk = 2000
        val digits = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        fun digit(value: Long, width: Int): String {
            require(value in 0L until (1L shl (6 * width))) { "$value does not fit in $width base 64 digits: widen TranslationItems.kt" }
            return (width - 1 downTo 0).map { digits[((value shr (6 * it)) and 63).toInt()] }.joinToString("")
        }
        val accessor = Regex("""(\w+Resource)\(("[^"\n]*"(?:, "[^"\n]*")?), setOf\(\n((?:\s*ResourceItem\([^\n]*\),\n)+)\s*\)\)\n""")
        val item = Regex("""\s*ResourceItem\(setOf\((?:LanguageQualifier\("([^"]+)"\), )?\), "\$\{MD\}values(?:-([^/"]+))?/strings\.commonMain\.cvr", (\d+), (\d+)\),\n""")
        val files = accessorsDir.walkTopDown().filter { it.isFile && it.name.endsWith(".commonMain.kt") }.sortedBy { it.name }.toList()
        // language tag ("" is the default language) -> index -> (offset, size)
        val records = sortedMapOf<String, MutableMap<Int, Pair<Long, Long>>>()
        var count = 0
        var moduleDir: String? = null
        for (file in files) {
            var text = file.readText()
            val dir = Regex("""private const val MD: String = "([^"]*)"""").find(text)?.groupValues?.get(1) ?: continue
            check(moduleDir == null || moduleDir == dir) { "resource folders differ: $moduleDir, $dir" }
            moduleDir = dir
            text = accessor.replace(text) { found ->
                val index = count++
                var left = found.groupValues[3]
                while (left.isNotEmpty()) {
                    val line = checkNotNull(item.matchAt(left, 0)) { "${file.name}: unknown resource item: ${left.lineSequence().first()}" }
                    val (tag, folder, offset, size) = line.destructured
                    check(tag == folder) { "${file.name}: language $tag in folder $folder" }
                    check(records.getOrPut(tag) { mutableMapOf() }.put(index, offset.toLong() to size.toLong()) == null) { "${file.name}: $tag twice in one resource" }
                    left = left.substring(line.value.length)
                }
                "${found.groupValues[1]}(${found.groupValues[2]}, translationItems($index))\n"
            }
            check(!text.contains("ResourceItem(")) { "${file.name}: a ResourceItem is left that the rewrite does not know" }
            file.writeText(text.replace("import org.jetbrains.compose.resources.LanguageQualifier\n", "").replace("import org.jetbrains.compose.resources.ResourceItem\n", ""))
        }
        if (moduleDir == null) return@doLast
        val chunks = (count + chunk - 1) / chunk
        fun literal(language: String): String = (0 until chunks).joinToString(", ") { part ->
            val text = (part * chunk until minOf(count, (part + 1) * chunk)).joinToString("") { index ->
                records.getValue(language)[index]?.let { (offset, size) -> digit(offset, 4) + digit(size, 3) } ?: "AAAAAAA"
            }
            "\"$text\""
        }
        accessorsDir.resolve("resources/translations/TranslationTables.kt").writeText(
            buildString {
                appendLine("package resources.translations\n")
                appendLine("internal const val TRANSLATION_MD: String = \"$moduleDir\"")
                appendLine("internal const val TRANSLATION_CHUNK: Int = $chunk")
                appendLine("internal val translationLanguages: Array<String> = arrayOf(${records.keys.joinToString(", ") { "\"$it\"" }})")
                appendLine("internal val translationTables: Array<Array<String>> = arrayOf(")
                records.keys.forEach { appendLine("    arrayOf(${literal(it)}),") }
                appendLine(")")
            },
        )
    }
}

// TranslationItemsTest compares the accessors with the converted .cvr files themselves.
tasks.matching { it.name == "testAndroidHostTest" }.configureEach { dependsOn("prepareComposeResourcesTaskForCommonMain") }
