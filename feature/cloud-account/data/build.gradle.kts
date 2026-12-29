plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.koinCompilerPlugin)
    alias(libs.plugins.kotlinxSerialization)
}

version = "1.0"

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())

    androidLibrary {
        namespace = "com.retro99.cloudaccount.data"
        compileSdk = libs.versions.compileSdk.get().toInt()
        minSdk = libs.versions.minSdk.get().toInt()
        withHostTest {}
    }

    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(libs.koin.core)
            implementation(libs.kermit)
            api(libs.koin.annotations)
            implementation(libs.coroutines)
            implementation(libs.serialization)
            implementation(libs.supabase.auth)
            implementation(libs.supabase.functions)
            implementation(libs.supabase.postgrest)
            implementation(projects.base)
            implementation(projects.feature.cloudAccount.domain)
            implementation(projects.feature.books.domain)
            implementation(projects.lib.cloud.implementation)
            implementation(projects.lib.preferences.api)
            implementation(projects.lib.user.api)
            implementation(projects.lib.database.api)
        }

        commonTest.dependencies {

            implementation(projects.lib.preferences.testing)
            implementation(libs.kotlin.test)
            implementation(libs.coroutines.test)
            implementation(libs.ktor.client.mock)
        }

        named("androidHostTest") {
            dependencies {
                // ArchTaskExecutor, to give LifecycleRegistry a main thread on the host (see SessionEndClearsRedirectsTest)
                implementation("androidx.arch.core:core-runtime:2.2.0")
            }
        }
    }
}
