package sh.hnet.watch.keyboard.options

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateListOf
import sh.hnet.watch.keyboard.KeyboardApplication
import sh.hnet.watch.keyboard.ui.KeyboardTheme

/**
 * The keyboard's options (SPEC §8): Android's settings activity of the input method (`android:settingsActivity`, owner's D8), which Settings opens from its "Klawiatura" row.
 */
class OptionsActivity : ComponentActivity() {
    private val backStack = mutableStateListOf<OptionsRoute>(OptionsRoute.Main)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as KeyboardApplication
        // The learned words, for their row and their list (the keyboard may not have read them yet)
        app.readLearned {}
        setContent {
            KeyboardTheme {
                OptionsNav(backStack = backStack, app = app, onFinish = ::finish)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // A word removed here is kept removed even if the keyboard closes no field before the process ends
        (application as KeyboardApplication).saveLearned()
    }
}
