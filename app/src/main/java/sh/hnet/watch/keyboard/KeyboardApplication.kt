package sh.hnet.watch.keyboard

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import sh.hnet.keyboard.learn.LearnedStore
import sh.hnet.keyboard.learn.UserWord
import sh.hnet.keyboard.learn.UserWords
import sh.hnet.watch.keyboard.settings.KeyboardOptions

/**
 * The process of the keyboard and its options screen: one set of learned words for both, so a word removed on the screen is gone from the keyboard at once (the phone keyboard's way). The keyboard isn't direct-boot aware: it runs after the first unlock only, so the learned words' file (credential-encrypted storage) can always be read.
 */
class KeyboardApplication : Application() {
    /** The options (SPEC §8), one DataStore for the process. */
    val options: KeyboardOptions by lazy { KeyboardOptions(this) }

    /** The learned words (owner's D6); empty until [readLearned] read them. */
    val userWords = UserWords().also { words -> words.onChange = { changes.value = words.changes } }

    /** The words' [UserWords.changes], for the options screen to follow the keyboard's learning. */
    private val changes = MutableStateFlow(0L)
    val learnedChanges: StateFlow<Long> get() = changes

    private val store by lazy { LearnedStore(this, LEARNED_FILE, UserWord.serializer()) }

    /** Reads and writes the file one at a time, in order (the phone keyboard's way). */
    private val storeThread: ExecutorService = Executors.newSingleThreadExecutor()
    private val mainThread = Handler(Looper.getMainLooper())

    /** Whether [userWords] holds the file's words: null until read, false when the file can't be read (then it's never written over). Main thread. */
    var learnedRead: Boolean? = null
        private set
    private val waiting = ArrayList<(Boolean) -> Unit>()
    private var saved = -1L

    /** Reads the learned words once for the process, off the main thread; [done] on the main thread with whether they are there. */
    fun readLearned(done: (Boolean) -> Unit) {
        if (learnedRead == true) return done(true)
        waiting += done
        if (waiting.size > 1) return
        storeThread.execute {
            val words = store.read()
            mainThread.post {
                if (words != null && learnedRead != true) {
                    userWords.replace(words)
                    saved = userWords.changes
                }
                val read = learnedRead == true || words != null
                learnedRead = read
                waiting.toList().forEach { it(read) }
                waiting.clear()
            }
        }
    }

    /** Saves the learned words where they changed since the last save, once they were read. Main thread. */
    fun saveLearned() {
        if (learnedRead != true) return
        val now = userWords.changes
        if (now == saved) return
        saved = now
        val list = userWords.all()
        storeThread.execute {
            if (!store.write(list)) {
                Log.e(TAG, "Learned words can't be saved")
                mainThread.post { if (saved == now) saved = -1 }
            }
        }
    }

    private companion object {
        const val TAG = "Keyboard"
        const val LEARNED_FILE = "learned_words.json"
    }
}
