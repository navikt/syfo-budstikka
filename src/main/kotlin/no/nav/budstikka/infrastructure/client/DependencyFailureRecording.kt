package no.nav.budstikka.infrastructure.client

import io.ktor.client.plugins.api.Send
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import no.nav.budstikka.application.worker.recordDependencyFailure

/**
 * Records every failed outbound call (transport error or non-2xx status) on the lease-worker row
 * being processed, so new clients on the shared HttpClient are covered without extra code. A 5xx is
 * recorded with its code. A 4xx is recorded only as `4xx`: some exact codes are domain answers that
 * reveal facts about the person, such as Dokdist's 410 (recipient is dead). Only the host is
 * recorded, since paths and query strings can carry personal data. The response or exception reaches
 * the caller unchanged.
 */
val DependencyFailureRecording =
    createClientPlugin("DependencyFailureRecording") {
        on(Send) { request ->
            val host = request.url.host
            val call =
                try {
                    proceed(request)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    recordDependencyFailure(host, error.javaClass.simpleName)
                    throw error
                }
            val status = call.response.status
            if (!status.isSuccess()) {
                recordDependencyFailure(host, status.loggableOutcome())
            }
            call
        }
    }

private fun HttpStatusCode.loggableOutcome(): String = if (value in 400..499) "4xx" else value.toString()
