package com.retro99.translations

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Run 5 of prepared audio through Dropbox: the owner's exact wording, and no word that sends the user to Parrot Cloud. */
class DropboxPreparedAudioStringsTest {
    private val xml = File("src/commonMain/composeResources/values/strings.xml").readText()

    private fun string(name: String): String? =
        Regex("""<string name="$name"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1)

    private fun plural(name: String, quantity: String): String? =
        Regex("""<plurals name="$name"[^>]*>(.*?)</plurals>""", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1)
            ?.let { Regex("""<item quantity="$quantity">(.*?)</item>""").find(it)?.groupValues?.get(1) }

    private val p = "reader_tts_prepared_dropbox_"

    private val strings = mapOf(
        "${p}offer_title" to "Use this audio on your other devices",
        "${p}offer_body" to "Parrot can keep your prepared audio in your own Dropbox, so a tablet or another phone can play it without preparing it again.",
        "${p}offer_turn_on" to "Turn on",
        "${p}offer_not_now" to "Not now",
        "${p}offer_allow_write" to "Allow Parrot to save to Dropbox",
        "${p}card_title" to "Audio from your other device is in Dropbox",
        "${p}card_download" to "Download",
        "${p}card_progress" to "Downloading chapter %1\$d of %2\$d…",
        "${p}card_done" to "All chapters downloaded",
        "${p}card_partial" to "%1\$d of %2\$d chapters match this copy of the book",
        "${p}card_no_space" to "Needs %1\$s, you have %2\$s free",
        "${p}card_offline" to "No internet connection. Audio you already downloaded still plays.",
        "${p}card_not_checked" to "Not checked just now",
        "${p}chapter_in_dropbox" to "In Dropbox · %1\$s",
        "${p}chapter_getting" to "Getting it from Dropbox…",
        "${p}chapter_different_version" to "Prepared with a different version of Parrot",
        "${p}chapter_rejected" to "This audio doesn't match your copy of the book",
        "${p}chapter_sending" to "Sending to Dropbox…",
        "${p}chapter_sent" to "In your Dropbox",
        "${p}chapter_waits_wifi" to "Waits for Wi-Fi",
        "${p}chapter_full" to "Not sent · Dropbox is full",
        "${p}book_notice" to "Prepared audio for this book is in your Dropbox.",
        "${p}delete_message" to "It's also in your Dropbox. Deleting here leaves that copy.",
        "dropbox_audio_section" to "Prepared audio",
        "dropbox_audio_switch" to "Keep prepared audio in Dropbox",
        "dropbox_audio_switch_sub" to "Audio you prepare on this device is saved in your Dropbox, in the folder Parrot > Prepared audio. Your other devices can download it. It uses space in your Dropbox, about 15 MB per chapter.",
        "dropbox_audio_mobile" to "Send on mobile data too",
        "dropbox_audio_allow_title" to "Allow saving",
        "dropbox_audio_allow_sub" to "Parrot needs permission to save files to your Dropbox.",
        "dropbox_ask_audio" to "Parrot can also keep the read-aloud audio you prepare in its own Dropbox folder, Parrot/Prepared audio, so your other devices can use it. You can turn this on in Dropbox settings.",
        "dropbox_ask_point_2" to "Parrot never changes, moves or deletes your books.",
        "dropbox_empty_body" to "Read them here. Parrot never changes your books, and no Parrot account is needed.",
        "dropbox_ask_permission" to "Dropbox will ask you to allow access to your files and folders, because your books could be in any folder. Parrot only looks in the one you choose. Dropbox also asks to let Parrot add files. Parrot uses that only for its Parrot/Prepared audio folder.",
        "dropbox_card_sub_write" to "Books and prepared audio",
    )

    private val plurals = mapOf(
        Triple("${p}card_body", "one", 0) to "%1\$d chapter, %2\$s, prepared with %3\$s. Download it here and play it without preparing.",
        Triple("${p}card_body", "other", 0) to "%1\$d chapters, %2\$s, prepared with %3\$s. Download it here and play it without preparing.",
        Triple("${p}card_other_voice", "one", 0) to "Also in Dropbox: %1\$s, %2\$d chapter",
        Triple("${p}card_other_voice", "other", 0) to "Also in Dropbox: %1\$s, %2\$d chapters",
    )

    @Test fun everyStringHasTheOwnersWording() {
        val actual = strings.keys.associateWith { string(it) }
        assertEquals(strings, actual)
    }

    @Test fun theCountsAreSingularAndPlural() {
        val actual = plurals.keys.associateWith { (name, quantity, _) -> plural(name, quantity) }
        assertEquals(plurals, actual)
    }

    @Test fun noDropboxAudioStringMentionsParrotCloudOrStorage() {
        val all = strings.values + plurals.values
        val bad = all.filter { Regex("cloud|upload|backup|storage|quota|in your account", RegexOption.IGNORE_CASE).containsMatchIn(it) }
        assertEquals(emptyList(), bad)
        assertTrue(all.isNotEmpty())
    }

    @Test fun noDropboxAudioKeyNamesTheCloud() {
        val keys = (strings.keys + plurals.keys.map { it.first }).filter { "cloud" in it }
        assertFalse(keys.isNotEmpty(), "keys: $keys")
    }

    @Test fun theOldReadOnlyLabelIsKept() {
        assertEquals("Books · read only", string("dropbox_card_sub"))
    }

    // Not in `strings`: the body names Parrot Cloud on purpose, which the Dropbox audio strings must not.
    @Test fun theFolderNoteDoesNotClaimParrotOnlyReads() {
        assertEquals("Parrot never changes your books in this folder.", string("dropbox_note_title"))
        assertEquals(
            "It never changes, moves or deletes them. With Parrot Cloud, your place in each book follows you to your other devices.",
            string("dropbox_note_body"),
        )
    }

    @Test fun noStringSaysParrotOnlyReads() {
        val bad = Regex("""<string [^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(xml)
            .map { it.groupValues[1] }.filter { "only reads" in it.lowercase() }.toList()
        assertEquals(emptyList(), bad)
    }
}
