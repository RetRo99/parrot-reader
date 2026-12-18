package com.retro99.reader.data.di

import com.retro99.analytics.api.Analytics
import com.retro99.cloud.implementation.CloudConfiguration
import com.retro99.cloud.implementation.SupabaseClientProvider
import com.retro99.database.api.recap.SessionRecapDatabase
import com.retro99.database.api.books.BooksDatabase
import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.links.BookLinksDatabase
import com.retro99.reader.data.recap.RecapBookIdentity
import com.retro99.reader.data.recap.RecapCloudSync
import com.retro99.reader.data.recap.CloudRecapEngine
import com.retro99.reader.data.recap.DefaultRecapEngineSelector
import com.retro99.reader.data.recap.RecapAuthTokens
import com.retro99.reader.data.recap.RecapDiagnostics
import com.retro99.reader.data.recap.RecapEndpoint
import com.retro99.reader.data.recap.RecapJobRunner
import com.retro99.reader.data.recap.RecapSessionRecorderImpl
import com.retro99.reader.data.recap.RecapStartupInitializer
import com.retro99.reader.data.recap.RecapTrigger
import com.retro99.reader.data.recap.SessionRecapDataRepository
import com.retro99.reader.data.recap.SupabaseRecapAuthTokens
import com.retro99.reader.domain.recap.RecapEngineSelector
import com.retro99.reader.domain.recap.RecapRepository
import com.retro99.reader.domain.recap.RecapSessionRecorder
import com.retro99.reader.domain.recap.RecapSettings
import com.retro99.user.api.UserRegistry
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.plugins.HttpTimeout
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Configuration
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single

@Module
@Configuration
@ComponentScan("com.retro99.reader.data")
class ReaderDataModule {

    // Session recaps. Plain classes wired here so tests can pass fakes.

    @Single
    internal fun provideRecapAuthTokens(clientProvider: SupabaseClientProvider): RecapAuthTokens =
        SupabaseRecapAuthTokens(clientProvider)

    @Single
    internal fun provideCloudRecapEngine(
        configuration: CloudConfiguration,
        auth: RecapAuthTokens,
        engineFactory: HttpClientEngineFactory<*>,
    ): CloudRecapEngine = CloudRecapEngine(
        endpoint = RecapEndpoint.from(configuration),
        auth = auth,
        // Own client: this call alone needs a ~150 s timeout.
        httpClient = HttpClient(engineFactory) {
            install(HttpTimeout) {
                connectTimeoutMillis = RECAP_CONNECT_TIMEOUT_MS
                requestTimeoutMillis = CloudRecapEngine.REQUEST_TIMEOUT_MS
                socketTimeoutMillis = CloudRecapEngine.REQUEST_TIMEOUT_MS
            }
        },
    )

    /** Own client: answers stream for minutes, and a redirect must never carry the typed-in key to another host. */
    @Single
    internal fun provideAskEngine(engineFactory: HttpClientEngineFactory<*>, network: com.retro99.network.implementation.LocalNetwork): com.retro99.reader.domain.ask.AskEngine =
        com.retro99.reader.data.ask.OpenAiAskEngine(
            HttpClient(engineFactory) {
                followRedirects = false
                install(HttpTimeout) {
                    connectTimeoutMillis = 20_000
                    requestTimeoutMillis = com.retro99.reader.data.ask.OpenAiAskEngine.TOTAL_TIMEOUT_MS
                    socketTimeoutMillis = com.retro99.reader.data.ask.OpenAiAskEngine.SOCKET_TIMEOUT_MS
                }
            },
            // The system lookup, so plain http can be checked on the address a name leads to.
            resolve = network::resolve,
        )

    /** Own client, like Ask's: a redirect must never carry the typed-in key or the book text to another host. */
    @Single
    internal fun provideSpeechEndpointEngine(engineFactory: HttpClientEngineFactory<*>, network: com.retro99.network.implementation.LocalNetwork): com.retro99.reader.domain.tts.endpoint.SpeechEndpointEngine =
        com.retro99.reader.data.tts.HttpSpeechEndpointEngine(
            HttpClient(engineFactory) {
                followRedirects = false
                install(HttpTimeout) {
                    connectTimeoutMillis = 20_000
                    requestTimeoutMillis = com.retro99.reader.data.tts.HttpSpeechEndpointEngine.TOTAL_TIMEOUT_MS
                    socketTimeoutMillis = com.retro99.reader.data.tts.HttpSpeechEndpointEngine.SOCKET_TIMEOUT_MS
                }
            },
            resolve = network::resolve,
            allowsLocalAddress = network::allowsLocalAddress,
        )

    @Single
    internal fun provideRecapEngineSelector(
        settings: RecapSettings,
        auth: RecapAuthTokens,
        cloudEngine: CloudRecapEngine,
    ): RecapEngineSelector = DefaultRecapEngineSelector(settings, auth, cloudEngine)

    @Single
    internal fun provideRecapBookIdentity(library: LibraryBooksDatabase, links: BookLinksDatabase,
        books: BooksDatabase, positions: PositionDatabase) = RecapBookIdentity(library, links, books, positions)

    @Single
    internal fun provideRecapCloudSync(database: SessionRecapDatabase, cloud: CloudRecapEngine,
        auth: RecapAuthTokens, settings: RecapSettings, identity: RecapBookIdentity, userRegistry: UserRegistry) =
        RecapCloudSync(database, cloud, auth, settings, identity, userRegistry::getActiveProfileIdOrDefault)

    @Single
    internal fun provideRecapJobRunner(
        database: SessionRecapDatabase,
        selector: RecapEngineSelector,
        analytics: Analytics,
        userRegistry: UserRegistry,
        auth: RecapAuthTokens,
        identity: RecapBookIdentity,
        sync: RecapCloudSync,
    ): RecapJobRunner = RecapJobRunner(
        database = database,
        selector = selector,
        diagnostics = RecapDiagnostics(analytics),
        activeProfileId = userRegistry::getActiveProfileIdOrDefault,
        accountId = auth::accountId,
        cloudBookId = identity::cloudId,
        cloudSync = sync::sync,
    )

    @Single
    internal fun provideRecapSessionRecorderImpl(
        database: SessionRecapDatabase,
        settings: RecapSettings,
        analytics: Analytics,
        runner: RecapJobRunner,
        auth: RecapAuthTokens,
    ): RecapSessionRecorderImpl = RecapSessionRecorderImpl(
        database = database,
        accountId = auth::accountId,
        settings = settings,
        diagnostics = RecapDiagnostics(analytics),
        onSessionReady = { runner.trigger(RecapTrigger.SESSION_ENDED) },
    )

    @Single
    internal fun provideRecapSessionRecorder(
        impl: RecapSessionRecorderImpl,
    ): RecapSessionRecorder = impl

    @Single
    internal fun provideRecapRepository(
        database: SessionRecapDatabase,
        runner: RecapJobRunner,
        auth: RecapAuthTokens,
        identity: RecapBookIdentity,
    ): RecapRepository = SessionRecapDataRepository(database, runner, auth = auth, identity = identity)

    private companion object {
        const val RECAP_CONNECT_TIMEOUT_MS = 15_000L
    }
}
