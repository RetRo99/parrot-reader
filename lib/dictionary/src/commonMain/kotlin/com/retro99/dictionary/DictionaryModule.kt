package com.retro99.dictionary

import app.cash.sqldelight.db.SqlDriver
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Configuration
import org.koin.core.annotation.Module

interface DictionaryPlatform {
    val packRoot: String
    fun availableBytes(): Long
    fun open(path: String): SqlDriver
    suspend fun readBundled(): ByteArray = readBundledDictionary()
    /** Whether updates can be checked and downloaded here (a browser page cannot read GitHub's files). */
    val canUpdate: Boolean get() = true
    /**
     * Puts the bundled pack at [path] itself, checked against [size] and [sha256], without its bytes
     * passing through Kotlin (the web's wasm memory never shrinks). False: shared code copies it.
     */
    suspend fun installBundled(path: String, size: Long, sha256: String): Boolean = false
}

@Module
expect class PlatformDictionaryModule

@Module(includes = [PlatformDictionaryModule::class])
@Configuration
@ComponentScan("com.retro99.dictionary")
class DictionaryModule
