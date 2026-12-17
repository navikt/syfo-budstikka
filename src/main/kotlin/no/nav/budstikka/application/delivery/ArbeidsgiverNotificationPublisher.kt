package no.nav.budstikka.application.delivery

import no.nav.budstikka.contract.ArbeidsgiverMeldingstype
import no.nav.budstikka.contract.Arbeidsgiveroppgavetilstand
import no.nav.budstikka.contract.PersonIdentifier
import kotlin.time.Instant

data class ArbeidsgiverNotificationRequest(
    val virksomhetsnummer: String,
    val eksternId: String,
    val correlationId: String,
    val grupperingsid: String?,
    val tag: String,
    val tekst: String,
    val lenke: String,
    val recipient: ArbeidsgiverNotificationRecipient,
    val meldingstype: ArbeidsgiverMeldingstype,
    val visibleUntil: Instant?,
) {
    override fun toString(): String =
        "ArbeidsgiverNotificationRequest(meldingstype=$meldingstype, " +
            "hasGrupperingsid=${grupperingsid != null}, recipient=$recipient)"
}

/** The original notification's identity and the correlation id of the operation targeting it. */
data class ArbeidsgiverNotificationTarget(
    val eksternId: String,
    val tag: String,
    val correlationId: String,
) {
    override fun toString(): String = "ArbeidsgiverNotificationTarget()"
}

sealed interface ArbeidsgiverNotificationRecipient {
    data class AltinnRessurs(
        val resource: String,
        val externalVarsling: AltinnExternalVarsling? = null,
    ) : ArbeidsgiverNotificationRecipient {
        override fun toString(): String = "AltinnRessurs(hasExternalVarsling=${externalVarsling != null})"
    }

    data class NarmesteLeder(
        val narmesteLederFnr: PersonIdentifier,
        val ansattFnr: PersonIdentifier,
        val externalVarsling: NarmesteLederExternalVarsling? = null,
    ) : ArbeidsgiverNotificationRecipient {
        override fun toString(): String = "NarmesteLeder(hasExternalVarsling=${externalVarsling != null})"
    }
}

data class AltinnExternalVarsling(
    val epostTittel: String,
    val epostHtmlBody: String,
    val smsTekst: String,
) {
    override fun toString(): String = "AltinnExternalVarsling()"
}

data class NarmesteLederExternalVarsling(
    val epostTittel: String,
    val epostHtmlBody: String,
    val epostadresser: List<String>,
) {
    override fun toString(): String = "NarmesteLederExternalVarsling()"
}

sealed interface ArbeidsgiverNotificationResponse {
    /** Includes an already absent target and expiry of an already completed task. */
    data object Published : ArbeidsgiverNotificationResponse

    data class Rejected(
        val reason: String,
    ) : ArbeidsgiverNotificationResponse

    /**
     * An object the request depends on does not exist downstream yet, for example a sak that is
     * still being created. Retrying later may succeed.
     */
    data class NotYetAvailable(
        val reason: String,
    ) : ArbeidsgiverNotificationResponse

    /** The sak key belonged to a sak that has been deleted downstream; it can never be used again. */
    data class SakDeleted(
        val reason: String,
    ) : ArbeidsgiverNotificationResponse
}

interface ArbeidsgiverNotificationPublisher {
    suspend fun publish(request: ArbeidsgiverNotificationRequest): ArbeidsgiverNotificationResponse

    suspend fun delete(target: ArbeidsgiverNotificationTarget): ArbeidsgiverNotificationResponse

    suspend fun updateOppgave(
        target: ArbeidsgiverNotificationTarget,
        tilstand: Arbeidsgiveroppgavetilstand,
    ): ArbeidsgiverNotificationResponse
}
