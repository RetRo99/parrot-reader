plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.koinCompilerPlugin)
}

version = "1.0"

// PostHog's project token, from the Gradle property parrot.posthogToken (~/.gradle/gradle.properties,
// never committed). Without it PostHog stays off, so forks and local builds send nothing.
val generatePostHogBuildValues by tasks.registering {
    val token = providers.gradleProperty("parrot.posthogToken").orElse("").map { it.trim() }
    val outputDir = layout.buildDirectory.dir("generated/posthog/kotlin")
    // The app's version (gradle.properties), sent as `$app_version` so web and iPhone events carry it (QA-BUG-2080).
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

// PostHog on iPhone (default off): posthog-ios reaches the app only once posthog-kmp's SwiftPM
// linkage package is in iosApp.xcodeproj, so the iPhone code depends on posthog-kmp only with
// -Pparrot.posthogIos=true. Steps in .telemetry/instrument.md ("iPhone").
val postHogIos = providers.gradleProperty("parrot.posthogIos").map { it.trim().toBoolean() }.getOrElse(false)

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())

    androidLibrary {
        namespace = "com.retro99.analytics.implementation"
        compileSdk = libs.versions.compileSdk.get().toInt()
        minSdk = libs.versions.minSdk.get().toInt()

        withHostTest {}
    }

    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain {
            kotlin.srcDir(generatePostHogBuildValues)
        }
        commonMain.dependencies {
            implementation(libs.koin.core)
            api(libs.koin.annotations)
            implementation(projects.lib.analytics.api)
            implementation(projects.lib.preferences.api)
            implementation(libs.kermit)
            implementation(libs.datetime)
            api(libs.gitlive.firebase.kotlin.crashlytics)
            api(libs.gitlive.firebase.kotlin.analytics)
            implementation(projects.base)
            implementation(libs.atomicfu)
        }
        commonTest.dependencies {
            implementation(projects.lib.preferences.testing)
            implementation(projects.lib.analytics.testing)
            implementation(libs.kotlin.test)
        }
        named("androidHostTest") {
            dependencies {
                implementation(libs.kotlin.testJunit)
                // The core SDK itself, to watch what its capture lets through while opted out.
                implementation(libs.posthog.android)
                implementation(libs.okhttp)
                // Spec 10's real events, to prove the sanitizer lets them through.
                implementation(projects.feature.onboarding.domain)
            }
        }
        // PostHogKmpSdk lives in src/postHogKmp, shared by Android, iPhone (when on) and web/analytics.
        androidMain {
            kotlin.srcDir("src/postHogKmp/kotlin")
        }
        androidMain.dependencies {
            // The core SDK under posthog-kmp, to stop the replay and drop its queue on an opt-out (QA-BUG-1180).
            implementation(libs.posthog.android)
            implementation(libs.okhttp) // the replay upload gate is an OkHttp interceptor (QA-BUG-1180 round 6)
            implementation(libs.firebase.crashlytics.android)
            implementation(libs.firebase.analytics.android)
            implementation(libs.firebase.common)
            implementation(libs.installreferrer)
            implementation(libs.huawei.installreferrer)
            implementation(libs.posthog.kmp)
        }
        iosMain {
            if (postHogIos) {
                kotlin.srcDir("src/postHogKmp/kotlin")
                kotlin.srcDir("src/iosPostHogOn/kotlin")
                dependencies { implementation(libs.posthog.kmp) }
            } else {
                kotlin.srcDir("src/iosPostHogOff/kotlin")
            }
        }
    }
}
