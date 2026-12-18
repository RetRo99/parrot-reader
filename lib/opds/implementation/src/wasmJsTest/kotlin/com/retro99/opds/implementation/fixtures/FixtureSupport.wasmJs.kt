package com.retro99.opds.implementation.fixtures

// The browser test page has no resource files: read the embedded registry, as the iPhone tests do.
internal actual fun readFixture(name: String): ByteArray {
    val fixture = EmbeddedFixtures.sources[name.removePrefix("/")]
        ?: throw AssertionError("no embedded fixture source for '$name' (EmbeddedFixtures is stale?)")
    return fixture.trimMargin("'").encodeToByteArray()
}

internal actual val platformTag: String get() = "wasm-js"
