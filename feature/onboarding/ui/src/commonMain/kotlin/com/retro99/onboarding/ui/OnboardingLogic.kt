package com.retro99.onboarding.ui

import com.retro99.onboarding.domain.snapSpeed
import com.retro99.books.domain.titleFromFileName
import com.retro99.base.ui.compose.ThemeMode
import com.retro99.onboarding.domain.OnboardingFlow
import com.retro99.onboarding.domain.OnboardingState
import com.retro99.onboarding.domain.OnboardingSkip
import com.retro99.onboarding.domain.OnboardingTheme
import com.retro99.onboarding.domain.OwnBook
import com.retro99.onboarding.domain.StarterBook
import com.retro99.onboarding.domain.StarterBooks
import com.retro99.onboarding.domain.StepCounter
import com.retro99.onboarding.domain.StepId
import com.retro99.onboarding.domain.Variant
import com.retro99.onboarding.domain.starterFile
import com.retro99.onboarding.domain.snapTextSize

/** Spec 11: widths in dp. */
enum class LayoutKind(val bookColumns: Int, val showsStepList: Boolean, val gridCovers: Boolean) {
    Compact(bookColumns = 1, showsStepList = false, gridCovers = false),
    Phone(bookColumns = 2, showsStepList = false, gridCovers = false),
    Tablet(bookColumns = 4, showsStepList = false, gridCovers = true),
    Wide(bookColumns = 4, showsStepList = true, gridCovers = true),
    ;

    val showsCounter: Boolean get() = !showsStepList
}

fun layoutFor(widthDp: Int): LayoutKind = when {
    widthDp < 360 -> LayoutKind.Compact
    widthDp < 600 -> LayoutKind.Phone
    widthDp < 840 -> LayoutKind.Tablet
    else -> LayoutKind.Wide
}

data class StepListItem(val step: StepId, val current: Boolean, val tappable: Boolean)

data class ShellModel(
    val step: StepId,
    val counter: StepCounter?,
    val showBack: Boolean,
    val showSkip: Boolean,
    val stepList: List<StepListItem>,
)

/**
 * Header and step list from the core's rules. Back is also shown on a step opened from elsewhere (returnTo),
 * because Back then returns there, even on `welcome`.
 */
fun shellModel(state: OnboardingState, flow: OnboardingFlow): ShellModel = ShellModel(
    step = state.stepId,
    counter = flow.counter(state.stepId),
    showBack = flow.backVisible(state.stepId) || (state.returnTo != null && state.stepId.isMain && state.stepId != StepId.Done),
    showSkip = !flow.replay && OnboardingSkip.isVisible(state),
    stepList = flow.steps.map { StepListItem(it, current = it == state.stepId, tappable = it == state.stepId || it in state.seen) },
)

/** The band a text size sits in; its name is shown beside the number ("Medium (20)"). */
enum class TextSizeName(val english: String) { ExtraSmall("Extra small"), Small("Small"), Medium("Medium"), Large("Large"), ExtraLarge("Extra large") }

/** The sizes run 14 to 26 in steps of 2: 14 is Extra small, 16 and 18 Small (18 is the default), 20 and 22 Medium, 24 Large, 26 Extra large. */
fun textSizeName(size: Int): TextSizeName = when {
    size <= 14 -> TextSizeName.ExtraSmall
    size <= 18 -> TextSizeName.Small
    size <= 22 -> TextSizeName.Medium
    size <= 24 -> TextSizeName.Large
    else -> TextSizeName.ExtraLarge
}

/** The Ready step's summary: the three things the person can still change from there (the book and the plan have their own steps). */
/** "EPUB · 812 KB": the file type from its name and its size in KB (MB from 1 MB); the type alone when the size is unknown. */
fun ownBookMeta(book: OwnBook): String {
    val type = book.fileName.substringAfterLast('.', "").uppercase().ifBlank { "FILE" }
    val bytes = book.sizeBytes ?: return type
    return if (bytes < 1_048_576) "$type · ${maxOf(1, (bytes + 512) / 1024)} KB"
    else ((bytes * 10 + 524_288) / 1_048_576).let { tenths -> "$type · ${tenths / 10}.${tenths % 10} MB" }
}

/** The title the Ready card shows for an added file: the book's own title when the import has read it, else the file name without its extension and with `_` and `-` as spaces ([titleFromFileName]). */
internal fun ownBookTitle(libraryTitle: String?, fileName: String): String =
    libraryTitle?.trim()?.takeIf { it.isNotEmpty() }
        ?: titleFromFileName(fileName)

enum class SummaryRow(val changeStep: StepId) {
    Voice(StepId.Voice), TextSize(StepId.Look), Mode(StepId.Welcome),
}

fun summaryRows(flow: OnboardingFlow): List<SummaryRow> =
    SummaryRow.entries.filter { flow.contains(it.changeStep) }

fun stepTextSize(size: Int, direction: Int): Int = snapTextSize(size + 2 * direction)

fun canStepTextSize(size: Int, direction: Int): Boolean = stepTextSize(size, direction) != snapTextSize(size)

fun themeModeFor(theme: OnboardingTheme): ThemeMode = when (theme) {
    OnboardingTheme.Night -> ThemeMode.Night
    OnboardingTheme.Day -> ThemeMode.Day
    OnboardingTheme.Eink -> ThemeMode.Eink
}

/** 18 is the app's default text size, which is a reader scale of 1.0. */
fun readerFontScale(textSize: Int): Double = textSize / 18.0

enum class DeviceClass { Phone, Tablet, Computer }

/** The "Add from your …" label (spec 6): the browser is a computer whatever its window width. */
fun deviceClassFor(kind: LayoutKind, isWeb: Boolean): DeviceClass = when {
    isWeb || kind == LayoutKind.Wide -> DeviceClass.Computer
    kind == LayoutKind.Tablet -> DeviceClass.Tablet
    else -> DeviceClass.Phone
}

/** Splits core text on `**` pairs into (text, bold) runs; an unpaired mark stays as plain text. */
fun boldRuns(text: String): List<Pair<String, Boolean>> {
    val parts = text.split("**")
    if (parts.size % 2 == 0) return if (text.isEmpty()) emptyList() else listOf(text to false)
    return parts.mapIndexedNotNull { i, part -> if (part.isEmpty()) null else part to (i % 2 == 1) }
}

/** Runs an optional step: an Exception is dropped so setup still ends; cancellation and fatal Errors go on. */
suspend fun bestEffort(step: suspend () -> Unit) {
    try {
        step()
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // The step is a nicety; a fatal Error still goes up.
    }
}

/** One press of Slower (-1) or Faster (+1): a quarter step, kept inside 0.5 to 3.0. */
fun stepSpeed(speed: Float, direction: Int): Float = snapSpeed(speed + 0.25f * direction)

fun canStepSpeed(speed: Float, direction: Int): Boolean = stepSpeed(speed, direction) != snapSpeed(speed)

/** The summary's Plan value: the plan's name from config, else its id; null when none was chosen. */
fun planLabel(planId: String?, plans: List<com.retro99.onboarding.domain.PaywallPlan>): String? =
    planId?.let { id -> plans.firstOrNull { it.id == id }?.name ?: id }

/** A purchase in flight holds the main button on the plan step only. */
fun planMainEnabled(step: com.retro99.onboarding.domain.StepId, purchase: com.retro99.onboarding.domain.PurchaseState): Boolean =
    step != com.retro99.onboarding.domain.StepId.Plan || com.retro99.onboarding.domain.PaywallPurchase.mainEnabled(purchase)

/** The header's "Skip setup" while a purchase is pending on the plan step (QA-BUG-2654). */
fun headerSkipEnabled(step: com.retro99.onboarding.domain.StepId, purchase: com.retro99.onboarding.domain.PurchaseState): Boolean =
    planMainEnabled(step, purchase)

/** True when a wrapped line starts inside a word (the char before it is neither a space nor a hyphen): "Frankenstei" / "n". */
fun breaksMidWord(text: String, lineStarts: List<Int>): Boolean =
    lineStarts.drop(1).any { it in 1..text.length && text[it - 1] != ' ' && text[it - 1] != '-' }

/** The next smaller tile title size in sp, or null at [floor] (11 sp, 13 sp in E-ink: spec 108 and 255). */
fun shrunkTitleSize(current: Float, floor: Float = 11f): Float? = (current - 1f).takeIf { it >= floor }

/** The books Parrot ships in `starter-library/` (see BundledStarterLibrary). */
internal val ALL_STARTER_FILES = setOf("pride-and-prejudice.epub", "frankenstein.epub", "the-adventures-of-sherlock-holmes.epub")

/**
 * After "Skip setup": the book the skip dialog named goes into the library through the shipped starter library. A setup
 * with no book adds none (an own book is decided before, by [starterToAdd]). A failure (it cannot be read or added) is swallowed:
 * the library opens anyway and keeps its empty state. True when the add reported success.
 */
internal suspend fun addStarterAfterSkip(
    library: com.retro99.books.domain.StarterLibrary, book: Variant?,
    /** Told the library id of the starter book once it is in (a book already there is not told again). */
    onBook: (String) -> Unit = {},
): Boolean {
    if (book == null) return false
    return try {
        library.add(skip = ALL_STARTER_FILES - book.starterFile(), onAdded = { _, id -> onBook(id) })
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
}

/** The classic a way out of setup puts in the library (null: none). An own book needs none; "Start reading" adds what the Ready step shows. */
internal fun starterToAdd(s: OnboardingState, startReading: Boolean): Variant? = when {
    s.ownBook != null -> null
    startReading -> s.book ?: s.variant
    else -> s.book
}

/** Home's setup card shows only when the library has a book to listen to. */
fun showsVoiceCard(bookTitle: String?): Boolean = bookTitle != null

/**
 * A skip or "Open my library" saved a starter book as owed but the app stopped before it went in: add it now and save that it is settled.
 * True when the add reported success. A failed add stays owed, so the next launch tries again. The save builds on [latest], read after
 * the add, because a voice download or a tip may have saved to the same state meanwhile.
 */
internal suspend fun finishOwedStarter(
    state: com.retro99.onboarding.domain.OnboardingState,
    library: com.retro99.books.domain.StarterLibrary,
    latest: () -> com.retro99.onboarding.domain.OnboardingState,
    save: (com.retro99.onboarding.domain.OnboardingState) -> Unit,
): Boolean {
    if (!(state.finished && state.starterPending)) return false
    val added = addStarterAfterSkip(library, state.book)
    if (added) save(latest().copy(starterPending = false))
    return added
}
