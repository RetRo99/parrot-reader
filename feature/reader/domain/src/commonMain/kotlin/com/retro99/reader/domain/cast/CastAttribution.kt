package com.retro99.reader.domain.cast

enum class AttributionSource { Rules, Llm, User }

/** Who speaks a quote, or nobody known. [characterId] null means "not sure": the quote gets the generic dialogue voice. */
data class Attribution(val characterId: Long?, val confidence: Double, val source: AttributionSource)

/** What an [Attributor] sees of one chapter. */
/** [narrator] is the person who tells the book as "I" ([CastNarrator]), 0 when nobody does or it is not known who. */
class CastChapter(val text: String, val quotes: List<CastQuote>, val characters: List<CastCharacter>, val mentions: List<CastMention>, val narrator: Long = 0)

/**
 * Finds who tells a book as "I", over all its chapters: the person the talk next to "I said" calls by name at least three times,
 * whom the narration never names. Two such people (Jake and Mr. Barnes) are one narrator under two names: the one called most.
 */
class CastNarrator {
    private val votes = HashMap<Long, Int>()
    private val narrated = HashMap<Long, Int>()

    fun add(text: String, characters: List<CastCharacter>) {
        val quotes = CastQuoteFinder.find(text)
        if (quotes.isNotEmpty()) CastTagEngine(CastChapter(text, quotes, characters, CastMentionFinder.find(text, characters))).narratorSigns(votes, narrated)
    }

    fun narrator(): Long = votes.filter { it.value >= MIN_CALLS && (narrated[it.key] ?: 0) == 0 }.maxByOrNull { it.value }?.key ?: 0

    /** For the evaluation: every person called by name beside "I said", with the times and the narration's mentions. */
    fun signs(): Map<Long, Pair<Int, Int>> = votes.mapValues { it.value to (narrated[it.key] ?: 0) }

    private companion object { const val MIN_CALLS = 3 }
}

/**
 * One way to name the speakers of a chapter's quotes: index of quote -> character id, absent when it has no answer.
 * The rules are one; the on-device LLM of phase B3 is another, and plugs in without touching the rest.
 */
interface Attributor {
    suspend fun attribute(chapter: CastChapter): Map<Int, Long>
}

/** One answer of the rules: who, by which rule, and how often that rule was right when measured (0..1). */
data class RuleAnswer(val characterId: Long, val rule: String, val confidence: Double)

/**
 * The rules that name a quote's speaker without a model. Each answer carries the rule that gave it and that rule's measured
 * share of right answers on annotated novels (docs/manual-qa-evidence/2026-11-14/feat-cast-attr/NOTES.md); an answer below
 * [minConfidence] is dropped, so the quote reads in the generic dialogue voice.
 * With [talk], quotes the rules leave unvoiced are also given to the person the conversation model ([CastTalk]) names, when that is
 * likely enough to be right; such an answer has the rule "talk".
 */
class SpeechTagRules(private val minConfidence: Double = MIN_CONFIDENCE, private val talk: Boolean = false) : Attributor {
    override suspend fun attribute(chapter: CastChapter): Map<Int, Long> = attributeNow(chapter)

    fun attributeNow(chapter: CastChapter): Map<Int, Long> = answers(chapter).mapValues { it.value.characterId }

    /** The answers sure enough to voice. */
    fun answers(chapter: CastChapter): Map<Int, RuleAnswer> {
        val engine = CastTagEngine(chapter)
        val all = engine.run()
        val sure = all.filterValues { it.confidence >= minConfidence }
        return if (talk) CastTalk.of(chapter, engine, all).answers() + sure else sure
    }

    /** Every answer the rules have, the unsure ones included. */
    fun scored(chapter: CastChapter): Map<Int, RuleAnswer> = CastTagEngine(chapter).run()

    companion object {
        const val MIN_CONFIDENCE = 0.9
    }
}

/**
 * How answers are combined. Without a model the explicit-tag rule alone decides. With a model, a quote is voiced only when
 * rules and model name the same person (measured: about 56 percent of quotes at about 89 percent right); when the model alone
 * answered, or they disagree, the quote is not voiced. A user's correction always wins.
 */
object AttributionPolicy {
    fun decide(rule: Long?, model: Long?, modelAvailable: Boolean, ruleConfidence: Double = CONF_RULE): Attribution? = when {
        !modelAvailable -> rule?.let { Attribution(it, ruleConfidence, AttributionSource.Rules) }
        rule != null && rule == model -> Attribution(rule, CONF_AGREE, AttributionSource.Llm)
        else -> null
    }

    fun combine(chapter: CastChapter, rules: Map<Int, Long>, models: Map<Int, Long>?, confidences: Map<Int, Double> = emptyMap()): List<Attribution?> =
        chapter.quotes.indices.map { decide(rules[it], models?.get(it), models != null, confidences[it] ?: CONF_RULE) }

    const val CONF_RULE = 0.9
    const val CONF_AGREE = 0.89
}
