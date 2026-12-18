plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.koinCompilerPlugin)
}

// PostHog's project token, from the same Gradle property parrot.posthogToken as the apps
// (lib/analytics/implementation/build.gradle.kts). Without it PostHog stays off.
val generatePostHogBuildValues by tasks.registering {
    val token = providers.gradleProperty("parrot.posthogToken").orElse("").map { it.trim() }
    val outputDir = layout.buildDirectory.dir("generated/posthog/kotlin")
    // The app's version, sent as `$app_version` (QA-BUG-2080); PostHogClient.kt needs APP_VERSION here too.
    val appVersion = providers.gradleProperty("parrot.versionName").orElse("").map { it.trim() }
    inputs.property("token", token)
    inputs.property("appVersion", appVersion)
    outputs.dir(outputDir)
    doLast {
        val value = token.get()
        require(Regex("[A-Za-z0-9_-]*").matches(value)) { "parrot.posthogToken is not a PostHog project token" }
        val file = outputDir.get().file("com/retro99/analytics/implementation/PostHogBuildValues.kt").asFile
        file.parentFile.mkdirs()
        require(Regex("[A-Za-z0-9._+-]*").matches(appVersion.get())) { "parrot.versionName is not a version" }
        file.writeText(
            "package com.retro99.analytics.implementation\n\n" +
                "internal const val POSTHOG_PROJECT_TOKEN = \"$value\"\n" +
                "internal const val APP_VERSION = \"${appVersion.get()}\"\n",
        )
    }
}

// The analytics module's shared code minus the two files that need Firebase, which has no browser
// build, plus PostHogKmpSdk (posthog-js underneath). Same package names, so the app's wiring finds
// AnalyticsModule here.
kotlin {
    wasmJs { browser() }

    sourceSets {
        commonMain {
            kotlin.srcDir("../../lib/analytics/implementation/src/commonMain/kotlin")
            kotlin.srcDir("../../lib/analytics/implementation/src/postHogKmp/kotlin")
            kotlin.srcDir(generatePostHogBuildValues)
            kotlin.exclude("**/AnalyticsManager.kt", "**/di/AnalyticsModule.kt")
            dependencies {
                implementation(libs.koin.core)
                api(libs.koin.annotations)
                implementation(projects.lib.analytics.api)
                implementation(projects.lib.preferences.api)
                implementation(libs.kermit)
                implementation(libs.datetime)
                implementation(projects.base)
                implementation(libs.atomicfu)
                implementation(libs.posthog.kmp)
            }
        }
    }
}
