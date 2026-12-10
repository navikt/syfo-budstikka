package no.nav.budstikka.application.worker

import kotlinx.coroutines.currentCoroutineContext
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Collects failed downstream calls made while one claimed row is processed, so the row's failure log
 * can name them. Lives in the coroutine context, so parallel child coroutines (such as concurrent
 * gates) record into the same instance. Entries must stay free of personal data: a dependency name
 * and an outcome such as an HTTP status or an exception type, never a URL path, body or message.
 */
internal class DependencyFailures : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<DependencyFailures>

    private val failures = ConcurrentLinkedQueue<String>()

    fun record(
        dependency: String,
        outcome: String,
    ) {
        failures += "$dependency:$outcome"
    }

    fun summary(): String? = failures.distinct().joinToString(",").ifEmpty { null }
}

/** Records a failed downstream call on the row being processed; a no-op outside a lease worker. */
suspend fun recordDependencyFailure(
    dependency: String,
    outcome: String,
) {
    currentCoroutineContext()[DependencyFailures]?.record(dependency, outcome)
}
