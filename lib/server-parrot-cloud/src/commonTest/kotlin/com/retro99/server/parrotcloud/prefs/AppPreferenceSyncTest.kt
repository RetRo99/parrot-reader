package com.retro99.server.parrotcloud.prefs

import com.retro99.base.book.BookFingerprintId
import com.retro99.cloudaccount.domain.CloudProfileLinkRepository
import com.retro99.cloudaccount.domain.model.CloudProfileLink
import com.retro99.cloudaccount.domain.model.UploadAttestationRecord
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.database.api.reader.ReaderSettingsDatabase
import com.retro99.database.api.reader.ReaderSettingsEntity
import com.retro99.database.api.reader.ReaderSettingsMutation
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.SettingsWriteException
import com.retro99.preferences.api.putStringsOrRestore
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.server.api.AddressSalt
import com.retro99.server.api.SyncedDefinitionSnapshot
import com.retro99.server.api.SyncedDefinitions
import com.retro99.server.parrotcloud.ParrotCloudReaderSettingsSync
import com.retro99.sync.domain.SyncMutationResponse
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.measureTime

class AppPreferenceSyncTest {
    private val prefs = InMemoryPreferences()
    private val registry = Registry()
    private val links = Links(registry, mutableMapOf("default" to "cloud-user"))
    private val books = Books()
    private val database = Rows(registry)
    private val outbox = Outbox(registry).also { database.outbox = it }
    private val defs = Defs()
    private val readerSync = ParrotCloudReaderSettingsSync(database, outbox)
    private val sync = AppPreferenceSync(prefs, registry, links, books, database, readerSync, listOf(defs), NoSession, { it in books.dropboxTwins || it in books.namedTwins })

    init {
        AddressSalt.store(prefs, "cloud-user", ByteArray(16) { it.toByte() })
            }

    private fun named(name: String) = PreferencesKey.Named(name)

    /** The pulled change a `pref_` row is, as the change feed delivers it. */
    private fun pulled(name: String, value: String?): JsonObject = JsonObject(
        mapOf(
            "setting_key" to JsonPrimitive(AppPreferenceSyncPolicy.rowKey(name)),
            "value" to JsonPrimitive(name + AppPreferenceSyncPolicy.ROW_SEP + if (value == null) "U" else "V$value"),
        ),
    )

    private fun queuedNames() = outbox.entries.mapNotNull { AppPreferenceSyncPolicy.decodeRow(it.payload) }

    private suspend fun acceptedFor(user: String, row: String) =
        readerSync.onAccepted(
            SyncOutboxEntry("m-$row", user, SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS, row, SyncOutboxEntry.OPERATION_UPSERT, "p-$row", null, "2026-12-13T00:00:00Z", 0, null, null),
            SyncMutationResponse("m-$row", "accepted", null, null, null),
        )

    @Test
    fun signingOutBeforeMarkAcceptedLeavesNoAcceptedAnswerOfThatProfile() = runTest {
        sync.restoreProfile()
        acceptedFor("cloud-user", "row-1")
        links.linked.remove("default") // signed out: the profile has no link
        sync.restoreProfile()
        assertEquals(emptyMap(), readerSync.takeAccepted())
    }

    @Test
    fun aSwitchOfProfileBeforeMarkAcceptedDropsTheLeftProfilesAnswersAndKeepsTheNewOnes() = runTest {
        links.linked["p2"] = "other-user"
        sync.restoreProfile()
        acceptedFor("cloud-user", "row-1")
        registry.active.value = "p2"
        acceptedFor("other-user", "row-2")
        sync.restoreProfile()
        assertEquals(emptyMap(), readerSync.takeAccepted("cloud-user"), "the left profile's answer is gone")
        assertEquals(mapOf("row-2" to "p-row-2"), readerSync.takeAccepted("other-user"), "the new profile's answer stays for its own pass")
    }

    @Test
    fun aChangedAppPreferenceBecomesOneQueuedRowAndAnUnchangedOneNoSecondRow() = runTest {
        prefs.putString(PreferencesKey.ThemeMode, "DARK")
        prefs.putBoolean(PreferencesKey.AudioSkipSilence, true)
        prefs.putLong(PreferencesKey.AudioVolumeBoostDb, 6)

        sync.reconcile("cloud-user")
        assertEquals(
            setOf("ThemeMode" to "DARK", "AudioSkipSilence" to "true", "AudioVolumeBoostDb" to "6"),
            queuedNames().toSet(),
        )
        assertEquals(3, database.rows.size)

        outbox.entries.clear()
        sync.reconcile("cloud-user")
        assertEquals(emptyList(), outbox.entries)

        prefs.putString(PreferencesKey.ThemeMode, "LIGHT")
        sync.reconcile("cloud-user")
        assertEquals(listOf("ThemeMode" to "LIGHT"), queuedNames())
    }

    @Test
    fun aRemovedPreferenceIsSentAsRemovedAndABrandNewOneNeverBecomesARemovedRow() = runTest {
        prefs.putString(PreferencesKey.WebTranslator, "deepl")
        sync.reconcile("cloud-user")
        outbox.entries.clear()

        prefs.remove(PreferencesKey.WebTranslator)
        sync.reconcile("cloud-user")
        assertEquals(listOf("WebTranslator" to null), queuedNames())

        outbox.entries.clear()
        sync.reconcile("cloud-user")
        assertEquals(emptyList(), outbox.entries)
    }

    @Test
    fun deviceOnlyKeysAndSecretsAreNeverQueued() = runTest {
        prefs.putString(PreferencesKey.InstallationDeviceId, "device-1")
        prefs.putString(PreferencesKey.BubblePosition, "1,2")
        prefs.putBoolean(PreferencesKey.ReaderPanelPinned, true)
        prefs.putString(PreferencesKey.ServerCredentials, "{\"secret\":1}")
        prefs.putString(PreferencesKey.AskService, "{\"key\":\"sk-1\"}")
        prefs.putString(PreferencesKey.LastSupertonicVoice, "M1")
        prefs.putBoolean(PreferencesKey.TranslateNoticeAccepted, true)
        prefs.putString(PreferencesKey.FurthestReadPosition("s", "b"), "x")
        prefs.putString(PreferencesKey.OpenReadingSession, "{}")
        prefs.putString(PreferencesKey.ThemeMode, "DARK")

        sync.reconcile("cloud-user")

        assertEquals(listOf("ThemeMode" to "DARK"), queuedNames())
    }

    @Test
    fun aProfilePreferenceSyncsUnderItsPlainNameAndAnotherProfilesIsLeftAlone() = runTest {
        registry.active.value = "p1"
        links.linked["p1"] = "cloud-user"
        prefs.putString(named("user_p1_BookListFilterSort"), "{\"sort\":\"TITLE\"}")
        prefs.putString(named("user_p2_BookListFilterSort"), "{\"sort\":\"AUTHOR\"}")
        prefs.putString(named("user_p1_StarterLibraryOffered"), "true")

        sync.reconcile("cloud-user")

        assertEquals(
            setOf("BookListFilterSort" to "{\"sort\":\"TITLE\"}", "StarterLibraryOffered" to "true"),
            queuedNames().toSet(),
        )
    }

    @Test
    fun aFreshPhoneTakesTheAccountsValuesOnFirstSignIn() = runTest {
        sync.applyRemote(pulled("ThemeMode", "DARK"), 3, "cloud-user")
        sync.applyRemote(pulled("AudioSmartRewind", "true"), 1, "cloud-user")
        sync.applyRemote(pulled("AudioVolumeBoostDb", "3"), 1, "cloud-user")
        sync.applyRemote(pulled("StarterLibraryOffered", "true"), 2, "cloud-user")
        sync.applyRemote(pulled("book:b-1:CastEnabled", "true"), 4, "cloud-user")

        assertEquals("DARK", prefs.getStringOrNull(PreferencesKey.ThemeMode))
        assertTrue(prefs.getBoolean(PreferencesKey.AudioSmartRewind))
        assertEquals(3L, prefs.getLong(PreferencesKey.AudioVolumeBoostDb))
        assertEquals("true", prefs.getStringOrNull(named("user_default_StarterLibraryOffered")))
        assertTrue(prefs.getBoolean(PreferencesKey.CastEnabled("b-1")))
        // Taking the account's values is not a local edit: nothing goes back.
        sync.reconcile("cloud-user")
        assertEquals(emptyList(), outbox.entries)
        assertEquals(3L, database.rows.first { it.key == "pref_ThemeMode" }.remoteRevision)
    }

    @Test
    fun firstSignInRestoresTheWholeSelectionMenuIncludingAnIntentionallyEmptyRow() = runTest {
        sync.applyRemoteBatch(
            listOf(
                pulled("SelectionMenuShortcuts", "[]") to 4L,
                pulled("SelectionMenuOpening", "lookup") to 2L,
                pulled("SelectionMenuPreview", "definition") to 3L,
                pulled("SelectionMenuXRay", "off") to 5L,
            ),
            "cloud-user",
        )
        sync.reconcile("cloud-user")

        assertEquals("off", prefs.getStringOrNull(PreferencesKey.SelectionMenuXRay))
        assertEquals("[]", prefs.getStringOrNull(PreferencesKey.SelectionMenuShortcuts))
        assertEquals("lookup", prefs.getStringOrNull(PreferencesKey.SelectionMenuOpening))
        assertEquals("definition", prefs.getStringOrNull(PreferencesKey.SelectionMenuPreview))
        assertEquals(emptyList(), outbox.entries)
    }

    @Test
    fun individualMenuEditsQueueThroughPreferenceSync() = runTest {
        sync.reconcile("cloud-user")
        val edits = mapOf(
            PreferencesKey.SelectionMenuOpening to "lookup",
            PreferencesKey.SelectionMenuPreview to "translation",
            PreferencesKey.SelectionMenuShortcuts to """["search","copy"]""",
        )
        for ((key, value) in edits) {
            prefs.putStringsOrRestore(mapOf(key to value))
            sync.reconcileAfterChange()
        }
        assertEquals(edits.map { (key, value) -> key.name to value }.toSet(), queuedNames().toSet())
    }

    @Test
    fun aRefusedMenuSaveDoesNotQueueAPartialDraftOrReplaceANewerBuildsShortcutIds() = runTest {
        val original = """["copy","future-action"]"""
        val row = PreferencesKey.SelectionMenuShortcuts
        val preview = PreferencesKey.SelectionMenuPreview
        sync.applyRemote(pulled(row.name, original), 3, "cloud-user")
        sync.reconcile("cloud-user")
        prefs.failWritesTo = preview.name
        assertFailsWith<SettingsWriteException> {
            prefs.putStringsOrRestore(mapOf(row to "[]", preview to "definition"))
        }
        prefs.failWritesTo = null
        sync.reconcileAfterChange()
        assertEquals(original, prefs.getStringOrNull(row))
        assertNull(prefs.getStringOrNull(preview))
        assertEquals(emptyList(), outbox.entries)
    }

    @Test
    fun anOfflineShortcutEditRetriesAgainstTheNewRevisionWhileOtherMenuChoicesMerge() = runTest {
        val key = PreferencesKey.SelectionMenuShortcuts
        val mine = """["translate","copy"]"""
        sync.applyRemote(pulled(key.name, """["highlight"]"""), 1, "cloud-user")
        sync.reconcile("cloud-user")

        prefs.putString(key, mine)
        sync.reconcileAfterChange()
        val edit = outbox.entries.single()
        val remote = pulled(key.name, """["share"]""")
        sync.applyRemoteBatch(
            listOf(
                remote to 2L,
                pulled("SelectionMenuOpening", "note") to 5L,
                pulled("SelectionMenuPreview", "translation") to 7L,
            ),
            "cloud-user",
        )
        ParrotCloudReaderSettingsSync(database, outbox).onConflict(
            edit,
            SyncMutationResponse(
                mutationId = edit.mutationId, status = "conflict", revision = 2,
                payload = remote.toString(), reason = "stale_reader_setting",
            ),
        )

        assertEquals(mine, prefs.getStringOrNull(key))
        assertEquals("note", prefs.getStringOrNull(PreferencesKey.SelectionMenuOpening))
        assertEquals("translation", prefs.getStringOrNull(PreferencesKey.SelectionMenuPreview))
        val retry = outbox.entries.last()
        assertEquals(2L, retry.baseRevision)
        assertEquals(key.name to mine, AppPreferenceSyncPolicy.decodeRow(retry.payload))
        assertEquals(setOf("pref_SelectionMenuShortcuts"), outbox.entries.map { it.entityId }.toSet())
    }

    @Test
    fun aPhoneChoiceAlreadyQueuedBeforeAPullKeepsItsValueOverThePulledOne() = runTest {
        prefs.putString(PreferencesKey.ThemeMode, "DARK")
        prefs.putBoolean(PreferencesKey.OpenLastBookOnLaunch, true)
        sync.reconcile("cloud-user")

        sync.applyRemote(pulled("ThemeMode", "LIGHT"), 7, "cloud-user")
        sync.applyRemote(pulled("ShowContinueReading", "false"), 2, "cloud-user")

        assertEquals("DARK", prefs.getStringOrNull(PreferencesKey.ThemeMode))
        // A key the phone never chose is restored from the account.
        assertFalse(prefs.getBoolean(PreferencesKey.ShowContinueReading, true))
        assertEquals(1, outbox.entries.count { it.entityId == "pref_ThemeMode" })
    }

    @Test
    fun aNewerAccountValueReplacesAnOlderSyncedOneWhenNothingIsQueued() = runTest {
        sync.applyRemote(pulled("ThemeMode", "DARK"), 3, "cloud-user")
        sync.applyRemote(pulled("ThemeMode", "LIGHT"), 5, "cloud-user")
        assertEquals("LIGHT", prefs.getStringOrNull(PreferencesKey.ThemeMode))
        sync.applyRemote(pulled("ThemeMode", "DARK"), 4, "cloud-user")
        assertEquals("LIGHT", prefs.getStringOrNull(PreferencesKey.ThemeMode))
        assertEquals(5L, database.rows.single().remoteRevision)
    }

    @Test
    fun aPhoneEditMadeJustBeforeAPullIsNotOverwrittenByIt() = runTest {
        sync.applyRemote(pulled("ThemeMode", "DARK"), 3, "cloud-user")
        sync.reconcile("cloud-user") // the first pass is done
        prefs.putString(PreferencesKey.ThemeMode, "SEPIA") // the change feed has not run yet

        sync.applyRemote(pulled("ThemeMode", "LIGHT"), 4, "cloud-user")

        assertEquals("SEPIA", prefs.getStringOrNull(PreferencesKey.ThemeMode))
        assertEquals(listOf("ThemeMode" to "SEPIA"), queuedNames())
    }

    @Test
    fun aRemovedValueFromTheAccountRemovesThePreferenceHere() = runTest {
        sync.applyRemote(pulled("WebTranslator", "deepl"), 1, "cloud-user")
        sync.applyRemote(pulled("WebTranslator", null), 2, "cloud-user")
        assertNull(prefs.getStringOrNull(PreferencesKey.WebTranslator))
        sync.reconcile("cloud-user")
        assertEquals(emptyList(), outbox.entries)
    }

    @Test
    fun aRowOfANewerBuildOrWithABadValueIsNeitherAppliedNorSentBackAsRemoved() = runTest {
        sync.applyRemote(pulled("FutureSetting", "1"), 1, "cloud-user")
        sync.applyRemote(pulled("AudioVolumeBoostDb", "loud"), 1, "cloud-user")
        sync.applyRemote(pulled("AudioSkipSilence", "maybe"), 1, "cloud-user")

        // Only the sync's own local record and the account's address salt (seeded in init) are stored.
        assertEquals(setOf(PreferencesKey.AppPreferenceSyncProvenance.name, "AddressSalt"), prefs.keyNames())
        sync.reconcile("cloud-user")
        assertEquals(emptyList(), outbox.entries)
        assertEquals(emptyList(), database.rows)
    }

    @Test
    fun usageDataConsentIsLocalOnlyAPulledRowIsIgnoredAndNothingIsSent() = runTest {
        sync.applyRemote(pulled("UsageDataSharing", "false"), 2, "cloud-user")
        assertNull(prefs.getStringOrNull(PreferencesKey.UsageDataSharing))
        assertFalse(prefs.getBoolean(PreferencesKey.UsageDataSharingAnswered))
        assertEquals(emptyList(), database.rows)

        prefs.putString(PreferencesKey.UsageDataSharing, "false")
        prefs.putBoolean(PreferencesKey.UsageDataSharingAnswered, true)
        sync.reconcile("cloud-user")
        assertEquals(emptyList(), queuedNames())
    }

    @Test
    fun aSwitchToAnotherProfileNeverQueuesAnythingForTheLinkedProfilesRows() = runTest {
        links.linked["p1"] = "account-1"
        links.linked["p2"] = "account-2"
        registry.active.value = "p1"
        prefs.putString(named("user_p1_BookListFilterSort"), "{\"sort\":\"TITLE\"}")
        prefs.putString(PreferencesKey.ThemeMode, "DARK")
        sync.reconcile("account-1")
        outbox.entries.clear()
        val p1Rows = database.rows.toList()

        // p2 holds its own account rows (a different theme) and has none of p1's profile keys.
        registry.active.value = "p2"
        database.rows += ReaderSettingsEntity("pref_ThemeMode", AppPreferenceSyncPolicy.encodeRow("ThemeMode", "LIGHT"), 4L, null)
        prefs.putBoolean(PreferencesKey.AppPreferenceSyncStarted("p2", "account-2"), true)
        sync.restoreProfile()
        sync.reconcileAfterChange()

        // The device-wide theme now shows p2's account value, and nothing was queued for p2 from p1's state.
        assertEquals("LIGHT", prefs.getStringOrNull(PreferencesKey.ThemeMode))
        assertEquals(emptyList(), queuedNames())
        assertEquals(1, database.rows.size)

        // Back on p1: its own rows come back, nothing flows to the account from p2.
        registry.active.value = "p1"
        sync.restoreProfile()
        sync.reconcileAfterChange()
        assertEquals("DARK", prefs.getStringOrNull(PreferencesKey.ThemeMode))
        assertEquals(emptyList(), queuedNames())
        assertEquals(p1Rows, database.rows)
    }

    @Test
    fun aProfileThatIsNotLinkedToTheAccountQueuesAndAppliesNothing() = runTest {
        registry.active.value = "p9" // not in links
        prefs.putString(PreferencesKey.ThemeMode, "DARK")
        prefs.putString(named("user_p9_BookListFilterSort"), "x")
        sync.reconcile("cloud-user")
        sync.reconcileAfterChange()
        sync.applyRemote(pulled("ThemeMode", "LIGHT"), 2, "cloud-user")
        assertEquals(emptyList(), queuedNames())
        assertEquals("DARK", prefs.getStringOrNull(PreferencesKey.ThemeMode))
        assertEquals(emptyList(), database.rows)
    }

    @Test
    fun aValueOverTheByteCapIsNotQueuedAndDoesNotTombstoneTheAccountsRow() = runTest {
        val key = named("PronunciationRules_all")
        prefs.putString(key, """[{"word":"w","sounds":"short"}]""")
        sync.reconcile("cloud-user")
        outbox.entries.clear()

        // 2,700 CJK characters are 8,100 UTF-8 bytes: few characters, over the server's 8,192-byte cap with the rest of the mutation.
        prefs.putString(key, "[{\"word\":\"w\",\"sounds\":\"${"\u6f22".repeat(2700)}\"}]")
        sync.reconcile("cloud-user")
        assertEquals(emptyList(), queuedNames())
        assertEquals(1, database.rows.count { it.deletedAt == null && AppPreferenceSyncPolicy.decodeRow(it.value)?.second != null })

        prefs.putString(key, "[{\"word\":\"w\",\"sounds\":\"${"\uD83D\uDE00".repeat(2000)}\"}]") // emoji: 4 bytes each, 8,000 bytes
        sync.reconcile("cloud-user")
        assertEquals(emptyList(), queuedNames())
    }

    @Test
    fun aPerBookChoiceOfABookThatIsOnlyOnThisPhoneIsNeverQueued() = runTest {
        books.localOnly += "local-only-book" // in the library, but the server never accepted it
        prefs.putBoolean(PreferencesKey.CastEnabled("local-only-book"), true)
        prefs.putString(PreferencesKey.BookLanguageMode("local-only-book"), "bilingual")
        sync.reconcile("cloud-user")
        assertEquals(emptyList(), queuedNames())
    }

    @Test
    fun aFreshPhonesFirstStartDefaultsNeverOverwriteTheAccountsValues() = runTest {
        prefs.putBoolean(PreferencesKey.ShowContinueReading, true) // a default written at first start
        prefs.putString(PreferencesKey.StatisticsRange, "WEEK")
        sync.reconcileAfterChange() // what the initializer backfill does at start: nothing before the first pull
        assertEquals(emptyList(), queuedNames())

        sync.applyRemote(pulled("ShowContinueReading", "false"), 3, "cloud-user")
        sync.applyRemote(pulled("StatisticsRange", "ALL"), 1, "cloud-user") // two pulls, the app may be killed in between
        sync.reconcile("cloud-user") // the pass: its pull caught up, pushing may start
        sync.reconcileAfterChange()

        assertFalse(prefs.getBoolean(PreferencesKey.ShowContinueReading, true))
        assertEquals("ALL", prefs.getStringOrNull(PreferencesKey.StatisticsRange))
        assertEquals(emptyList(), queuedNames())
    }

    @Test
    fun afterTheFirstPullALocalKeyTheAccountLacksIsSent() = runTest {
        prefs.putString(PreferencesKey.ThemeMode, "DARK")
        sync.applyRemote(pulled("WebTranslator", "deepl"), 2, "cloud-user")
        sync.reconcile("cloud-user")
        assertEquals(listOf("ThemeMode" to "DARK"), queuedNames())
        assertEquals("deepl", prefs.getStringOrNull(PreferencesKey.WebTranslator))
    }

    @Test
    fun aPronunciationWordWithSeparatorCharactersRoundTripsToAnotherPhone() = runTest {
        val word = "a\u001db\u001ec\u001fd\\e"
        prefs.putString(named("PronunciationRules_all"), """[{"word":${Json.encodeToString(String.serializer(), word)},"sounds":"x\u001dy\u001ez"}]""")
        sync.reconcile("cloud-user")
        val (name, value) = AppPreferenceSyncPolicy.decodeRow(outbox.entries.single().payload)!!

        val prefs2 = InMemoryPreferences()
        val registry2 = Registry()
        val rows2 = Rows(registry2)
        val outbox2 = Outbox(registry2).also { rows2.outbox = it }
        val phone2 = AppPreferenceSync(prefs2, registry2, Links(registry2, mutableMapOf("default" to "cloud-user")), Books(), rows2, ParrotCloudReaderSettingsSync(rows2, outbox2), emptyList(), NoSession, { false })
        phone2.applyRemote(pulled(name, value), 1, "cloud-user")

        val rules = prefs2.getStringOrNull(named("PronunciationRules_all"))!!
        assertTrue(Json.decodeFromString(ListSerializer(JsonObject.serializer()), rules).single()["word"] == JsonPrimitive(word), rules)
        phone2.reconcile("cloud-user")
        assertEquals(emptyList(), outbox2.entries)
    }

    @Test
    fun pronunciationFixesSyncOneRowPerWordSoTwoPhonesMergeByRule() = runTest {
        prefs.putString(named("PronunciationRules_all"), """[{"word":"Hermione","sounds":"her-MY-oh-nee"}]""")
        sync.reconcile("cloud-user")
        assertEquals(
            listOf("pron:all${AppPreferenceSyncPolicy.SEP}hermione" to "Hermione\u001eher-MY-oh-nee"),
            queuedNames(),
        )

        // Another phone added a word and a rule for one book: both are merged in, the local word stays.
        sync.applyRemote(pulled("pron:all\u001fweasley", "Weasley\u001eWEEZ-lee"), 2, "cloud-user")
        sync.applyRemote(pulled("pron:book:b-1\u001fron", "Ron\u001eRAHN"), 1, "cloud-user")
        val all = prefs.getStringOrNull(named("PronunciationRules_all"))!!
        assertTrue("Hermione" in all && "Weasley" in all)
        assertTrue("Ron" in prefs.getStringOrNull(named("PronunciationRules_book:b-1"))!!)
    }

    @Test
    fun aRemovedPronunciationRuleIsATombstoneThatRemovesOnlyThatWord() = runTest {
        prefs.putString(
            named("PronunciationRules_series:Discworld"),
            """[{"word":"Vimes","sounds":"VYMZ"},{"word":"Rincewind","sounds":"RIN-s-wind"}]""",
        )
        sync.reconcile("cloud-user")
        outbox.entries.clear()
        // This phone removes Vimes: a tombstone goes out, Rincewind is untouched.
        prefs.putString(named("PronunciationRules_series:Discworld"), """[{"word":"Rincewind","sounds":"RIN-s-wind"}]""")
        sync.reconcile("cloud-user")
        assertEquals(listOf("pron:series:Discworld\u001fvimes" to null), queuedNames())

        // The account removes Rincewind: it leaves this phone's list, and the key goes with the last rule.
        sync.applyRemote(pulled("pron:series:Discworld\u001frincewind", null), 9, "cloud-user")
        assertNull(prefs.getStringOrNull(named("PronunciationRules_series:Discworld")))
    }

    @Test
    fun perBookChoicesTravelUnderTheBookUuid() = runTest {
        books.cloud += "book-1" // a Parrot Cloud book: the server has it, its id is the same on every phone
        books.cloud += "comic-1"
        prefs.putBoolean(PreferencesKey.CastEnabled("book-1"), true)
        prefs.putString(PreferencesKey.BookLanguageMode("book-1"), "bilingual")
        prefs.putString(named("user_default_ComicRightToLeft_${PARROT_CLOUD_SERVER_ID}_comic-1"), "true")
        prefs.putString(named("user_default_ComicRightToLeft_some-abs-server_comic-2"), "true")

        sync.reconcile("cloud-user")

        assertEquals(
            setOf(
                "book:book-1:CastEnabled" to "true",
                "book:book-1:LanguageMode" to "bilingual",
                "book:comic-1:ComicRightToLeft" to "true",
            ),
            queuedNames().toSet(),
        )
        sync.applyRemote(pulled("book:book-9:LanguageMode", "sheet"), 1, "cloud-user")
        assertEquals("sheet", prefs.getStringOrNull(PreferencesKey.BookLanguageMode("book-9")))
        sync.applyRemote(pulled("book:comic-9:ComicRightToLeft", "false"), 1, "cloud-user")
        assertEquals("false", prefs.getStringOrNull(named("user_default_ComicRightToLeft_${PARROT_CLOUD_SERVER_ID}_comic-9")))
    }

    @Test
    fun listenTranslatedOfAParrotCloudBookTravelsAsTheLanguageModeOfTheBook() = runTest {
        books.cloud += "book-1"
        prefs.putString(PreferencesKey.BookLanguageMode("book-1"), "listen")
        sync.reconcile("cloud-user")
        assertEquals(setOf("book:book-1:LanguageMode" to "listen"), queuedNames().toSet())
        sync.applyRemote(pulled("book:book-7:LanguageMode", "listen"), 1, "cloud-user")
        assertEquals("listen", prefs.getStringOrNull(PreferencesKey.BookLanguageMode("book-7")))
    }

    @Test
    fun offOfAParrotCloudBookTravelsAsAValueSoItBeatsAPhonesOwnCopyKey() = runTest {
        books.cloud += "book-1"
        prefs.putString(PreferencesKey.BookLanguageMode("book-1"), "off")
        sync.reconcile("cloud-user")
        assertEquals(setOf("book:book-1:LanguageMode" to "off"), queuedNames().toSet())
        sync.applyRemote(pulled("book:book-7:LanguageMode", "off"), 1, "cloud-user")
        assertEquals("off", prefs.getStringOrNull(PreferencesKey.BookLanguageMode("book-7")))
    }

    @Test
    fun theHardcoverMatchAndRatingOfAParrotCloudBookTravelButWhatWasSentAndTheTokenDoNot() = runTest {
        books.cloud += "book-1"
        books.localOnly += "local-book"
        prefs.putString(PreferencesKey.HardcoverLink("book-1"), """{"bookId":7,"rating":4.5}""")
        prefs.putString(PreferencesKey.HardcoverLink("local-book"), """{"bookId":8}""")
        prefs.putString(PreferencesKey.HardcoverPush("book-1"), """{"userBookId":99,"status":3}""")
        prefs.putString(named("user_default_HardcoverToken"), "secret-token")
        prefs.putBoolean(PreferencesKey.HardcoverEnabled, true)

        sync.reconcile("cloud-user")

        assertEquals(
            setOf("book:book-1:HardcoverLink" to """{"bookId":7,"rating":4.5}""", "HardcoverEnabled" to "true"),
            queuedNames().toSet(),
        )
        sync.applyRemote(pulled("book:book-9:HardcoverLink", """{"bookId":12}"""), 1, "cloud-user")
        assertEquals("""{"bookId":12}""", prefs.getStringOrNull(PreferencesKey.HardcoverLink("book-9")))
        sync.applyRemote(pulled("book:book-9:HardcoverLink", null), 2, "cloud-user")
        assertNull(prefs.getStringOrNull(PreferencesKey.HardcoverLink("book-9")))
    }

    private val hardcoverLink = """{"bookId":7,"editionId":9,"title":"","pages":474,"rating":4.5}"""

    @Test
    fun aBuildFromBeforeHardcoverKeepsTheAccountsHardcoverRowsThroughPullAndPushOlderBuild() = runTest {
        sync.treatment = Release102Classification.beforeHardcover
        books.cloud += "book-1"
        prefs.putString(PreferencesKey.ThemeMode, "DARK")
        sync.reconcile("cloud-user")
        outbox.entries.clear()

        // The rows are in the account (they could even be in the table already): this build never applies, reads or removes them.
        database.rows += ReaderSettingsEntity(AppPreferenceSyncPolicy.rowKey("HardcoverEnabled"), AppPreferenceSyncPolicy.encodeRow("HardcoverEnabled", "true"), 5, null)
        sync.applyRemote(pulled("book:book-1:HardcoverLink", hardcoverLink), 6, "cloud-user")
        sync.applyRemote(pulled("HardcoverEnabled", "true"), 7, "cloud-user")
        assertNull(prefs.getStringOrNull(PreferencesKey.HardcoverLink("book-1")))
        assertFalse("HardcoverEnabled" in prefs.keyNames())

        sync.reconcile("cloud-user")
        assertEquals(emptyList(), outbox.entries)
        assertTrue(database.rows.any { AppPreferenceSyncPolicy.decodeRow(it.value)?.first == "HardcoverEnabled" && AppPreferenceSyncPolicy.decodeRow(it.value)?.second == "true" })

        // It still syncs what it knows, with the Hardcover rows left as they are.
        prefs.putString(PreferencesKey.ThemeMode, "LIGHT")
        prefs.putBoolean(PreferencesKey.HardcoverEnabled, false)
        sync.reconcile("cloud-user")
        assertEquals(listOf("ThemeMode" to "LIGHT"), queuedNames())
    }

    @Test
    fun release102AppliesTheHardcoverRowsOfTodayAndPushesNoRemovalForThemOlderBuild() = runTest {
        sync.treatment = Release102Classification.treatment
        books.cloud += "book-1"
        prefs.putString(PreferencesKey.ThemeMode, "DARK")
        sync.reconcile("cloud-user")
        outbox.entries.clear()

        sync.applyRemote(pulled("HardcoverEnabled", "true"), 7, "cloud-user")
        sync.applyRemote(pulled("book:book-1:HardcoverLink", hardcoverLink), 8, "cloud-user")
        assertTrue(prefs.getBoolean(PreferencesKey.HardcoverEnabled))
        assertEquals(hardcoverLink, prefs.getStringOrNull(PreferencesKey.HardcoverLink("book-1")))

        sync.reconcile("cloud-user")
        assertEquals(emptyList(), outbox.entries)

        // The classes are managed on 1.0.2: a local removal is pushed as a removal.
        prefs.remove(PreferencesKey.HardcoverLink("book-1"))
        sync.reconcile("cloud-user")
        assertEquals(listOf("book:book-1:HardcoverLink" to null), queuedNames())
    }

    @Test
    fun aHardcoverMatchOnADeviceBookWithAFingerprintIdAppliesOnAnotherPhoneForTheSameFile() = runTest {
        val id = BookFingerprintId.bookIdFor(BookFingerprintId.accountNamespace("cloud-user"), "sha-256-v1", "hash-a")
        books.fingerprints[id] = "sha-256-v1" to "hash-a"
        val legacy = "7c1e3a52-9b0d-4f6a-8e21-0d5b6c7a8f90" // a random (version 4) id: nothing says another phone holds the same file
        books.localOnly += id
        books.localOnly += legacy
        prefs.putString(PreferencesKey.HardcoverLink(id), """{"bookId":7,"rating":4.5}""")
        prefs.putString(PreferencesKey.HardcoverLink(legacy), """{"bookId":8}""")
        prefs.putString(PreferencesKey.CastEnabled(id), "true")

        sync.reconcile("cloud-user")

        // Only the match travels: a device book's other per-book choices stay as they were.
        assertEquals(listOf("book:$id:HardcoverLink" to """{"bookId":7,"rating":4.5}"""), queuedNames())

        val prefs2 = InMemoryPreferences()
        val registry2 = Registry()
        val rows2 = Rows(registry2)
        val outbox2 = Outbox(registry2).also { rows2.outbox = it }
        val books2 = Books().also { it.localOnly += id }
        val phone2 = AppPreferenceSync(prefs2, registry2, Links(registry2, mutableMapOf("default" to "cloud-user")), books2, rows2, ParrotCloudReaderSettingsSync(rows2, outbox2), emptyList(), NoSession, { false })
        val (name, value) = AppPreferenceSyncPolicy.decodeRow(outbox.entries.single().payload)!!
        phone2.applyRemote(pulled(name, value), 1, "cloud-user")
        assertEquals("""{"bookId":7,"rating":4.5}""", prefs2.getStringOrNull(PreferencesKey.HardcoverLink(id)))
        phone2.reconcile("cloud-user")
        assertEquals(emptyList(), outbox2.entries)

        // Phone A stops sharing the book: the removal reaches the other phone too.
        outbox.entries.clear()
        prefs.remove(PreferencesKey.HardcoverLink(id))
        sync.reconcile("cloud-user")
        assertEquals(listOf("book:$id:HardcoverLink" to null), queuedNames())
        phone2.applyRemote(pulled(name, null), 2, "cloud-user")
        assertNull(prefs2.getStringOrNull(PreferencesKey.HardcoverLink(id)))
    }

    @Test
    fun aHardcoverMatchOnABookWithAProfileNamespaceFingerprintIdStaysOnThisPhone() = runTest {
        // QA-BUG-0590: a version 5 id made before sign-in (profile namespace) is no id another phone of the account would compute.
        val profileId = BookFingerprintId.bookIdFor(BookFingerprintId.profileNamespace("default"), "sha-256-v1", "hash-p")
        books.localOnly += profileId
        books.fingerprints[profileId] = "sha-256-v1" to "hash-p"
        prefs.putString(PreferencesKey.HardcoverLink(profileId), """{"bookId":7}""")

        sync.reconcile("cloud-user")

        assertEquals(emptyList(), queuedNames())
    }

    @Test
    fun theHardcoverMatchOfADropboxBookTravelsWithoutItsTitle() = runTest {
        // QA-BUG-0561: the match's title is Hardcover's name for the book, which is the Dropbox book's real title.
        val id = BookFingerprintId.bookIdFor(BookFingerprintId.accountNamespace("cloud-user"), "sha-256-v1", "hash-d")
        books.fingerprints[id] = "sha-256-v1" to "hash-d"
        books.dropboxTwins += id
        prefs.putString(PreferencesKey.HardcoverLink(id), """{"bookId":7,"editionId":9,"title":"Emma","pages":474,"rating":4.5}""")

        sync.reconcile("cloud-user")

        val sent = queuedNames().single().second!!
        assertFalse("Emma" in sent, sent)
        assertEquals("""{"bookId":7,"editionId":9,"title":"","pages":474,"rating":4.5}""", sent)
    }

    @Test
    fun theHardcoverMatchOfADropboxTwinWithItsRealTitleTravelsWithoutItsTitle() = runTest {
        // The twin is known by DropboxBookCheck, not by its library title, which fp-data-core makes the real one.
        val id = BookFingerprintId.bookIdFor(BookFingerprintId.accountNamespace("cloud-user"), "sha-256-v1", "hash-e")
        books.fingerprints[id] = "sha-256-v1" to "hash-e"
        books.namedTwins += id
        prefs.putString(PreferencesKey.HardcoverLink(id), """{"bookId":7,"editionId":9,"title":"Emma","pages":474}""")

        sync.reconcile("cloud-user")

        val sent = queuedNames().single().second!!
        assertFalse("Emma" in sent, sent)
        // The user linked the book on purpose: Hardcover's ids and page count still travel.
        assertEquals("""{"bookId":7,"editionId":9,"title":"","pages":474}""", sent)
    }

    @Test
    fun aSeriesPronunciationRuleOfADropboxBooksSeriesNeverLeavesThePhone() = runTest {
        // QA-BUG-0561: the scope key of a series rule is the series name, which is the Dropbox book's own metadata.
        books.dropboxTwins += "dropbox-book"
        prefs.putString(PreferencesKey.PronunciationSeries("dropbox-book"), "series:the emma saga")
        prefs.putString(PreferencesKey.PronunciationSeries("other-book"), "series:another series")
        val rule = """[{"word":"Hermione","sounds":"her-MY-oh-nee"}]"""
        prefs.putString(named("PronunciationRules_series:the emma saga"), rule)
        prefs.putString(named("PronunciationRules_series:another series"), rule)
        prefs.putString(named("PronunciationRules_all"), rule)

        sync.reconcile("cloud-user")

        val names = queuedNames().map { it.first }
        assertTrue(names.none { "emma saga" in it }, names.toString())
        assertEquals(2, names.size, names.toString())
        assertTrue(names.any { "another series" in it } && names.any { "all" in it.substringBefore('\u001f') }, names.toString())
    }

    @Test
    fun aPulledHardcoverMatchWithoutATitleKeepsTheTitleOfADropboxBookOnThisPhone() = runTest {
        // QA-BUG-0561: the match goes with an empty title, so its echo (or another phone's edit) must not wipe the local one.
        val id = BookFingerprintId.bookIdFor(BookFingerprintId.accountNamespace("cloud-user"), "sha-256-v1", "hash-f")
        books.fingerprints[id] = "sha-256-v1" to "hash-f"
        books.dropboxTwins += id
        prefs.putString(PreferencesKey.HardcoverLink(id), """{"bookId":7,"editionId":9,"title":"Emma","pages":474}""")

        sync.applyRemote(pulled("book:$id:HardcoverLink", """{"bookId":7,"editionId":9,"title":"","pages":474,"rating":4.5}"""), 1, "cloud-user")

        assertEquals("""{"bookId":7,"editionId":9,"title":"Emma","pages":474,"rating":4.5}""", prefs.getStringOrNull(PreferencesKey.HardcoverLink(id)))
    }

    @Test
    fun aPulledHardcoverMatchOfAnotherEditionDoesNotTakeTheLocalTitleOfADropboxBook() = runTest {
        // Another phone re-matched the book: the title of this phone's old match must not be copied onto the new one.
        val id = BookFingerprintId.bookIdFor(BookFingerprintId.accountNamespace("cloud-user"), "sha-256-v1", "hash-g")
        books.fingerprints[id] = "sha-256-v1" to "hash-g"
        books.dropboxTwins += id
        prefs.putString(PreferencesKey.HardcoverLink(id), """{"bookId":7,"editionId":9,"title":"Emma","pages":474}""")

        sync.applyRemote(pulled("book:$id:HardcoverLink", """{"bookId":8,"editionId":9,"title":"","pages":300}"""), 1, "cloud-user")

        assertEquals("""{"bookId":8,"editionId":9,"title":"","pages":300}""", prefs.getStringOrNull(PreferencesKey.HardcoverLink(id)))
    }

    @Test
    fun aSeriesRowAlreadyOnTheServerForADropboxBooksSeriesIsRemoved() = runTest {
        books.dropboxTwins += "dropbox-book"
        prefs.putString(PreferencesKey.PronunciationSeries("dropbox-book"), "series:the emma saga")
        val row = "pron:series:the emma saga\u001fhermione"
        sync.applyRemote(pulled(row, "Hermione\u001eher-MY-oh-nee"), 1, "cloud-user")

        sync.reconcile("cloud-user")

        assertEquals(listOf(row to null), queuedNames())
    }

    @Test
    fun aSeriesAlsoHeldByAParrotCloudBookIsWithheldToo() = runTest {
        // Known limit: the series name is the Dropbox book's own metadata, so the Parrot Cloud book's rule loses its sync as well.
        books.dropboxTwins += "dropbox-book"
        books.cloud += "cloud-book"
        prefs.putString(PreferencesKey.PronunciationSeries("dropbox-book"), "series:the emma saga")
        prefs.putString(PreferencesKey.PronunciationSeries("cloud-book"), "series:the emma saga")
        prefs.putString(named("PronunciationRules_series:the emma saga"), """[{"word":"Hermione","sounds":"her-MY-oh-nee"}]""")

        sync.reconcile("cloud-user")

        assertEquals(emptyList(), queuedNames())
    }

    @Test
    fun aPulledHardcoverMatchWithoutATitleIsStoredAsItIsForAnotherBook() = runTest {
        books.cloud += "book-1"
        prefs.putString(PreferencesKey.HardcoverLink("book-1"), """{"bookId":7,"title":"Emma"}""")

        sync.applyRemote(pulled("book:book-1:HardcoverLink", """{"bookId":7,"title":""}"""), 1, "cloud-user")

        assertEquals("""{"bookId":7,"title":""}""", prefs.getStringOrNull(PreferencesKey.HardcoverLink("book-1")))
    }

    @Test
    fun aPerBookRowOfABookNotYetOnThisPhoneIsKeptAndNeverSentBackAsRemoved() = runTest {
        // The change feed can deliver the choice before the book's own row (library ids are the server's: LibraryBookSyncApplierTest).
        sync.applyRemote(pulled("book:b-9:CastEnabled", "true"), 1, "cloud-user")
        assertTrue(prefs.getBoolean(PreferencesKey.CastEnabled("b-9")))
        sync.reconcile("cloud-user")
        assertEquals(emptyList(), queuedNames())
    }

    @Test
    fun aPerBookChoiceOfAParrotCloudBookReachesAnotherPhoneUnderTheSameBookId() = runTest {
        books.cloud += "same-id-on-every-phone"
        prefs.putBoolean(PreferencesKey.CastEnabled("same-id-on-every-phone"), true)
        sync.reconcile("cloud-user")
        val (name, value) = AppPreferenceSyncPolicy.decodeRow(outbox.entries.single().payload)!!

        val prefs2 = InMemoryPreferences()
        val registry2 = Registry()
        val rows2 = Rows(registry2)
        val outbox2 = Outbox(registry2).also { rows2.outbox = it }
        AppPreferenceSync(prefs2, registry2, Links(registry2, mutableMapOf("default" to "cloud-user")), Books(), rows2, ParrotCloudReaderSettingsSync(rows2, outbox2), emptyList(), NoSession, { false })
            .applyRemote(pulled(name, value), 1, "cloud-user")
        assertTrue(prefs2.getBoolean(PreferencesKey.CastEnabled("same-id-on-every-phone")))
    }

    @Test
    fun theAudiobookQueueSyncsItsParrotCloudEntriesAndKeepsThePhonesOwn() = runTest {
        val key = named("AudiobookQueue_default")
        prefs.putString(
            key,
            """[{"serverId":"$PARROT_CLOUD_SERVER_ID","bookUuid":"a"},{"serverId":"abs-1","bookUuid":"z"}]""",
        )
        sync.reconcile("cloud-user")
        assertEquals(
            setOf("queue:a" to "0", "AudiobookQueue" to """[{"serverId":"$PARROT_CLOUD_SERVER_ID","bookUuid":"a"}]"""),
            queuedNames().toSet(),
        )

        sync.applyRemote(
            pulled("queue:b", "0"),
            4,
            "cloud-user",
        )
        // Another entry's row is taken, and the phone's own entry (a different server) stays.
        assertTrue("\"z\"" in prefs.getStringOrNull(key)!!)
        assertTrue("\"b\"" in prefs.getStringOrNull(key)!!)
        // The row this phone still has queued (a) wins over a removal pulled for it.
        sync.applyRemote(pulled("queue:a", null), 5, "cloud-user")
        assertTrue("\"a\"" in prefs.getStringOrNull(key)!!)
    }

    @Test
    fun aLongAudiobookQueueSyncsAsOneRowPerEntryAndKeepsItsOrderOnAFreshPhone() = runTest {
        val ids = (1..150).map { "book-%03d-aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee".format(it) }
        prefs.putString(named("AudiobookQueue_default"), ids.joinToString(",", "[", "]") { """{"serverId":"$PARROT_CLOUD_SERVER_ID","bookUuid":"$it"}""" })
        val (values, tooLarge) = AppPreferenceSyncPolicy.collect(prefs, "default", emptySet())
        // The whole-list row for the 1.0.2 readers is over the cap for a queue this long: no row is written (a truncated prefix would delete a
        // 1.0.2 phone's other entries), the account's own stays as it was, and the entry rows all go.
        assertEquals(setOf("AudiobookQueue"), tooLarge)
        assertEquals(150, values.size)
        assertTrue("AudiobookQueue" !in values)
        assertTrue(values.all { (name, value) -> AppPreferenceSyncPolicy.fits(name, value) && AppPreferenceSyncPolicy.accepts(name, value) })

        val fresh = com.retro99.preferences.testing.InMemoryPreferences()
        AppPreferenceSyncPolicy.applyAll(fresh, "default", values.entries.shuffled(kotlin.random.Random(7)).map { it.key to it.value })
        val order = Regex("\"bookUuid\":\"([^\"]+)\"").findAll(fresh.getStringOrNull(named("AudiobookQueue_default"))!!).map { it.groupValues[1] }.toList()
        assertEquals(ids, order)

        AppPreferenceSyncPolicy.applyAll(fresh, "default", listOf("queue:${ids[10]}" to null))
        assertEquals(149, Regex("bookUuid").findAll(fresh.getStringOrNull(named("AudiobookQueue_default"))!!).count())
    }

    @Test
    fun theAudiobookQueueOfAFreshPhoneTakesTheAccountsEntries() = runTest {
        sync.applyRemote(
            pulled("queue:b", "0"),
            4,
            "cloud-user",
        )
        assertEquals(
            """[{"serverId":"$PARROT_CLOUD_SERVER_ID","bookUuid":"b"}]""",
            prefs.getStringOrNull(named("AudiobookQueue_default")),
        )
    }

    @Test
    fun aPhoneOnTheOldVersionStillSeesTheFullQueueAfterANewVersionPush() = runTest {
        val json = """[{"serverId":"$PARROT_CLOUD_SERVER_ID","bookUuid":"a"},{"serverId":"$PARROT_CLOUD_SERVER_ID","bookUuid":"b"}]"""
        prefs.putString(named("AudiobookQueue_default"), json)
        sync.reconcile("cloud-user")
        val rows = queuedNames().toMap()
        assertEquals("0", rows["queue:a"])
        // The old reader knows only the whole-list row `AudiobookQueue`.
        val legacy = rows["AudiobookQueue"]
        assertNotNull(legacy, "the whole-list row is still written next to the entry rows")
        val old = com.retro99.preferences.testing.InMemoryPreferences()
        AppPreferenceSyncPolicy.apply(old, "default", "AudiobookQueue", legacy)
        assertTrue("\"a\"" in old.getStringOrNull(named("AudiobookQueue_default"))!! && "\"b\"" in old.getStringOrNull(named("AudiobookQueue_default"))!!)
        // The row is not deleted while the queue holds entries, only when it empties.
        sync.reconcile("cloud-user")
        assertTrue(queuedNames().isNotEmpty())
    }

    @Test
    fun theOldWholeListQueueRowIsStillReadOnAPull() = runTest {
        sync.applyRemote(
            pulled("AudiobookQueue", """[{"serverId":"$PARROT_CLOUD_SERVER_ID","bookUuid":"old"}]"""),
            4,
            "cloud-user",
        )
        assertTrue("\"old\"" in prefs.getStringOrNull(named("AudiobookQueue_default"))!!)
    }

    @Test
    fun aLegacyQueueRowPulledAfterEntryRowsDoesNotDropAnEntryThisPhoneAdded() = runTest {
        // P1 adds z: the account holds queue:a and queue:z. P2's concurrent add of w wins the whole-list row, [a, w].
        sync.applyRemote(pulled("queue:a", "0"), 4, "cloud-user")
        sync.applyRemote(pulled("queue:z", "1"), 5, "cloud-user")
        val stale = """[{"serverId":"$PARROT_CLOUD_SERVER_ID","bookUuid":"a"},{"serverId":"$PARROT_CLOUD_SERVER_ID","bookUuid":"w"}]"""
        sync.applyRemote(pulled("AudiobookQueue", stale), 6, "cloud-user")
        val queue = prefs.getStringOrNull(named("AudiobookQueue_default"))!!
        assertTrue("\"z\"" in queue && "\"a\"" in queue, "the entry rows are the truth once the account has any: $queue")
        sync.reconcile("cloud-user")
        assertTrue(queuedNames().none { it.first == "queue:z" && it.second == null }, "no tombstone for z")
    }

    @Test
    fun aStaleLegacyQueueRowFromAnOldPhoneRemovesNothingOnANewPhone() = runTest {
        sync.applyRemote(pulled("queue:a", "0"), 4, "cloud-user")
        sync.applyRemote(pulled("queue:b", "1"), 5, "cloud-user")
        sync.applyRemote(pulled("AudiobookQueue", null), 6, "cloud-user")
        val queue = prefs.getStringOrNull(named("AudiobookQueue_default"))!!
        assertTrue("\"a\"" in queue && "\"b\"" in queue, queue)
    }

    @Test
    fun aLegacyQueueRowAndEntryRowsInOnePullTakeTheEntryRows() = runTest {
        val legacy = """[{"serverId":"$PARROT_CLOUD_SERVER_ID","bookUuid":"old"}]"""
        sync.applyRemoteBatch(listOf(pulled("AudiobookQueue", legacy) to 4L, pulled("queue:n", "0") to 5L), "cloud-user")
        val queue = prefs.getStringOrNull(named("AudiobookQueue_default"))!!
        assertTrue("\"n\"" in queue && "\"old\"" !in queue, queue)
    }

    @Test
    fun aQueueTooLongForOneRowPushesNoWholeListRowAndLeavesTheAccountsOne() = runTest {
        val old = """[{"serverId":"$PARROT_CLOUD_SERVER_ID","bookUuid":"old"}]"""
        sync.applyRemote(pulled("AudiobookQueue", old), 4, "cloud-user")
        val ids = (1..150).map { "book-%03d-aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee".format(it) }
        prefs.putString(named("AudiobookQueue_default"), ids.joinToString(",", "[", "]") { """{"serverId":"$PARROT_CLOUD_SERVER_ID","bookUuid":"$it"}""" })
        sync.reconcile("cloud-user")
        val rows = queuedNames().toMap()
        assertTrue(rows.keys.any { it.startsWith("queue:book-") }, "the entry rows go")
        assertTrue("AudiobookQueue" !in rows, "no whole-list row goes, neither a prefix nor a removal: ${rows["AudiobookQueue"]?.length}")
    }

    @Test
    fun anAccountHoldingOnlyRemovedQueueRowsIgnoresAPulledLegacyRow() = runTest {
        sync.applyRemote(pulled("queue:a", null), 4, "cloud-user")
        val legacy = """[{"serverId":"$PARROT_CLOUD_SERVER_ID","bookUuid":"old"}]"""
        sync.applyRemote(pulled("AudiobookQueue", legacy), 5, "cloud-user")
        val queue = prefs.getStringOrNull(named("AudiobookQueue_default")).orEmpty()
        assertTrue("\"old\"" !in queue, "a stale whole-list row does not bring back removed entries: $queue")
    }

    @Test
    fun removedQueueRowsInTheSamePullAsALegacyRowMakeItIgnored() = runTest {
        val legacy = """[{"serverId":"$PARROT_CLOUD_SERVER_ID","bookUuid":"old"}]"""
        sync.applyRemoteBatch(listOf(pulled("AudiobookQueue", legacy) to 4L, pulled("queue:gone", null) to 5L), "cloud-user")
        val queue = prefs.getStringOrNull(named("AudiobookQueue_default")).orEmpty()
        assertTrue("\"old\"" !in queue, queue)
    }

    @Test
    fun aValueTooLargeForOneServerPushStaysOnThePhone() = runTest {
        prefs.putString(named("PronunciationRules_all"), "[{\"word\":\"w\",\"sounds\":\"${"x".repeat(8000)}\"}]")
        prefs.putString(PreferencesKey.ThemeMode, "DARK")
        sync.reconcile("cloud-user")
        assertEquals(listOf("ThemeMode" to "DARK"), queuedNames())
    }

    @Test
    fun aConflictKeepsThePhonesChoiceAndSendsItAgainOnTheServersRevision() = runTest {
        prefs.putString(PreferencesKey.ThemeMode, "DARK")
        sync.reconcile("cloud-user")
        val entry = outbox.entries.single()
        val readerSync = ParrotCloudReaderSettingsSync(database, outbox)
        val remote = AppPreferenceSyncPolicy.encodeRow("ThemeMode", "LIGHT")

        readerSync.onConflict(
            entry,
            SyncMutationResponse(
                mutationId = entry.mutationId,
                status = "conflict",
                revision = 6,
                payload = """{"setting_key":"pref_ThemeMode","value":${remote},"remote_revision":6}""",
                reason = "stale_reader_setting",
            ),
        )

        assertEquals("DARK", prefs.getStringOrNull(PreferencesKey.ThemeMode))
        val resend = outbox.entries.last()
        assertEquals(6L, resend.baseRevision)
        assertEquals("ThemeMode" to "DARK", AppPreferenceSyncPolicy.decodeRow(resend.payload))
    }

    @Test
    fun everyRowKeyIsOneTheServerAcceptsAndTwoNamesNeverShareOne() {
        val names = listOf(
            "ThemeMode", "book:abc-123:CastEnabled", "book:abc_123:CastEnabled", "pron:book:x\u001fhermione",
            "pron:series:Der Herr der Ringe\u001frunen", "pron:all\u001fnaïve", "a".repeat(300),
        )
        val server = Regex("^[A-Za-z][A-Za-z0-9_]{0,127}$")
        val keys = names.map(AppPreferenceSyncPolicy::rowKey)
        keys.forEach { assertTrue(server.matches(it), it) }
        assertEquals(names.size, keys.toSet().size)
    }

    @Test
    fun aRowCarriesItsNameAndValueIncludingAnUnsetAndOddCharacters() {
        listOf("ThemeMode" to "DARK", "x" to "line\nbreak \"quoted\" \\ ünï", "y" to null).forEach { (name, value) ->
            val row = AppPreferenceSyncPolicy.encodeRow(name, value)
            assertEquals(name to value, AppPreferenceSyncPolicy.decodeRow(row))
        }
        assertNull(AppPreferenceSyncPolicy.decodeRow("\"no separator\""))
        assertNull(AppPreferenceSyncPolicy.decodeRow("not json"))
        assertNotNull(AppPreferenceSyncPolicy.decodeRow(AppPreferenceSyncPolicy.encodeRow("a", "")))
    }

    // ---- round 3 ----

    @Test
    fun aPerBookChoiceRemovedOnThisPhoneIsARemovalInTheAccountWhileTheBookIsAParrotCloudBook() = runTest {
        books.cloud += "b1"
        prefs.putString(PreferencesKey.BookLanguageMode("b1"), "bilingual") // language mode turned on
        prefs.putBoolean(PreferencesKey.CastEnabled("b1"), true)
        prefs.putString(named("user_default_ComicRightToLeft_${PARROT_CLOUD_SERVER_ID}_b1"), "true")
        sync.reconcile("cloud-user")
        outbox.entries.clear()

        prefs.remove(PreferencesKey.BookLanguageMode("b1")) // LanguageModeSettings.setMode(Off)
        prefs.remove(PreferencesKey.CastEnabled("b1"))
        prefs.remove(named("user_default_ComicRightToLeft_${PARROT_CLOUD_SERVER_ID}_b1"))
        sync.reconcile("cloud-user")

        assertEquals(
            setOf("book:b1:LanguageMode" to null, "book:b1:CastEnabled" to null, "book:b1:ComicRightToLeft" to null),
            queuedNames().toSet(),
        )
    }

    @Test
    fun aBookDeletedFromThisPhoneThatComesBackFromTheAccountTombstonesNothing() = runTest {
        books.cloud += "b1"
        prefs.putString(PreferencesKey.BookLanguageMode("b1"), "bilingual")
        prefs.putBoolean(PreferencesKey.CastEnabled("b1"), true)
        sync.reconcile("cloud-user")
        outbox.entries.clear()
        val rows = database.rows.toList()

        // DeleteBookFromDeviceUseCase: only the library row goes; a Parrot Cloud book's synced choices stay on the phone.
        books.cloud -= "b1"
        sync.reconcile("cloud-user")
        assertEquals(emptyList(), queuedNames())

        // The next pull brings the book back from the account.
        books.cloud += "b1"
        sync.reconcile("cloud-user")

        assertEquals(emptyList(), queuedNames())
        assertEquals(rows, database.rows) // other phones keep the setting: no "removed" row
        assertEquals("bilingual", prefs.getStringOrNull(PreferencesKey.BookLanguageMode("b1")))
        assertTrue(prefs.getBoolean(PreferencesKey.CastEnabled("b1")))
    }

    @Test
    fun aBookTheAccountHasRemovedTakesItsPerBookRowsAwayToo() = runTest {
        books.cloud += "b1"
        prefs.putBoolean(PreferencesKey.CastEnabled("b1"), true)
        sync.reconcile("cloud-user")
        outbox.entries.clear()

        books.cloud -= "b1"
        books.deleted += "b1" // gone from the account too
        sync.reconcile("cloud-user")

        assertEquals(listOf("book:b1:CastEnabled" to null), queuedNames())
    }

    @Test
    fun aComicDirectionOfABookNotInTheAccountIsNeverQueuedAndItsRemovalNeither() = runTest {
        prefs.putString(named("user_default_ComicRightToLeft_${PARROT_CLOUD_SERVER_ID}_unknown-comic"), "true")
        books.localOnly += "local-comic"
        prefs.putString(named("user_default_ComicRightToLeft_${PARROT_CLOUD_SERVER_ID}_local-comic"), "true")
        sync.reconcile("cloud-user")
        assertEquals(emptyList(), queuedNames())
    }

    @Test
    fun aDeletedProfilesKeptValuesAreDroppedFromTheRecordAndALiveOnesStay() = runTest {
        links.linked["p1"] = "account-1"
        registry.active.value = "p1"
        prefs.putString(PreferencesKey.ThemeMode, "DARK")
        sync.reconcile("account-1")
        registry.active.value = "p2"
        sync.restoreProfile()
        registry.active.value = "p3"
        prefs.putString(PreferencesKey.ThemeMode, "LIGHT")
        sync.restoreProfile()
        fun kept() = Json.decodeFromString(Provenance.serializer(), prefs.getStringOrNull(PreferencesKey.AppPreferenceSyncProvenance)!!).kept.keys
        assertEquals(setOf("p1", "p2"), kept())

        registry.deleted += "p1"
        sync.restoreProfile()
        assertEquals(setOf("p2"), kept())
    }

    @Test
    fun aSwitchToAProfileWhoseAccountLacksADeviceWideValueKeepsItAndQueuesNothingFromTheOtherProfile() = runTest {
        links.linked["p1"] = "account-1"
        links.linked["p2"] = "account-2"
        registry.active.value = "p1"
        prefs.putString(PreferencesKey.ThemeMode, "DARK")
        prefs.putString(named("PronunciationRules_all"), """[{"word":"w","sounds":"x"}]""")
        sync.reconcile("account-1")
        outbox.entries.clear()

        // p2's account holds only a translator: no theme, no pronunciation.
        registry.active.value = "p2"
        database.rows += ReaderSettingsEntity("pref_WebTranslator", AppPreferenceSyncPolicy.encodeRow("WebTranslator", "deepl"), 2L, null)
        prefs.putBoolean(PreferencesKey.AppPreferenceSyncStarted("p2", "account-2"), true)
        sync.restoreProfile()
        sync.reconcileAfterChange()

        // Nothing is cleared: p1's values are still shown, and none of them is queued into p2's account.
        assertEquals(emptyList(), queuedNames())
        assertEquals(1, database.rows.size)
        assertEquals("DARK", prefs.getStringOrNull(PreferencesKey.ThemeMode))
        assertNotNull(prefs.getStringOrNull(named("PronunciationRules_all")))
        assertEquals("deepl", prefs.getStringOrNull(PreferencesKey.WebTranslator))
    }

    @Test
    fun anEditStillWaitingToBeQueuedAtASwitchBelongsToTheProfileThatMadeIt() = runTest {
        links.linked["p1"] = "account-1"
        links.linked["p2"] = "account-2"
        registry.active.value = "p1"
        prefs.putBoolean(PreferencesKey.AppPreferenceSyncStarted("p1", "account-1"), true)
        prefs.putBoolean(PreferencesKey.AppPreferenceSyncStarted("p2", "account-2"), true)
        sync.restoreProfile() // app start
        prefs.putString(PreferencesKey.ThemeMode, "DARK") // the edit, made while p1 was active

        registry.active.value = "p2" // the switch happens inside the 500 ms debounce
        sync.reconcileAfterChange() // the debounce ends under p2, before anything else saw the switch

        assertEquals(emptyList(), queuedNames())
        assertEquals(emptyList(), database.rows)

        prefs.putString(PreferencesKey.ThemeMode, "LIGHT") // p2's own choice
        sync.reconcileAfterChange()
        assertEquals(listOf("ThemeMode" to "LIGHT"), queuedNames())

        // Back on p1: its edit is its own again and goes to its account.
        registry.active.value = "p1"
        sync.restoreProfile()
        sync.reconcileAfterChange()
        assertEquals("DARK", prefs.getStringOrNull(PreferencesKey.ThemeMode))
        assertEquals(listOf("ThemeMode" to "DARK"), queuedNames())
    }

    // ---- round 4: who set a device-wide value (provenance) ----

    private suspend fun switchTo(profile: String) {
        registry.active.value = profile
        sync.restoreProfile()
    }

    @Test
    fun aLocalOnlyProfilesThemeSurvivesARoundTripThroughALinkedProfile() = runTest {
        switchTo("kid") // a profile with no account
        prefs.putString(PreferencesKey.ThemeMode, "DARK")

        switchTo("default")
        sync.applyRemote(pulled("ThemeMode", "EINK"), 1, "cloud-user")
        sync.reconcile("cloud-user")
        assertEquals("EINK", prefs.getStringOrNull(PreferencesKey.ThemeMode))
        assertEquals(emptyList(), queuedNames()) // nothing of the kid's reached the account

        switchTo("kid")
        assertEquals("DARK", prefs.getStringOrNull(PreferencesKey.ThemeMode))

        switchTo("default")
        sync.reconcileAfterChange()
        assertEquals("EINK", prefs.getStringOrNull(PreferencesKey.ThemeMode))
        assertEquals(emptyList(), queuedNames())
        assertEquals(1, database.rows.size)
    }

    @Test
    fun aSwitchThatFailsReadingTheAccountRowsStillBooksTheRestoredValuesToTheNewProfile() = runTest {
        links.linked["second"] = "other-user"
        prefs.putBoolean(PreferencesKey.AppPreferenceSyncStarted("second", "other-user"), true)
        switchTo("second")
        prefs.putString(PreferencesKey.ThemeMode, "EINK") // second's own choice
        switchTo("default")
        prefs.putString(PreferencesKey.ThemeMode, "DARK") // default's own choice
        sync.reconcile("cloud-user")

        database.failReads = true
        registry.active.value = "second"
        runCatching { sync.restoreProfile() } // killed or failed after the values were restored
        database.failReads = false
        assertEquals("EINK", prefs.getStringOrNull(PreferencesKey.ThemeMode))

        sync.reconcileAfterChange() // the next settle: EINK is second's, not an edit of default
        switchTo("default")
        assertEquals("DARK", prefs.getStringOrNull(PreferencesKey.ThemeMode))
    }

    @Test
    fun rulesNeverSyncedOrOverTheByteCapAreNotDeletedByASwitchOfProfile() = runTest {
        val key = named("PronunciationRules_all")
        prefs.putString(key, """[{"word":"a","sounds":"ay"}]""")
        sync.reconcile("cloud-user")
        outbox.entries.clear()
        // b was never synced, and the third rule is too large for one push.
        val mine = """[{"word":"a","sounds":"ay"},{"word":"b","sounds":"bee"},{"word":"huge","sounds":"${"x".repeat(9000)}"}]"""
        prefs.putString(key, mine)

        // The other profile's account has one rule of its own for the same list.
        links.linked["second"] = "other-user"
        prefs.putBoolean(PreferencesKey.AppPreferenceSyncStarted("second", "other-user"), true)
        registry.active.value = "second"
        val theirs = "pron:all${AppPreferenceSyncPolicy.SEP}c"
        database.rows += ReaderSettingsEntity(AppPreferenceSyncPolicy.rowKey(theirs), AppPreferenceSyncPolicy.encodeRow(theirs, "c\u001ecee"), 2L, null)
        sync.restoreProfile()
        sync.reconcileAfterChange()
        assertEquals("""[{"word":"c","sounds":"cee"}]""", prefs.getStringOrNull(key))
        assertEquals(emptyList(), queuedNames()) // none of the first profile's rules went to this account
        assertEquals(1, database.rows.size)

        switchTo("default")
        assertEquals(mine, prefs.getStringOrNull(key))
        sync.reconcileAfterChange()
        assertEquals(listOf("pron:all${AppPreferenceSyncPolicy.SEP}b" to "b\u001ebee"), queuedNames())
    }

    @Test
    fun aLinkedProfileThatNeverPulledHereDoesNotSendAnotherProfilesValues() = runTest {
        prefs.putString(PreferencesKey.ThemeMode, "DARK")
        prefs.putString(named("PronunciationRules_all"), """[{"word":"w","sounds":"x"}]""")
        sync.reconcile("cloud-user")

        links.linked["second"] = "other-user" // linked, never pulled on this phone
        switchTo("second")
        sync.reconcile("other-user") // its first pass: the pull found an empty account

        assertEquals(emptyList(), queuedNames())
        assertEquals(emptyList(), database.rows)
        assertEquals("DARK", prefs.getStringOrNull(PreferencesKey.ThemeMode)) // shown, not cleared, not sent
    }

    @Test
    fun aValuePulledFromOneAccountIsNotSentToAnotherAccountTheProfileIsLinkedToLater() = runTest {
        sync.applyRemote(pulled("ThemeMode", "EINK"), 1, "cloud-user")
        sync.reconcile("cloud-user")
        prefs.putBoolean(PreferencesKey.AudioSkipSilence, true) // this phone's own choice
        sync.reconcileAfterChange()

        // Signed out and in to another account: the tables start empty.
        links.linked["default"] = "other-user"
        database.rows.clear()
        outbox.entries.clear()
        sync.reconcile("other-user")

        assertEquals(listOf("AudioSkipSilence" to "true"), queuedNames())
    }

    @Test
    fun twoLocalRulesForOneWordInDifferentCaseAreBothKeptWhenAPullBringsAnotherWord() = runTest {
        val key = named("PronunciationRules_all")
        prefs.putString(key, """[{"word":"Read","sounds":"reed"},{"word":"read","sounds":"red"}]""")
        sync.reconcile("cloud-user")
        // The voice takes the first rule of a word, so that is the one the account gets.
        assertEquals(listOf("pron:all${AppPreferenceSyncPolicy.SEP}read" to "Read\u001ereed"), queuedNames())

        sync.applyRemote(pulled("pron:all${AppPreferenceSyncPolicy.SEP}other", "other\u001eudder"), 5, "cloud-user")
        assertEquals(
            """[{"word":"Read","sounds":"reed"},{"word":"read","sounds":"red"},{"word":"other","sounds":"udder"}]""",
            prefs.getStringOrNull(key),
        )
    }

    @Test
    fun aPulledPageOf2000PreferenceRowsIsAppliedWithOneReconcileAndOneRead() = runTest {
        prefs.putBoolean(PreferencesKey.AppPreferenceSyncStarted("default", "cloud-user"), true)
        val rows = (1..2000).map { pulled("pron:all\u001fword$it", "word$it\u001es$it") to it.toLong() }

        val oneByOne = measureTime { rows.forEach { (payload, revision) -> sync.applyRemote(payload, revision, "cloud-user") } }.inWholeMilliseconds
        val readsOneByOne = database.getAllCalls
        println("sync-prefs r3: 2000 pref rows one by one: $oneByOne ms, ${readsOneByOne} table reads")

        val prefs2 = InMemoryPreferences()
        val registry2 = Registry()
        val rows2 = Rows(registry2)
        val outbox2 = Outbox(registry2).also { rows2.outbox = it }
        val batched = AppPreferenceSync(prefs2, registry2, Links(registry2, mutableMapOf("default" to "cloud-user")), Books(), rows2, ParrotCloudReaderSettingsSync(rows2, outbox2), emptyList(), NoSession, { false })
        prefs2.putBoolean(PreferencesKey.AppPreferenceSyncStarted("default", "cloud-user"), true)
        val inOne = measureTime { batched.applyRemoteBatch(rows, "cloud-user") }.inWholeMilliseconds
        println("sync-prefs r3: 2000 pref rows as one batch: $inOne ms, ${rows2.getAllCalls} table reads")

        assertEquals(prefs.getStringOrNull(named("PronunciationRules_all")), prefs2.getStringOrNull(named("PronunciationRules_all")))
        assertEquals(2000, rows2.rows.size)
        assertTrue(rows2.getAllCalls <= 5, "table reads: ${rows2.getAllCalls}")
    }

    // ---- fakes ----

    // ---- definitions (servers, Ask service, favorites): sync-sources run ----

    private fun src(n: Int) = "src:audiobookshelf:" + n.toString().padStart(16, '0') to "{\"type\":\"audiobookshelf\",\"name\":\"S$n\",\"url\":\"https://s$n.example.org\"}"

    /**
     * Fix 6 (server-fingerprint-sync): a row name is made with the account's secret salt. Before this phone has the salt, no definition row is
     * pushed (never one named without it) and nothing looks removed; the pass answers false so the initializer tries again.
     */
    @Test
    fun withoutTheAccountsSaltNoDefinitionRowIsPushedOrRemovedAndTheNextTryIsAsked() = runTest {
        prefs.remove(named("AddressSalt"))
        defs.held += src(1)
        sync.reconcile("cloud-user")
        val answer = sync.reconcileAfterChange()
        assertEquals(emptyList(), queuedNames().filter { it.first.startsWith("src:") }, "no definition row without the salt")
        assertFalse(answer, "false asks the initializer to come back")
        assertEquals(0, defs.calls, "the owner is not asked while there is no salt")
        AddressSalt.store(prefs, "cloud-user", ByteArray(16) { it.toByte() })
        assertTrue(sync.reconcileAfterChange(), "with the salt the pass runs")
        sync.reconcile("cloud-user")
        sync.reconcileAfterChange()
        assertEquals(setOf(src(1).first), queuedNames().filter { it.first.startsWith("src:") }.map { it.first }.toSet())
    }

    /** The salt of another account is not this account's salt. */
    @Test
    fun aSaltKeptForAnotherAccountDoesNotUnlockThisOnesDefinitionRows() = runTest {
        AddressSalt.store(prefs, "someone-else", ByteArray(16) { 9 })
        defs.held += src(1)
        sync.reconcile("cloud-user")
        assertFalse(sync.reconcileAfterChange())
        assertEquals(emptyList(), queuedNames().filter { it.first.startsWith("src:") })
    }

    /** What the initializer does half a second after a change and after a pass that asked for it: the only place an owner is called. */
    private suspend fun settle() = sync.reconcileAfterChange()

    @Test
    fun aDefinitionOfThisPhoneBecomesOneRowAndAnUnchangedOneNoSecondRow() = runTest {
        defs.held += src(1)
        defs.held += src(2)
        sync.reconcile("cloud-user")
        settle()
        assertEquals(setOf(src(1).first, src(2).first), queuedNames().map { it.first }.toSet())
        outbox.entries.clear()
        sync.reconcile("cloud-user")
        settle()
        assertEquals(emptyList(), outbox.entries)
    }

    /**
     * Fix 5 (server-fingerprint-sync): an app from before this change pushes its definition row WITH the address; the server's guard strips
     * it and the stripped row comes back in the change feed. The old app keeps its own value (apply leaves its address alone), so what it
     * holds never equals the account's row. The question: does it push again on every sync? Rounds: reconcile, collect what was queued,
     * let the server answer with the stripped row (a new revision), and count. It LOOPS (QA-BUG-3403): one push per sync for every row with an
     * address. The old app's reconcile is the same comparison as this one (develop has `existing.second == value`), so the count holds for it.
     * This pins today's behaviour; when the loop is fixed the expected list becomes [1, 0, 0, 0, 0, 0].
     */
    @Test
    fun anOldAppsRowWithAnAddressIsPushedAgainOnEverySyncBecauseTheServerStripsIt() = runTest {
        defs.held += src(1)
        defs.localOnly += src(1).first // the old app's apply keeps its own address, as the two-phone gate shows
        val stripped = "{\"type\":\"audiobookshelf\",\"name\":\"S1\"}"
        var revision = 1L
        val pushesPerSync = (1..6).map {
            sync.reconcile("cloud-user")
            settle()
            val pushed = queuedNames().filter { it.first == src(1).first }
            outbox.entries.clear()
            if (pushed.isNotEmpty()) sync.applyRemote(pulled(src(1).first, stripped), ++revision, "cloud-user")
            pushed.size
        }
        assertEquals(listOf(1, 1, 1, 1, 1, 1), pushesPerSync, "pushes of the one row in 6 syncs (QA-BUG-3403)")
    }

    /** QA-BUG-0652 across versions: a row an update withholds (the server is still here) is neither removed nor rewritten on the account. */
    @Test
    fun aDefinitionTheOwnerNowWithholdsIsNeitherRemovedNorRewrittenOnTheAccount() = runTest {
        defs.held += src(1)
        sync.reconcile("cloud-user")
        settle()
        val onAccount = database.rows.toList()
        outbox.entries.clear()
        defs.held.remove(src(1).first)
        defs.withheld += src(1).first

        sync.reconcile("cloud-user")
        settle()

        assertEquals(emptyList(), outbox.entries, "no removal and no change")
        assertEquals(onAccount, database.rows.toList(), "the account still holds the row")
    }

    @Test
    fun aDefinitionRemovedHereIsSentAsRemoved() = runTest {
        defs.held += src(1)
        sync.reconcile("cloud-user")
        settle()
        outbox.entries.clear()
        defs.held.remove(src(1).first)
        settle()
        assertEquals(listOf(src(1).first to null), queuedNames())
    }

    /**
     * QA-BUG-0616: a pass holds the profile's database session, and an owner (the server registry) has a lock of its
     * own under which it waits for that session. So nothing a pass calls may ask or tell an owner anything.
     */
    @Test
    fun aSyncPassNeverCallsAnOwnerItOnlyNotesThePulledRowAndAsksForTheSettle() = runTest {
        defs.held += src(1)
        val asked = mutableListOf<Unit>()
        val collector = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { sync.owed.collect { asked += it } }

        sync.applyRemote(pulled(src(2).first, src(2).second), 2, "cloud-user")
        sync.reconcile("cloud-user")
        sync.applyRemote(pulled(src(2).first, null), 3, "cloud-user")
        sync.reconcile("cloud-user")
        testScheduler.runCurrent()
        collector.cancel()

        assertEquals(0, defs.calls, "calls to the owner from inside the pass")
        assertEquals(emptyList(), outbox.entries, "and no definition is queued by the pass")
        assertTrue(asked.isNotEmpty(), "the pass asked for the settle")
        assertTrue(settle())
        assertEquals(listOf<Pair<String, String?>>(src(2).first to null), defs.applied, "the owner got the row as it is now, once")
        assertEquals(listOf<Pair<String, String?>>(src(1)), queuedNames(), "and this phone's own server is queued after its first pull")
    }

    @Test
    fun aPulledDefinitionGoesToItsOwnerAndIsNotAnsweredWithARemoval() = runTest {
        sync.applyRemote(pulled(src(3).first, src(3).second), 2, "cloud-user")
        settle()
        assertEquals(listOf<Pair<String, String?>>(src(3).first to src(3).second), defs.applied)
        sync.reconcile("cloud-user")
        settle()
        assertEquals(emptyList(), outbox.entries, "the phone took it, so it holds it: nothing to send")
    }

    /** QA-BUG-3457: a live row of a name the owner withholds (a setup that left its row) goes to the owner, which may join it. */
    @Test
    fun aLiveRowOfAWithheldNameGoesToTheOwner() = runTest {
        defs.withheld += src(5).first
        sync.applyRemote(pulled(src(5).first, src(5).second), 2, "cloud-user")
        assertTrue(settle())
        assertEquals(listOf<Pair<String, String?>>(src(5).first to src(5).second), defs.applied, "the owner got the live row")
    }

    /** The removal of a withheld name is acknowledged, never taken: the setup keeps everything. */
    @Test
    fun theRemovalOfAWithheldNameIsAcknowledgedAndNotTaken() = runTest {
        defs.held += src(6)
        defs.withheld += src(6).first
        sync.applyRemote(pulled(src(6).first, null), 2, "cloud-user")
        assertTrue(settle(), "acknowledged: nothing stays noted")
        assertEquals(emptyList(), defs.applied, "not taken")
        assertEquals(src(6).second, defs.held[src(6).first], "the owner still holds it")
    }

    /** A live row of a withheld name that the owner does not take (it holds nothing for it) is not counted as held and is never answered with a removal. */
    @Test
    fun aLiveRowOfAWithheldNameTheOwnerDoesNotTakeIsNotHeldNorAnsweredWithARemoval() = runTest {
        defs.withheld += src(7).first
        defs.localOnly += src(7).first
        sync.applyRemote(pulled(src(7).first, src(7).second), 2, "cloud-user")
        settle()
        sync.reconcile("cloud-user")
        settle()
        assertEquals(emptyList(), defs.applied, "the owner did not take it")
        assertEquals(emptyList(), queuedNames().filter { it.first == src(7).first }, "no removal of a row this phone never held")
    }

    @Test
    fun aPulledRemovalGoesToTheOwner() = runTest {
        sync.applyRemote(pulled(src(4).first, src(4).second), 2, "cloud-user")
        settle()
        sync.applyRemote(pulled(src(4).first, null), 3, "cloud-user")
        settle()
        assertEquals(src(4).first to null, defs.applied.last())
        assertTrue(defs.held.isEmpty())
    }

    /** QA-BUG-0614: the apply of a pulled removal was cancelled half-way (the app was closed). */
    @Test
    fun aPulledRemovalWhoseApplyWasCancelledIsFinishedByTheNextTryAndNeverAnsweredWithTheServerPutBack() = runTest {
        sync.reconcile("cloud-user")
        sync.applyRemote(pulled(src(4).first, src(4).second), 2, "cloud-user")
        settle()
        sync.applyRemote(pulled(src(4).first, null), 3, "cloud-user")
        defs.cancelOn = src(4).first
        assertFailsWith<CancellationException>("a cancelled apply is not swallowed") { settle() }
        defs.cancelOn = null

        sync.reconcile("cloud-user")
        assertEquals(emptyList(), queuedNames(), "a pass in between: the account's removal is not answered")
        assertTrue(settle())
        assertEquals(emptyList(), queuedNames(), "the next try: nothing is pushed back")
        assertTrue(defs.held.isEmpty(), "the next try finished the removal")
    }

    @Test
    fun aPulledRemovalThatFailedToApplyIsTriedAgainAndNeverAnsweredWithTheServerPutBack() = runTest {
        sync.reconcile("cloud-user")
        sync.applyRemote(pulled(src(4).first, src(4).second), 2, "cloud-user")
        settle()
        defs.failOn = src(4).first
        sync.applyRemote(pulled(src(4).first, null), 3, "cloud-user")
        assertFalse(settle(), "not done: the initializer tries again")
        sync.reconcile("cloud-user")
        assertFalse(settle())
        assertEquals(emptyList(), queuedNames(), "while it fails the account's removal is not answered")

        defs.failOn = null
        assertTrue(settle())
        assertEquals(emptyList(), queuedNames())
        assertTrue(defs.held.isEmpty(), "the try after the failure went away finished the removal")
    }

    /** A pass pulls a newer row of a server while the owner is still taking the earlier one: the newer one must not be read as this phone's edit. */
    @Test
    fun aRowPulledAgainWhileItsOwnerTookTheEarlierOneIsTakenTooAndNotAnsweredWithTheEarlierValue() = runTest {
        sync.reconcile("cloud-user")
        sync.applyRemote(pulled(src(4).first, srcValue(4, "First")), 2, "cloud-user")
        defs.duringApply = { sync.applyRemote(pulled(src(4).first, srcValue(4, "Second")), 3, "cloud-user") }

        assertFalse(settle(), "the newer row is still owed")
        assertTrue(settle())

        assertEquals(srcValue(4, "Second"), defs.held[src(4).first])
        assertEquals(emptyList(), queuedNames())
    }

    @Test
    fun aServerPutBackHereAfterAnAppliedRemovalIsThisPhonesEditAndIsPushed() = runTest {
        sync.reconcile("cloud-user")
        sync.applyRemote(pulled(src(4).first, src(4).second), 2, "cloud-user")
        settle()
        sync.applyRemote(pulled(src(4).first, null), 3, "cloud-user")
        settle()
        defs.held += src(4)
        settle()
        assertEquals(listOf(src(4)), queuedNames())
    }

    @Test
    fun aDefinitionThatFailedToApplyIsNeverTurnedIntoARemovalOfTheAccountsRow() = runTest {
        defs.failOn = src(5).first
        sync.applyRemote(pulled(src(5).first, src(5).second), 2, "cloud-user")
        sync.reconcile("cloud-user")
        assertFalse(settle())
        assertEquals(emptyList(), outbox.entries)
    }

    @Test
    fun aDefinitionRowWithABadValueOrNoOwnerIsNotApplied() = runTest {
        sync.applyRemote(pulled(src(6).first, "not json"), 2, "cloud-user")
        sync.applyRemote(pulled("ask:service", "{\"baseUrl\":\"https://x\"}"), 2, "cloud-user")
        settle()
        assertEquals(emptyList(), defs.applied)
    }

    @Test
    fun aDefinitionTooLargeForOnePushStaysOnThePhone() = runTest {
        defs.held["src:audiobookshelf:0000000000000009"] = "{\"name\":\"" + "x".repeat(9000) + "\"}"
        sync.reconcile("cloud-user")
        settle()
        assertEquals(emptyList(), outbox.entries)
    }

    @Test
    fun aFavoriteIsOnlyForParrotCloudBooksAndFollowsTheSameRules() = runTest {
        val unknown = "7c2e5b40-9d3f-4a0c-9e58-f4b6c3da9072"
        val favorites = FavoritesDefinitions(FavoritesStub(listOf(book, other, unknown)), books.also { it.cloud += book; it.localOnly += other })
        assertEquals(mapOf("book:$book:Favorite" to "1"), favorites.current())
        assertTrue(favorites.accepts("book:$book:Favorite", "1"))
        assertFalse(favorites.accepts("book:$book:Favorite", "0"))
        val stub = FavoritesStub(emptyList())
        books.cloud += unknown
        FavoritesDefinitions(stub, books).apply("book:$unknown:Favorite", "1")
        assertEquals(listOf(unknown), stub.all)
        FavoritesDefinitions(stub, books).apply("book:$unknown:Favorite", null)
        assertEquals(emptyList(), stub.all)
    }

    // ---- review fixes: a pull never overwrites or removes what this phone holds and has not synced ----

    private fun srcValue(n: Int, name: String) = "{\"type\":\"audiobookshelf\",\"name\":\"$name\",\"url\":\"https://s$n.example.org\"}"

    @Test
    fun aTombstoneNeverRemovesAServerAddedHereBeforeTheFirstPull() = runTest {
        defs.held += src(1)

        sync.applyRemote(pulled(src(1).first, null), 5, "cloud-user")
        settle()

        assertEquals(emptyList(), defs.applied)
        assertEquals(src(1).second, defs.held[src(1).first])
        sync.reconcile("cloud-user")
        settle()
        assertEquals(listOf<Pair<String, String?>>(src(1).first to src(1).second), queuedNames(), "the local add is pushed over the older tombstone")
    }

    @Test
    fun aNewerTombstoneRemovesAnOldServerThatWasAlreadySynced() = runTest {
        defs.held += src(2)
        sync.reconcile("cloud-user")
        settle()
        outbox.entries.clear()

        sync.applyRemote(pulled(src(2).first, null), 9, "cloud-user")
        settle()

        assertEquals(src(2).first to null, defs.applied.last())
        assertTrue(defs.held.isEmpty())
    }

    @Test
    fun aServerAddedHereAfterTheLastPullWinsOverATombstoneThatArrivesNext() = runTest {
        sync.reconcile("cloud-user")
        defs.held += src(3)

        sync.applyRemote(pulled(src(3).first, null), 4, "cloud-user")
        settle()

        assertEquals(emptyList(), defs.applied)
        assertEquals(src(3).second, defs.held[src(3).first])
        assertEquals(listOf<Pair<String, String?>>(src(3).first to src(3).second), queuedNames())
    }

    @Test
    fun aFirstPullNeverOverwritesADefinitionTypedHereBeforeIt() = runTest {
        defs.held[src(4).first] = srcValue(4, "Typed here")

        sync.applyRemote(pulled(src(4).first, srcValue(4, "From the account")), 3, "cloud-user")
        settle()

        assertEquals(emptyList(), defs.applied)
        assertEquals(srcValue(4, "Typed here"), defs.held[src(4).first])
        sync.reconcile("cloud-user")
        settle()
        assertEquals(listOf<Pair<String, String?>>(src(4).first to srcValue(4, "Typed here")), queuedNames(), "the typed value is pushed")
    }

    @Test
    fun aFirstPullStillTakesADefinitionThisPhoneDoesNotHaveOrHasTheSame() = runTest {
        defs.held += src(5)
        sync.applyRemote(pulled(src(5).first, src(5).second), 3, "cloud-user")
        sync.applyRemote(pulled(src(6).first, src(6).second), 3, "cloud-user")
        settle()
        assertEquals(setOf(src(5).first, src(6).first), defs.applied.map { it.first }.toSet())
    }

    @Test
    fun aDefinitionTypedDuringTheDebounceSurvivesAPullAndIsPushed() = runTest {
        defs.held += src(7)
        sync.reconcile("cloud-user")
        settle()
        outbox.entries.clear()
        defs.held[src(7).first] = srcValue(7, "Typed just now") // the 500 ms debounce has not run yet

        sync.applyRemote(pulled(src(7).first, srcValue(7, "From the account")), 6, "cloud-user")
        settle()

        assertEquals(srcValue(7, "Typed just now"), defs.held[src(7).first])
        assertEquals(listOf<Pair<String, String?>>(src(7).first to srcValue(7, "Typed just now")), queuedNames())
    }

    @Test
    fun aDefinitionTypedBetweenTheReadOfThisPhoneAndTheApplyIsKeptAndPushed() = runTest {
        defs.held += src(7)
        sync.reconcile("cloud-user")
        settle()
        outbox.entries.clear()
        sync.applyRemote(pulled(src(7).first, srcValue(7, "From the account")), 6, "cloud-user")
        // The sync read what this phone holds (unchanged, so the pulled row is to be taken); then the person saved an edit.
        defs.afterRead = { defs.held[src(7).first] = srcValue(7, "Typed in the window") }

        settle()

        assertEquals(srcValue(7, "Typed in the window"), defs.held[src(7).first])
        assertEquals(listOf<Pair<String, String?>>(src(7).first to srcValue(7, "Typed in the window")), queuedNames())
    }

    @Test
    fun aSwitchToAProfileNeverOverwritesADefinitionItHoldsThatItsRowDoesNotHave() = runTest {
        links.linked["p2"] = "account-2"
        sync.restoreProfile() // app start under the default profile
        registry.active.value = "p2"
        database.rows += ReaderSettingsEntity(AppPreferenceSyncPolicy.rowKey(src(8).first), AppPreferenceSyncPolicy.encodeRow(src(8).first, srcValue(8, "In the row")), 4L, null)
        prefs.putBoolean(PreferencesKey.AppPreferenceSyncStarted("p2", "account-2"), true)
        defs.held[src(8).first] = srcValue(8, "Typed before the switch")

        sync.restoreProfile()

        assertEquals(srcValue(8, "Typed before the switch"), defs.held[src(8).first])
        assertEquals(emptyList(), defs.applied)
    }

    @Test
    fun aDefinitionThisPhoneKeepsLocalOnlyIsNeverAnsweredWithARemovalOfTheAccountsRow() = runTest {
        defs.localOnly += src(9).first // apply() leaves it alone, as for a secret-shaped address that is not synced
        sync.applyRemote(pulled(src(9).first, src(9).second), 2, "cloud-user")
        sync.reconcile("cloud-user")
        settle()
        assertEquals(emptyList(), outbox.entries, "the phone never held the row, so it never turns it into a removal")
        sync.applyRemote(pulled(src(9).first, null), 3, "cloud-user")
        sync.reconcile("cloud-user")
        settle()
        assertEquals(emptyList(), outbox.entries)
    }

    private val book = "5a0c3f2e-7b1d-4e8a-9c36-d2f4a1b87e50"
    private val other = "6b1d4a3f-8c2e-4f9b-8d47-e3a5b2c98f61"

    @Test
    fun aFavoriteRowOnlyAcceptsTheExactFormatOfAParrotCloudBookId() {
        val favorites = FavoritesDefinitions(FavoritesStub(emptyList()), books)
        assertTrue(favorites.accepts("book:$book:Favorite", "1"))
        for (bad in listOf("cloud-1", "", "../x", book.uppercase(), "$book ", "${book}0", book.replace("-", ""), "5a0c3f2e-7b1d-4e8a-9c36-d2f4a1b87e5g", "a:b")) {
            assertFalse(favorites.accepts("book:$bad:Favorite", "1"), bad)
        }
    }

    @Test
    fun aPulledFavoriteOfAnIdThatIsNotABookInThisLibraryIsIgnoredAndCreatesNothing() = runTest {
        val stub = FavoritesStub(emptyList())
        val favorites = FavoritesDefinitions(stub, books.also { it.cloud += book })
        favorites.apply("book:$other:Favorite", "1")
        assertEquals(emptyList(), stub.all, "no such book here")
        favorites.apply("book:$book:Favorite", "1")
        assertEquals(listOf(book), stub.all)
        books.deleted += other
        favorites.apply("book:$other:Favorite", "1")
        assertEquals(listOf(book), stub.all, "a book the account removed is no book")
    }

    @Test
    fun aFavoritePulledBeforeItsBookIsAppliedWhenTheBookArrivesAndNeverAnsweredWithARemoval() = runTest {
        val stub = FavoritesStub(emptyList())
        val favSync = AppPreferenceSync(prefs, registry, links, books, database, ParrotCloudReaderSettingsSync(database, outbox), listOf(FavoritesDefinitions(stub, books)), NoSession, { false })
        favSync.applyRemote(pulled("book:$book:Favorite", "1"), 1, "cloud-user")
        favSync.reconcile("cloud-user")
        favSync.reconcileAfterChange()
        assertEquals(emptyList(), stub.all, "no such book yet")
        assertEquals(emptyList(), queuedNames(), "no removal while it waits")
        books.cloud += book
        favSync.reconcileAfterChange()
        assertEquals(listOf(book), stub.all, "the book arrived")
        assertEquals(emptyList(), queuedNames())
        stub.removeFavorite(book)
        favSync.reconcileAfterChange()
        assertEquals(emptyList(), stub.all, "a removal made here is not undone")
    }

    @Test
    fun aPulledFavoriteChangeIsNotAppliedOverAToggleMadeHereAfterThePhoneWasRead() = runTest {
        books.cloud += book
        val stub = FavoritesStub(emptyList())
        val favorites = FavoritesDefinitions(stub, books)
        val held = favorites.current()["book:$book:Favorite"] // not a favorite when the sync read
        stub.addFavorite(book) // the person starred it meanwhile

        assertFalse(favorites.applyIfHeld("book:$book:Favorite", null, held), "a removal pulled from the account must not undo it")
        assertEquals(listOf(book), stub.all)

        val starred = FavoritesStub(listOf(book))
        val onHeld = FavoritesDefinitions(starred, books).current()["book:$book:Favorite"]
        starred.removeFavorite(book) // unstarred meanwhile
        assertFalse(FavoritesDefinitions(starred, books).applyIfHeld("book:$book:Favorite", "1", onHeld), "a pulled favorite must not bring it back")
        assertEquals(emptyList(), starred.all)
    }

    private object NoSession : com.retro99.database.api.ProfileDatabaseSession {
        override suspend fun <T> withProfile(localProfileId: String, operation: suspend () -> T): T = operation()
    }

    private class FavoritesStub(initial: List<String>) : com.retro99.database.api.favorites.FavoritesDatabase {
        val all = initial.toMutableList()
        override suspend fun addFavorite(bookUuid: String) { if (bookUuid !in all) all += bookUuid }
        override suspend fun removeFavorite(bookUuid: String) { all -= bookUuid }
        override suspend fun isFavorite(bookUuid: String) = bookUuid in all
        override fun observeFavorite(bookUuid: String) = flowOf(bookUuid in all)
        override suspend fun getAllFavoriteBookUuids() = all.toList()
        override fun observeAllFavorites() = flowOf(all.toList())
        override suspend fun clearAllData() { all.clear() }
    }

    private class Defs : SyncedDefinitions {
        val held = linkedMapOf<String, String>()
        val applied = mutableListOf<Pair<String, String?>>()
        var failOn: String? = null
        var cancelOn: String? = null
        var duringApply: (suspend () -> Unit)? = null
        val localOnly = mutableSetOf<String>()
        val withheld = mutableSetOf<String>()

        /** How often this owner was asked or told anything that may wait for a lock of its own. */
        var calls = 0
        override fun owns(name: String) = name.startsWith("src:")
        override suspend fun snapshot() = SyncedDefinitionSnapshot(current(), withheld.toSet())
        override suspend fun withheldNamesForPush() = withheld.toSet()
        /** Runs once, right after the next read of what this phone holds: an edit typed while the sync decides. */
        var afterRead: (() -> Unit)? = null
        override suspend fun current(): Map<String, String> = held.toMap().also { calls++; afterRead?.also { afterRead = null }?.invoke() }
        override suspend fun applyIfHeld(name: String, value: String?, held: String?): Boolean {
            if (this.held[name] != held) return false
            apply(name, value)
            return true
        }
        override fun accepts(name: String, value: String) = value.startsWith("{")
        override suspend fun apply(name: String, value: String?) {
            calls++
            duringApply?.also { duringApply = null }?.invoke()
            if (name == cancelOn) throw CancellationException("the pass was cancelled")
            if (name == failOn) error("boom")
            if (name in localOnly) return
            applied += name to value
            if (value == null) held.remove(name) else held[name] = value
        }
    }

    private class Links(private val registry: Registry, val linked: MutableMap<String, String>) : CloudProfileLinkRepository {
        override suspend fun getForLocalProfile(localProfileId: String) =
            linked[localProfileId]?.let { CloudProfileLink(localProfileId, it, syncEnabled = true) }
        override suspend fun getForCloudAccount(cloudUserId: String) = TODO()
        override fun observeForLocalProfile(localProfileId: String): Flow<CloudProfileLink?> = TODO()
        override suspend fun link(localProfileId: String, cloudUserId: String) = TODO()
        override suspend fun setSyncEnabled(localProfileId: String, enabled: Boolean) = TODO()
        override suspend fun setAutoBackupEnabled(localProfileId: String, enabled: Boolean) = TODO()
        override suspend fun setUploadAttestation(localProfileId: String, cloudUserId: String, attestation: UploadAttestationRecord) = TODO()
        override suspend fun deactivate(localProfileId: String) = TODO()
        override suspend fun unlink(localProfileId: String) = TODO()
    }

    /** The library: [cloud] books were accepted by the server (a revision), [localOnly] ones never were. */
    private class Books : LibraryBooksDatabase {
        val cloud = mutableSetOf<String>()
        val localOnly = mutableSetOf<String>()

        /** Device books made for a Dropbox copy: the placeholder title. */
        val dropboxTwins = mutableSetOf<String>()

        /** Device books made for a Dropbox copy that show the book's real title on this phone (fp-data-core). */
        val namedTwins = mutableSetOf<String>()

        /** Books the account has removed (a library row with `deletedAt`). */
        val deleted = mutableSetOf<String>()

        /** The file fingerprint (algorithm to hash) a book's id was made from; a book without one has an id that proves nothing. */
        val fingerprints = mutableMapOf<String, Pair<String, String>>()
        override suspend fun getLibraryBookById(libraryBookId: String): LibraryBookEntity? = getRow(libraryBookId)?.let { row ->
            fingerprints[libraryBookId]?.let { (algorithm, hash) -> row.copy(sourceContentHashAlgorithm = algorithm, sourceContentHash = hash) } ?: row
        }

        private fun getRow(libraryBookId: String): LibraryBookEntity? = when (libraryBookId) {
            in deleted -> LibraryBookEntity(libraryBookId, "t", addedAt = "2026-01-01", remoteRevision = 3, deletedAt = "2026-02-01")
            in cloud -> LibraryBookEntity(libraryBookId, "t", addedAt = "2026-01-01", remoteRevision = 3)
            in localOnly -> LibraryBookEntity(libraryBookId, "t", addedAt = "2026-01-01")
            in dropboxTwins -> LibraryBookEntity(libraryBookId, "Dropbox book", addedAt = "2026-01-01")
            in namedTwins -> LibraryBookEntity(libraryBookId, "Emma", addedAt = "2026-01-01")
            else -> null
        }
        override suspend fun upsertLibraryBook(book: LibraryBookEntity) = TODO()
        override fun observeLibraryBooks(): Flow<List<LibraryBookEntity>> = TODO()
        override suspend fun findLibraryBookBySourceHash(algorithm: String, hash: String) = TODO()
        override suspend fun countLibraryBooksWithDeviceFiles() = TODO()
        override suspend fun updateLastOpenedAt(libraryBookId: String, lastOpenedAt: String) = TODO()
        override suspend fun insertImportedBook(book: LibraryBookEntity, file: DeviceFileEntity, outboxEntry: SyncOutboxEntry) = TODO()
        override suspend fun deleteBookFromDevice(libraryBookId: String) = TODO()
    }

    private class Registry : UserRegistry {
        val everActive = mutableSetOf("default")
        val active = Active()
        inner class Active {
            var value = "default"
                set(v) { field = v; everActive += v }
        }
        override fun getActiveProfileId(): String = active.value
        override fun observeActiveProfile(): Flow<UserProfile?> = flowOf(null)
        override fun observeAllProfiles(): Flow<List<UserProfile>> = TODO()
        /** Profiles named in [deleted] are gone; every other id this registry was set to is a profile. */
        val deleted = mutableSetOf<String>()
        override suspend fun getAllProfiles(): List<UserProfile> = (everActive - deleted).map { UserProfile(it, it, null, 0L) }
        override suspend fun createProfile(id: String?, name: String, avatarId: Int?): UserProfile = TODO()
        override suspend fun updateProfile(profile: UserProfile) = TODO()
        override suspend fun deleteProfile(profileId: String) = TODO()
        override suspend fun getProfile(profileId: String): UserProfile? = TODO()
        override suspend fun getActiveProfile(): UserProfile? = TODO()
        override suspend fun setActiveProfile(profileId: String) = TODO()
        override suspend fun clearActiveProfile() = TODO()
        override suspend fun hasProfiles(): Boolean = TODO()
        override fun isProfileActive(): Boolean = TODO()
    }

    /** One reader-settings table per profile, as the app has one database per profile. */
    private class Rows(private val registry: Registry) : ReaderSettingsDatabase {
        private val perProfile = mutableMapOf<String, MutableList<ReaderSettingsEntity>>()
        val rows: MutableList<ReaderSettingsEntity> get() = perProfile.getOrPut(registry.active.value) { mutableListOf() }
        var outbox: Outbox? = null

        var getAllCalls = 0
        var failReads = false
        override suspend fun getAll(): List<ReaderSettingsEntity> {
            if (failReads) error("reading the account rows failed")
            getAllCalls++
            return rows.toList()
        }
        override fun observeAll(): Flow<List<ReaderSettingsEntity>> = flowOf(rows.toList())

        override suspend fun upsertSettings(settings: List<ReaderSettingsEntity>) {
            settings.forEach { setting ->
                rows.removeAll { it.key == setting.key }
                rows += setting
            }
        }

        override suspend fun upsertSettingsWithMutations(mutations: List<ReaderSettingsMutation>) {
            upsertSettings(mutations.map { it.settings })
            mutations.mapNotNull { it.outboxEntry }.forEach { outbox?.enqueue(it) }
        }
    }

    private class Outbox(private val registry: Registry) : SyncOutboxDatabase {
        private val perProfile = mutableMapOf<String, MutableList<SyncOutboxEntry>>()
        val entries: MutableList<SyncOutboxEntry> get() = perProfile.getOrPut(registry.active.value) { mutableListOf() }

        override suspend fun enqueue(entry: SyncOutboxEntry) {
            entries.removeAll {
                it.cloudUserId == entry.cloudUserId && it.entityType == entry.entityType &&
                    it.entityId == entry.entityId && it.state == SyncOutboxEntry.STATE_PENDING
            }
            entries += entry
        }

        override suspend fun bindUnassignedMutations(cloudUserId: String) = Unit
        override suspend fun getPending(cloudUserId: String) = entries.filter { it.cloudUserId == cloudUserId }
        override suspend fun updateBaseRevision(mutationId: String, baseRevision: Long) = Unit
        override suspend fun rebaseQueuedProgressBaseRevision(cloudUserId: String, bookUuid: String, baseRevision: Long) = Unit
        override suspend fun markDispatched(mutationId: String) = Unit
        override suspend fun markConflict(mutationId: String, error: String) = Unit
        override suspend fun delete(mutationId: String) { entries.removeAll { it.mutationId == mutationId } }
        override suspend fun deleteByEntityType(entityType: String) { entries.removeAll { it.entityType == entityType } }
        override suspend fun recordFailure(mutationId: String, nextAttemptAt: String, error: String) = Unit
        override suspend fun coalesce(entityType: String, entityId: String, entry: SyncOutboxEntry) = enqueue(entry)
        override suspend fun clearAllData() { entries.clear() }
        override suspend fun getPendingIncludingUnassigned(cloudUserId: String) =
            entries.filter { it.cloudUserId == cloudUserId || it.cloudUserId == null }
    }

    @Test
    fun aPulledHardcoverLinkIsAcceptedOnlyWhenItsFieldsAreSane() {
        val name = "book:b:HardcoverLink"
        fun ok(json: String) = AppPreferenceSyncPolicy.accepts(name, json)
        assertTrue(ok("""{"bookId":7,"editionId":900,"title":"The Hobbit","pages":310,"rating":4.5}"""))
        assertTrue(ok("""{"bookId":7}"""))
        assertTrue(AppPreferenceSyncPolicy.accepts(name, null))
        assertFalse(ok("""{"title":"no id"}"""))
        assertFalse(ok("""{"bookId":0}"""))
        assertFalse(ok("""{"bookId":-5}"""))
        assertFalse(ok("""{"bookId":7,"editionId":-1}"""))
        assertFalse(ok("""{"bookId":7,"pages":0}"""))
        assertFalse(ok("""{"bookId":7,"pages":2000000000}"""))
        assertFalse(ok("""{"bookId":7,"rating":0.3}"""))
        assertFalse(ok("""{"bookId":7,"rating":4.7}"""))
        assertFalse(ok("""{"bookId":7,"rating":9.0}"""))
        assertFalse(ok("""{"bookId":7,"title":"${"x".repeat(301)}"}"""))
        assertFalse(ok("{not json}"))
        assertFalse(ok("""{"bookId":"seven"}"""))
    }

    @Test
    fun noKeyOfTheHardcoverTokenIsEverASyncCandidate() {
        assertFalse(AppPreferenceSyncPolicy.isCandidate("user_default_HardcoverToken"))
        assertFalse(AppPreferenceSyncPolicy.isCandidate("user_p1_HardcoverToken"))
        assertFalse(AppPreferenceSyncPolicy.isCandidate("HardcoverToken"))
        assertFalse(AppPreferenceSyncPolicy.accepts("user_default_HardcoverToken", "secret"))
    }

    @Test
    fun theStoredListsOfServersAskAndSpeechAreSyncCandidatesSoATypedAddressTakesItsWaitingRow() {
        listOf("RegisteredServers", "CatalogueSources", "AskService", "SpeechEndpoint").forEach {
            assertTrue(AppPreferenceSyncPolicy.isCandidate("user_p1_$it"), it)
        }
    }
}
