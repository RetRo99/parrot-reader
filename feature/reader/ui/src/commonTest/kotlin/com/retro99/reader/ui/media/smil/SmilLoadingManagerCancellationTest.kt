package com.retro99.reader.ui.media.smil

import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.epub.implementation.di.EpubModule
import com.retro99.epub.implementation.smil.SmilClockParser
import com.retro99.epub.implementation.smil.SmilParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals

class SmilLoadingManagerCancellationTest {
    @Test
    fun `a cancelled parser does not block the same chapter from loading again`() = runTest {
        val chapter = "chapter.xhtml"
        val smil = "chapter.smil"
        val enteredFirstRead = CompletableDeferred<Unit>()
        val analytics = RecordingAnalytics()
        val index = SmilChapterIndex().apply { registerSmilForChapter(chapter, smil) }
        val manager = SmilLoadingManager(
            smilParser = SmilParser(EpubModule().provideXml(), SmilClockParser(analytics), analytics),
            quickScanner = SmilQuickScanner(),
            analytics = analytics,
            index = index,
            cache = SmilClipCache(),
            clipRepository = SmilClipRepository(),
            contentProvider = object : SmilContentProvider {
                override suspend fun readSmilContent(smilHref: String): String {
                    if (enteredFirstRead.complete(Unit)) awaitCancellation()
                    return """
                        <smil xmlns="http://www.w3.org/ns/SMIL" version="3.0">
                          <body><seq><par>
                            <text src="chapter.xhtml#sentence"/>
                            <audio src="audio.mp3" clipBegin="0s" clipEnd="1s"/>
                          </par></seq></body>
                        </smil>
                    """.trimIndent()
                }

                override fun getAllSmilHrefs() = listOf(smil)
                override fun getReadingOrder() = listOf(chapter)
                override fun resolveSmilPath(smilHref: String, relativePath: String) = relativePath
            },
        )

        // The manager reads on IO rather than the test scheduler.
        withContext(Dispatchers.Default) {
            val abandoned = launch { manager.getClipsForChapter(chapter) }
            withTimeout(3_000) { enteredFirstRead.await() }
            abandoned.cancelAndJoin()

            val clips = withTimeout(2_000) { manager.getClipsForChapter(chapter) }
            assertEquals("audio.mp3", clips.single().audioSrc)
        }
    }
}
