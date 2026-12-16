package no.nav.budstikka.application.logging

import io.ktor.server.application.Application
import io.ktor.server.application.log
import no.nav.budstikka.contract.ArbeidsgiveroppgaveUpdate
import no.nav.budstikka.contract.ArbeidsgivervarselCreate
import no.nav.budstikka.contract.ArbeidsgivervarselInactivate
import no.nav.budstikka.contract.Dispatch
import no.nav.budstikka.domain.decision.Channel
import no.nav.esyfo.observability.ApplicationLogger
import no.nav.esyfo.observability.createLogger
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.slf4j.event.Level

internal typealias ApplicationLogLevel = Level
internal typealias ApplicationMdc = MDC

internal fun applicationLogger(owner: Class<*>): ApplicationLogger = createLogger(LoggerFactory.getLogger(owner))

internal fun applicationLogger(name: String): ApplicationLogger = createLogger(LoggerFactory.getLogger(name))

internal fun Application.applicationLogger(): ApplicationLogger = createLogger(log)

/** Before Decision we only know the message type, not the delivery channel. */
internal fun Dispatch.referenceForLogging(): String? =
    when (content) {
        is ArbeidsgivervarselCreate, is ArbeidsgivervarselInactivate, is ArbeidsgiveroppgaveUpdate -> null
        else -> reference
    }

internal fun Channel.referenceForLogging(reference: String): String? = reference.takeUnless { this == Channel.ARBEIDSGIVERVARSEL }
