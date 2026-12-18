plugins {
    alias(libs.plugins.kotlinMultiplatform)
}

// Stand-ins for what shared code expects from the platform and a browser does not have.
kotlin {
    wasmJs { browser() }

    sourceSets {
        named("wasmJsMain") {
            dependencies {
                implementation(libs.coroutines)
                implementation("com.squareup.okio:okio:3.16.2")
            }
        }
    }
}
