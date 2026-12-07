package com.amrai.util.coroutines

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.runInEdt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.function.Consumer
import java.util.function.Supplier

/**
 * Runs a (possibly suspend) [loader] on a background dispatcher and delivers its result on the EDT.
 * Bound to a form's lifecycle: once [dispose] is called the loader cannot complete the callback,
 * so an abandoned settings form is never touched by an in-flight lookup.
 *
 * Intended for Java Swing forms that cannot easily use coroutines directly.
 */
class AsyncUiLoader : Disposable {

    private val scope = DisposableCoroutineScope(EdtDispatchers.NonModal)

    fun <T> loadAsync(loader: Supplier<T>, onLoaded: Consumer<T>) {
        scope.launch {
            val value = withContext(Dispatchers.IO) { loader.get() }
            runInEdt { onLoaded.accept(value) }
        }
    }

    override fun dispose() = scope.dispose()
}
