package no.nav.budstikka.fakes

import no.nav.budstikka.application.delivery.ArbeidsgiverNotificationPublisher
import no.nav.budstikka.application.delivery.ArbeidsgiverNotificationRequest
import no.nav.budstikka.application.delivery.ArbeidsgiverNotificationResponse
import no.nav.budstikka.application.delivery.ArbeidsgiverNotificationTarget
import no.nav.budstikka.contract.Arbeidsgiveroppgavetilstand
import java.util.concurrent.CopyOnWriteArrayList

class FakeArbeidsgiverNotificationPublisher : ArbeidsgiverNotificationPublisher {
    val deletedRequests = CopyOnWriteArrayList<ArbeidsgiverNotificationTarget>()

    override suspend fun delete(target: ArbeidsgiverNotificationTarget): ArbeidsgiverNotificationResponse {
        deletedRequests += target
        return ArbeidsgiverNotificationResponse.Published
    }

    override suspend fun updateOppgave(
        target: ArbeidsgiverNotificationTarget,
        tilstand: Arbeidsgiveroppgavetilstand,
    ): ArbeidsgiverNotificationResponse = ArbeidsgiverNotificationResponse.Published

    private val publishedRequests = CopyOnWriteArrayList<ArbeidsgiverNotificationRequest>()

    val requests: List<ArbeidsgiverNotificationRequest>
        get() = publishedRequests.toList()

    override suspend fun publish(request: ArbeidsgiverNotificationRequest): ArbeidsgiverNotificationResponse {
        publishedRequests += request
        return ArbeidsgiverNotificationResponse.Published
    }
}
