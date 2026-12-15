package sh.hnet.watch.keyboard.ime

import java.util.Locale
import sh.hnet.keyboard.glide.GlideKeys
import sh.hnet.keyboard.glide.GlidePoint
import sh.hnet.keyboard.layout.KeyBox
import sh.hnet.keyboard.learn.UserWords
import sh.hnet.keyboard.suggest.Source
import sh.hnet.keyboard.suggest.SuggestOptions
import sh.hnet.keyboard.suggest.Suggester

/** What a word typed by taps becomes at its end (SPEC §3.2, owner's D5): the correction space puts in (null: kept as typed) and the other candidates. */
data class Correction(val word: String?, val alternatives: List<String>)

/** The keyboard's words (SPEC §7): corrections for tapped words and words for gestures, from the phone keyboard's engine. */
interface Words {
    /** The gesture lexicon is built: gestures can start. */
    val glideReady: Boolean

    /** The dictionary's language (the learned words are kept by it). */
    val language: String

    /** [personal]: the learned words are offered and never corrected away (not in passwords or no-learning fields, SPEC §7). */
    fun correct(typed: String, previous: List<String>, context: String?, personal: Boolean): Correction

    /** The words a gesture through [points] (dp on the circle) may mean, the likeliest first; [personal] as for [correct]. */
    fun glide(points: List<Pair<Float, Float>>, previous: List<String>, context: String?, personal: Boolean): List<String>

    /** [word] is the dictionary's (learned words aside): such a word is never learned (the phone keyboard's rule). */
    fun isDictionaryWord(word: String): Boolean
}

/**
 * [Words] over the phone keyboard's [Suggester] (SPEC §7): its dictionary of the system's language and the learned words ([userWords], owner's D6), gestures over the watch's QWERTY ([letters], dp).
 */
class SuggesterWords(source: Source, locale: Locale, letters: List<KeyBox>, userWords: UserWords?) : Words {
    private val units = GlideKeys.units(letters) ?: (1f to 1f)
    private val keys = GlideKeys.of(letters, units.first, units.second)
    private val suggester = Suggester(listOf(source), locale, userWords = userWords, glideKeys = keys, glideWords = GLIDE_LEXICON)

    override val language: String = source.language

    @Volatile
    override var glideReady = false
        private set

    /** Builds the gesture lexicon (off the main thread, SPEC §7): until then a slide over the letters is taps. */
    fun prepare() {
        // Only a lexicon that was built and kept: out of memory, gestures wait for the next field (review)
        glideReady = suggester.prepareGlide()
    }

    /** Drops the gesture lexicon (memory pressure); [prepare] builds it again. */
    fun release() {
        glideReady = false
        suggester.releaseGlides()
    }

    override fun correct(typed: String, previous: List<String>, context: String?, personal: Boolean): Correction {
        val suggestions = suggester.suggest(typed, previous, options(personal), context)
        val others = listOfNotNull(suggestions.left?.word, suggestions.middle?.word, suggestions.right?.word)
        return Correction(suggestions.correction, others)
    }

    override fun glide(points: List<Pair<Float, Float>>, previous: List<String>, context: String?, personal: Boolean): List<String> {
        if (!glideReady) return emptyList()
        val glide = points.map { (x, y) -> GlidePoint(x / units.first, y / units.second) }
        return suggester.glide(glide, context, options(personal), previous, limit = GLIDE_WORDS, keys = keys)
    }

    override fun isDictionaryWord(word: String): Boolean = suggester.isWord(word, learned = false)

    /** Autocorrect on (D5); the learned words where they're [personal]. */
    private fun options(personal: Boolean) = SuggestOptions(autocorrect = true, learned = personal)

    companion object {
        /** The gesture's word and three more for the candidates' panel (SPEC §3.2: 2 × 2). */
        const val GLIDE_WORDS = 5

        /** The most frequent words a gesture can give (owner's D3: a reasonable size; measured on the watch). */
        const val GLIDE_LEXICON = 50_000

        /** The system's language among the keyboard's: Polish, else English (SPEC §7). */
        fun language(locale: Locale): String = if (locale.language == "pl") "pl" else "en"
    }
}
