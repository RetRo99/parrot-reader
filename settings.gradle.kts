rootProject.name = "Parrot"
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

pluginManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        // PDFium for Readium's PDF reader (Android); only this group may come from JitPack.
        exclusiveContent {
            forRepository { maven("https://jitpack.io") }
            filter { includeGroup("com.github.marain87") }
        }
        // Huawei's install referrer (AppGallery installs); only this group may come from Huawei's own repository.
        exclusiveContent {
            forRepository { maven("https://developer.huawei.com/repo/") }
            filter { includeGroup("com.huawei.hms") }
        }
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

include(":androidApp")
include(":baselineprofile")
include(":composeApp")
include(":base")
include(":base-ui")
include(":base-ui:testing")
include(":translations")
include(":lib:network:api")
include(":lib:packs")
include(":lib:dictionary")
include(":lib:g2p")
include(":lib:network:implementation")
include(":feature:login:data")
include(":feature:login:domain")
include(":feature:login:ui")
include(":feature:home:data")
include(":feature:home:domain")
include(":feature:home:ui")
include(":lib:preferences:api")
include(":lib:preferences:implementation")
include(":lib:preferences:testing")
include(":lib:epub:api")
include(":lib:epub:implementation")
include(":lib:mobi:api")
include(":lib:mobi:implementation")
include(":lib:analytics:api")
include(":lib:analytics:implementation")
include(":lib:analytics:testing")
include(":lib:database:api")
include(":lib:database:implementation")
include(":feature:auth:domain")
include(":feature:auth:data")
include(":feature:books:data")
include(":feature:books:domain")
include(":feature:books:ui")
include(":feature:reader:data")
include(":feature:reader:domain")
include(":feature:reader:ui")
include(":feature:settings:ui")
include(":feature:statistics:data")
include(":feature:statistics:domain")
include(":feature:statistics:ui")
include(":feature:onboarding:domain")
include(":feature:onboarding:ui")
include(":feature:saved:domain")
include(":feature:saved:data")
include(":feature:saved:ui")
include(":lib:server:api")
include(":lib:server:implementation")
include(":lib:opds:api")
include(":lib:opds:implementation")
include(":lib:server-opds")
include(":lib:server-webdav")
include(":lib:server-storyteller")
include(":lib:server-kosync")
include(":lib:hardcover")
include(":lib:server-audiobookshelf")
include(":lib:server-local")
include(":lib:server-parrot-cloud")
include(":lib:server-dropbox")
include(":lib:user:api")
include(":lib:user:implementation")
include(":lib:cloud:implementation")
include(":feature:cloud-account:domain")
include(":feature:cloud-account:data")
include(":feature:cloud-account:ui")
include(":feature:sync:domain")
include(":feature:sync:data")
include(":feature:catalogue:domain")
include(":feature:catalogue:data")
include(":feature:catalogue:ui")
include(":feature:dropbox:ui")

// Web spike: browser-only modules, present only with -Pweb.
if (providers.gradleProperty("web").isPresent) {
    include(":web:shims")
    include(":web:analytics")
    include(":web:app")
    include(":web:mobi-worker")
}
