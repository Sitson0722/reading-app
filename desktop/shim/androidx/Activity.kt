@file:Suppress("UNUSED_PARAMETER")

package androidx.activity.compose

import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Esc 键对应的返回栈，后登记的先处理。 */
object BackStack {
    internal class Entry(var enabled: Boolean, var run: () -> Unit)
    internal val entries = mutableStateListOf<Entry>()

    fun back(): Boolean {
        val e = entries.lastOrNull { it.enabled } ?: return false
        e.run()
        return true
    }
}

@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val e = remember { BackStack.Entry(enabled, onBack) }
    e.enabled = enabled
    e.run = onBack
    DisposableEffect(Unit) { BackStack.entries.add(e); onDispose { BackStack.entries.remove(e) } }
}

class Launcher<I>(private val go: (I) -> Unit) { fun launch(i: I) = go(i) }

@Composable
fun <I, O> rememberLauncherForActivityResult(contract: ActivityResultContract<I, O>, onResult: (O) -> Unit): Launcher<I> {
    val scope = rememberCoroutineScope()
    val done by rememberUpdatedState(onResult)
    return remember { Launcher { i -> scope.launch { done(withContext(Dispatchers.IO) { contract.run(i) }) } } }
}
