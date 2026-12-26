package de.ckbaxter.frostock.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext

/**
 * Hält den Stand aktuell, solange die App im Vordergrund ist (Start und Stopp steuert AppRoot):
 * - beim Start (also auch bei jeder Rückkehr in die App) sofort ein Abruf von /sync,
 * - danach der Ereignisstrom (SSE): Bei jedem "changed"-Ereignis wird /sync abgerufen,
 * - zusätzlich jede Minute ein Abruf, falls der Ereignisstrom unbemerkt hängt.
 * Bricht der Strom ab, wird neu verbunden (Wartezeit wächst bei Fehlern bis 30 Sekunden).
 */
class SyncEngine(
    private val api: Api,
    private val store: Store,
) {
    private var job: Job? = null

    fun start(scope: CoroutineScope) {
        job?.cancel()
        job = scope.launch(Dispatchers.IO) {
            launch { pollFallback() }
            streamLoop()
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun streamLoop() {
        var failures = 0
        while (currentCoroutineContext().isActive) {
            try {
                store.sync()
                api.listen { store.sync() }
                failures = 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures++
            }
            // Bei Fehlern wächst die Wartezeit bis 30 Sekunden.
            delay((2_000L shl minOf(failures, 4)).coerceAtMost(30_000L))
        }
    }

    private suspend fun pollFallback() {
        while (currentCoroutineContext().isActive) {
            delay(60_000L)
            runCatching { store.sync() }
        }
    }
}
