plugins {
    alias(libs.plugins.kotlinMultiplatform)
}

// The MOBI converter on its own, for a Web Worker: a book of Gibbon's size freezes a page for
// seconds. Its output goes beside the app's files as mobi-worker/ (web/app/build.gradle.kts), and
// the page starts it with mobi-convert.mjs.
kotlin {
    wasmJs {
        outputModuleName.set("mobi-worker")
        browser()
        binaries.executable()
    }

    sourceSets {
        wasmJsMain.dependencies {
            implementation(projects.lib.mobi.implementation)
        }
    }
}
