package sh.hnet.watch.keyboard.settings

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import sh.hnet.watch.keyboard.ime.TextLayout

/** A damaged file starts over with the defaults (the phone keyboard's way): the watch's only keyboard must start. */
private val Context.options by preferencesDataStore("options", corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() })

/**
 * The keyboard's options (SPEC §8; autocorrect: owner, 15 Dec 2026, as the phone keyboard's), as the keyboard reads them when a field opens. No "Languages": the dictionary is the system language's (owner's D11). [polishLetters] unset follows the system language.
 */
data class Options(
    val textLayout: TextLayout = TextLayout.QWERTY,
    val gestures: Boolean = true,
    val autocorrect: Boolean = true,
    val keyVibration: Boolean = true,
    val capitals: Boolean = true,
    val polishLetters: Boolean? = null,
) {
    /** "Polskie litery" in T9 as it applies: the user's choice, else on when the system's language is Polish (SPEC §8). */
    fun polishLetters(systemLanguage: String): Boolean = polishLetters ?: (systemLanguage == "pl")
}

/** The options in DataStore; a change shows at the next opening of the keyboard (SPEC §8). */
class KeyboardOptions(private val context: Context) {
    /** The options; a file that can't be read gives the defaults (only if nothing was read yet) and is read again a while later, so a collector keeps following (the phone keyboard's way). */
    val options: Flow<Options> = flow {
        var delivered = false
        emitAll(
            context.options.data.onEach { delivered = true }.retryWhen { cause, attempt ->
                if (cause !is IOException) return@retryWhen false
                if (!delivered) {
                    delivered = true
                    emit(emptyPreferences())
                }
                delay(minOf(RETRY_MS shl attempt.coerceAtMost(6L).toInt(), RETRY_MAX_MS))
                true
            },
        )
    }.map(::read)

    suspend fun setTextLayout(layout: TextLayout) = set { it[TEXT_LAYOUT] = layout.name }

    suspend fun setGestures(on: Boolean) = set { it[GESTURES] = on }

    suspend fun setAutocorrect(on: Boolean) = set { it[AUTOCORRECT] = on }

    suspend fun setKeyVibration(on: Boolean) = set { it[KEY_VIBRATION] = on }

    suspend fun setCapitals(on: Boolean) = set { it[CAPITALS] = on }

    suspend fun setPolishLetters(on: Boolean) = set { it[POLISH_LETTERS] = on }

    /** A change that can't be written (a full disk) is lost, not a crash (the phone keyboard's way). */
    private suspend fun set(change: suspend (MutablePreferences) -> Unit) {
        try {
            context.options.edit(change)
        } catch (_: IOException) {
            // Nothing stored: the option shows as it was
        }
    }

    private companion object {
        const val RETRY_MS = 1000L
        const val RETRY_MAX_MS = 60_000L

        val TEXT_LAYOUT = stringPreferencesKey("text_layout")
        val GESTURES = booleanPreferencesKey("gestures")
        val AUTOCORRECT = booleanPreferencesKey("autocorrect")
        val KEY_VIBRATION = booleanPreferencesKey("key_vibration")
        val CAPITALS = booleanPreferencesKey("capitals")
        val POLISH_LETTERS = booleanPreferencesKey("polish_letters")

        fun read(preferences: Preferences): Options {
            val defaults = Options()
            return Options(
                textLayout = preferences[TEXT_LAYOUT]?.let { name -> TextLayout.entries.firstOrNull { it.name == name } } ?: defaults.textLayout,
                gestures = preferences[GESTURES] ?: defaults.gestures,
                autocorrect = preferences[AUTOCORRECT] ?: defaults.autocorrect,
                keyVibration = preferences[KEY_VIBRATION] ?: defaults.keyVibration,
                capitals = preferences[CAPITALS] ?: defaults.capitals,
                polishLetters = preferences[POLISH_LETTERS],
            )
        }
    }
}
