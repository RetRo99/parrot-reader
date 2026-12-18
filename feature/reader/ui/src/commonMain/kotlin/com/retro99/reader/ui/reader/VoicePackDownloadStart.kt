package com.retro99.reader.ui.reader

/** What a tap on a voice pack's Download does first (QA-BUG-0195). */
internal enum class VoicePackDownloadStart { NOW, ASK_ABOUT_MOBILE_DATA }

/**
 * A 145-162 MB pack never starts on a metered connection (mobile data, a hotspot, metered Wi-Fi)
 * without asking; "Download on Wi-Fi only" is the default answer, so [mobileDataAccepted] is true
 * only after the reader chose "Download now" for this request.
 */
internal fun voicePackDownloadStart(isMetered: Boolean, mobileDataAccepted: Boolean): VoicePackDownloadStart =
    if (isMetered && !mobileDataAccepted) VoicePackDownloadStart.ASK_ABOUT_MOBILE_DATA else VoicePackDownloadStart.NOW

/**
 * A tapped prepared-chapter download (Parrot Cloud or Dropbox) asks the same way (QA-BUG-0309), except a Dropbox one
 * when the person allowed mobile data for Dropbox: that answer was given already, in Dropbox's own setting.
 */
internal fun preparedChapterDownloadStart(
    isMetered: Boolean,
    fromDropbox: Boolean,
    dropboxMobileDataAllowed: Boolean,
    mobileDataAccepted: Boolean,
): VoicePackDownloadStart = voicePackDownloadStart(
    isMetered = isMetered && !(fromDropbox && dropboxMobileDataAllowed),
    mobileDataAccepted = mobileDataAccepted,
)

/** What a tapped prepared-chapter Download is asking mobile data for: the chapter row, or Dropbox's whole-book card. */
enum class ChapterDownloadAsk { CHAPTER, DROPBOX_BOOK }

/** Whether a chapter or Dropbox whole-book download goes ahead on mobile data: just confirmed, or already answered "Download now" this app run (QA-BUG-0343). */
internal fun mobileDataAcceptedFor(
    ask: ChapterDownloadAsk,
    confirmedNow: Boolean,
    answers: com.retro99.base.network.MobileDataAnswers = com.retro99.base.network.MobileDataAnswers.Session,
): Boolean = confirmedNow || answers.isAccepted(ask.name)

/** Remembers a "Download now" for [ask]'s kind until the app closes. */
internal fun rememberMobileDataAnswer(
    ask: ChapterDownloadAsk,
    answers: com.retro99.base.network.MobileDataAnswers = com.retro99.base.network.MobileDataAnswers.Session,
) = answers.accept(ask.name)
