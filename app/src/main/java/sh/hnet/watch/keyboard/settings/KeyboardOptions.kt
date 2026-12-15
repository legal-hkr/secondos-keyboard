package sh.hnet.watch.keyboard.settings

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import sh.hnet.watch.keyboard.ime.TextLayout

private val Context.options by preferencesDataStore("options")

/**
 * The keyboard's options (SPEC §8). Stage 1 stores one: the layout for text, which the switch on the symbols page chooses (SPEC §4.2); the others keep their defaults until the options screen (stage 2).
 */
class KeyboardOptions(private val context: Context) {
    val textLayout: Flow<TextLayout> = context.options.data.map { preferences ->
        preferences[TEXT_LAYOUT]?.let { name -> TextLayout.entries.firstOrNull { it.name == name } } ?: TextLayout.QWERTY
    }

    suspend fun setTextLayout(layout: TextLayout) {
        context.options.edit { it[TEXT_LAYOUT] = layout.name }
    }

    private companion object {
        val TEXT_LAYOUT = stringPreferencesKey("text_layout")
    }
}
