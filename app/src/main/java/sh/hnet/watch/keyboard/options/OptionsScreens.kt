package sh.hnet.watch.keyboard.options

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.AlertDialogDefaults
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.RadioButton
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.SwipeToDismissBox
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import androidx.wear.compose.navigation3.rememberSwipeDismissableSceneStrategy
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.launch
import sh.hnet.keyboard.learn.UserWord
import sh.hnet.watch.keyboard.KeyboardApplication
import sh.hnet.watch.keyboard.R
import sh.hnet.watch.keyboard.ime.SuggesterWords
import sh.hnet.watch.keyboard.ime.TextLayout
import sh.hnet.watch.keyboard.settings.Options

/** The options' screens (SPEC §8, owner's D9). */
sealed interface OptionsRoute {
    data object Main : OptionsRoute
    data object TextLayout : OptionsRoute
    data object LearnedWords : OptionsRoute
}

/** Back from a deeper screen; the first one stays, or two taps at once would leave the navigation with nothing to show, which ends the process with the keyboard in it (review). */
private fun SnapshotStateList<OptionsRoute>.back() {
    if (size > 1) removeAt(lastIndex)
}

/**
 * The options' navigation: Back is a swipe to the right (the watch's rule). Deeper screens are Wear's swipe-dismissable scenes; the first one closes the activity with its own swipe, revealing the app below (the window is translucent): on Android 11 Wear's scenes leave the first screen to the platform, which SecondOS doesn't run as a watch.
 */
@Composable
fun OptionsNav(backStack: SnapshotStateList<OptionsRoute>, app: KeyboardApplication, onFinish: () -> Unit) {
    val options by app.options.options.collectAsStateWithLifecycle(initialValue = null)
    val changes by app.learnedChanges.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val locale = LocalConfiguration.current.locales[0]
    val systemLanguage = remember(locale) { SuggesterWords.language(locale) }
    // The learned words as a list, again whenever they change (the keyboard learns in the same process)
    val words = remember(changes) { app.userWords.all().filter { it.learned } }
    AppScaffold {
        NavDisplay(
            backStack = backStack,
            onBack = { backStack.back() },
            sceneStrategies = listOf(rememberSwipeDismissableSceneStrategy()),
            entryProvider = entryProvider {
                entry<OptionsRoute.Main> {
                    SwipeToDismissBox(onDismissed = onFinish) { isBackground ->
                        // Behind the first screen while it's swiped away: the app below, through the translucent window
                        if (isBackground) return@SwipeToDismissBox
                        val current = options ?: return@SwipeToDismissBox
                        MainScreen(
                            options = current,
                            systemLanguage = systemLanguage,
                            learnedCount = words.size,
                            onTextLayout = { backStack.add(OptionsRoute.TextLayout) },
                            onGestures = { on -> scope.launch { app.options.setGestures(on) } },
                            onAutocorrect = { on -> scope.launch { app.options.setAutocorrect(on) } },
                            onKeyVibration = { on -> scope.launch { app.options.setKeyVibration(on) } },
                            onCapitals = { on -> scope.launch { app.options.setCapitals(on) } },
                            onPolishLetters = { on -> scope.launch { app.options.setPolishLetters(on) } },
                            onLearnedWords = { backStack.add(OptionsRoute.LearnedWords) },
                        )
                    }
                }
                entry<OptionsRoute.TextLayout> {
                    val current = options ?: return@entry
                    TextLayoutScreen(current.textLayout) { layout ->
                        scope.launch { app.options.setTextLayout(layout) }
                        backStack.back()
                    }
                }
                entry<OptionsRoute.LearnedWords> {
                    // Every word removed: nothing more to show here
                    if (words.isEmpty()) {
                        LaunchedEffect(Unit) { backStack.remove(OptionsRoute.LearnedWords) }
                        return@entry
                    }
                    LearnedWordsScreen(
                        words = words,
                        locale = locale,
                        onRemove = { word ->
                            app.userWords.remove(word.word, word.language)
                            app.saveLearned()
                        },
                        onRemoveAll = {
                            app.userWords.clear()
                            app.saveLearned()
                        },
                    )
                }
            },
        )
    }
}

/** The options' list (SPEC §8, K08; "Autocorrect" under gesture typing, owner): no "Languages" (the system's language, owner's D11), "Learned words" when there are some (D9). */
@Composable
private fun MainScreen(
    options: Options,
    systemLanguage: String,
    learnedCount: Int,
    onTextLayout: () -> Unit,
    onGestures: (Boolean) -> Unit,
    onAutocorrect: (Boolean) -> Unit,
    onKeyVibration: (Boolean) -> Unit,
    onCapitals: (Boolean) -> Unit,
    onPolishLetters: (Boolean) -> Unit,
    onLearnedWords: () -> Unit,
) {
    OptionsList(R.string.title_options) { spec ->
        item {
            Button(
                onClick = onTextLayout,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = SurfaceTransformation(spec),
                colors = ButtonDefaults.filledTonalButtonColors(),
                label = { Text(stringResource(R.string.label_text_layout)) },
                secondaryLabel = { Text(stringResource(layoutName(options.textLayout))) },
            )
        }
        item { Switch(options.gestures, onGestures, R.string.label_gesture_typing, null, spec) }
        item { Switch(options.autocorrect, onAutocorrect, R.string.label_autocorrect, null, spec) }
        item { Switch(options.keyVibration, onKeyVibration, R.string.label_key_vibration, null, spec) }
        item { Switch(options.capitals, onCapitals, R.string.label_capitals, R.string.label_capitals_desc, spec) }
        item { Switch(options.polishLetters(systemLanguage), onPolishLetters, R.string.label_polish_letters, R.string.label_polish_letters_desc, spec) }
        if (learnedCount > 0) {
            item {
                Button(
                    onClick = onLearnedWords,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    transformation = SurfaceTransformation(spec),
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    label = { Text(stringResource(R.string.label_learned_words)) },
                    secondaryLabel = { Text(pluralStringResource(R.plurals.label_learned_words_count, learnedCount, learnedCount)) },
                )
            }
        }
    }
}

/** An on/off row (K08). */
@Composable
private fun TransformingLazyColumnItemScope.Switch(checked: Boolean, onChange: (Boolean) -> Unit, @StringRes label: Int, @StringRes description: Int?, spec: TransformationSpec) {
    SwitchButton(
        checked = checked,
        onCheckedChange = onChange,
        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
        transformation = SurfaceTransformation(spec),
        label = { Text(stringResource(label)) },
        secondaryLabel = description?.let { { Text(stringResource(it)) } },
    )
}

/** The layout for text (K08): QWERTY with gestures, T9 with repeated taps; the same choice as the switch on the symbols page. */
@Composable
private fun TextLayoutScreen(current: TextLayout, onChoose: (TextLayout) -> Unit) {
    OptionsList(R.string.label_text_layout) { spec ->
        items(TextLayout.entries) { layout ->
            RadioButton(
                selected = layout == current,
                onSelect = { onChoose(layout) },
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = SurfaceTransformation(spec),
                label = { Text(stringResource(layoutName(layout))) },
                secondaryLabel = { Text(stringResource(if (layout == TextLayout.QWERTY) R.string.label_layout_qwerty_desc else R.string.label_layout_t9_desc)) },
            )
        }
    }
}

/**
 * The learned words (owner's D9): A–Z, under each language's name when there are words of more than one (learned before the system's language changed); a tap asks to remove the word, the last row removes them all.
 */
@Composable
private fun LearnedWordsScreen(words: List<UserWord>, locale: Locale, onRemove: (UserWord) -> Unit, onRemoveAll: () -> Unit) {
    var asked by remember { mutableStateOf<UserWord?>(null) }
    // The word the dialog names, kept while it fades out (review: the title emptied)
    var named by remember { mutableStateOf<UserWord?>(null) }
    var askedAll by rememberSaveable { mutableStateOf(false) }
    val collator = remember(locale) { Collator.getInstance(locale) }
    val languages = words.map { it.language }.distinct().sorted()
    OptionsList(R.string.label_learned_words) { spec ->
        for (language in languages) {
            if (languages.size > 1) {
                item {
                    ListHeader(modifier = Modifier.transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
                        Text(Locale.forLanguageTag(language).getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) })
                    }
                }
            }
            items(words.filter { it.language == language }.sortedWith { a, b -> collator.compare(a.word, b.word) }, key = { "${it.language}:${it.word}" }) { word ->
                Button(
                    onClick = {
                        asked = word
                        named = word
                    },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    transformation = SurfaceTransformation(spec),
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    label = { Text(word.word, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
            }
        }
        item {
            Button(
                onClick = { askedAll = true },
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = SurfaceTransformation(spec),
                colors = ButtonDefaults.filledTonalButtonColors(),
                label = { Text(stringResource(R.string.button_remove_all)) },
            )
        }
    }
    val word = asked
    AlertDialog(
        visible = word != null,
        onDismissRequest = { asked = null },
        title = { Text(stringResource(R.string.title_remove_word, named?.word.orEmpty())) },
        confirmButton = {
            AlertDialogDefaults.ConfirmButton(onClick = {
                word?.let(onRemove)
                asked = null
            })
        },
        dismissButton = { AlertDialogDefaults.DismissButton(onClick = { asked = null }) },
    )
    AlertDialog(
        visible = askedAll,
        onDismissRequest = { askedAll = false },
        title = { Text(stringResource(R.string.title_remove_all)) },
        confirmButton = {
            AlertDialogDefaults.ConfirmButton(onClick = {
                onRemoveAll()
                askedAll = false
            })
        },
        dismissButton = { AlertDialogDefaults.DismissButton(onClick = { askedAll = false }) },
    )
}

/** A screen's list: its header, then its rows (the launcher's detail lists). */
@Composable
private fun OptionsList(@StringRes title: Int, content: TransformingLazyColumnScope.(TransformationSpec) -> Unit) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ScreenScaffold(scrollState = state, contentPadding = roundListPadding(), timeText = { TimeText() }) { padding ->
            TransformingLazyColumn(state = state, contentPadding = padding) {
                item {
                    ListHeader(modifier = Modifier.transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
                        Text(stringResource(title))
                    }
                }
                content(spec)
            }
        }
    }
}

@StringRes
private fun layoutName(layout: TextLayout): Int = if (layout == TextLayout.QWERTY) R.string.label_layout_qwerty else R.string.label_layout_t9
