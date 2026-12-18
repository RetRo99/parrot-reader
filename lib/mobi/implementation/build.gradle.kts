plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
}

version = "1.0"

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())

    androidLibrary {
        namespace = "com.retro99.mobi.implementation"
        compileSdk = libs.versions.compileSdk.get().toInt()
        minSdk = libs.versions.minSdk.get().toInt()

        withHostTest {}
    }

    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(libs.coroutines)
            implementation(libs.ksoup)
            api(projects.lib.mobi.api)
        }

        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.coroutines.test)
        }

        named("androidHostTest") {
            dependencies {
                implementation(libs.kotlin.testJunit)
            }
        }
    }
}

// HostileFilesTest builds 60 MiB arrays on purpose and says it runs on 512 MiB. G1 cannot always find room for
// such humongous arrays in a fragmented heap while the Mac is busy (QA-BUG-0466: out of heap under load); the
// serial collector compacts. 512m was too tight even so: the test file full of pictures (30 x 4 MiB in, 120 MiB+ epub out, copied once more by finish) fails at 400m
// and sat just under 512m, so a full run with leftovers from other tests ran out (QA-BUG-0489, 0554). 768m is a mitigation whose margin is not shown (live data after full GC peaked near 252m); the guards under test are by size, not by heap.
tasks.withType<Test>().configureEach {
    maxHeapSize = "768m"
    jvmArgs("-XX:+UseSerialGC")
}
