plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
}
kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())
    androidLibrary {
        namespace = "com.retro99.g2p"
        compileSdk = libs.versions.compileSdk.get().toInt()
        minSdk = libs.versions.minSdk.get().toInt()
        withHostTest {}
    }
    iosArm64()
    iosSimulatorArm64()
    sourceSets {
        commonMain.dependencies { api("com.squareup.okio:okio:3.16.2"); implementation(projects.base) }
        commonTest.dependencies { implementation(libs.kotlin.test) }
        commonTest { kotlin.srcDir(layout.buildDirectory.dir("generated/g2pTestPaths")) }
        named("androidHostTest") { dependencies { implementation(libs.kotlin.testJunit) } }
    }
}

// The front end's data (pack lexicons, CMUdict, the converted g2p_en model, misaki's extras)
// is fetched once into a shared cache, not committed: tools/g2p/fetch_data.py.
val g2pDataDir = File(System.getProperty("user.home"), ".cache/parrot-g2p/v1")
val fetchG2pData by tasks.registering(Exec::class) {
    val script = rootProject.file("tools/g2p/fetch_data.py")
    val epub = rootProject.file("iosApp/iosApp/sample-books/PrideAndPrejudice.epub")
    commandLine("python3", "-I", script.absolutePath, g2pDataDir.absolutePath, epub.absolutePath)
}
val generateG2pTestPaths by tasks.registering {
    val out = layout.buildDirectory.file("generated/g2pTestPaths/G2pTestPaths.kt")
    val dataDir = g2pDataDir.absolutePath
    val fixtures = layout.projectDirectory.dir("src/commonTest/fixtures").asFile.absolutePath
    inputs.property("dataDir", dataDir)
    inputs.property("fixtures", fixtures)
    outputs.file(out)
    doLast {
        out.get().asFile.writeText(
            "package com.retro99.g2p\n\n" +
                "internal const val G2P_DATA_DIR = \"$dataDir\"\n" +
                "internal const val G2P_FIXTURES_DIR = \"$fixtures\"\n",
        )
    }
}
tasks.matching { it.name.startsWith("compile") && it.name.contains("Test") }
    .configureEach { dependsOn(generateG2pTestPaths) }
tasks.matching { it.name == "testAndroidHostTest" || it.name == "iosSimulatorArm64Test" }
    .configureEach { dependsOn(fetchG2pData) }
