package no.nav.budstikka.application.delivery

import kotlinx.coroutines.slf4j.MDCContext
import kotlinx.coroutines.withContext
import no.nav.budstikka.application.logging.ApplicationMdc
import no.nav.budstikka.application.logging.MdcKeys
import no.nav.budstikka.application.logging.applicationLogger
import no.nav.budstikka.application.logging.referenceForLogging
import no.nav.budstikka.application.port.ClaimedDelivery
import no.nav.budstikka.application.port.DeliveryRepository
import no.nav.budstikka.application.worker.LeaseBudgetDrainer
import no.nav.budstikka.application.worker.LeaseDrainConfig
import no.nav.budstikka.domain.decision.Channel
import no.nav.budstikka.domain.decision.closedSendingWindow
import kotlin.time.Clock

class DeliveryWorker(
    private val repository: DeliveryRepository,
    private val handlers: Map<Channel, ChannelHandler>,
    private val drainer: LeaseBudgetDrainer,
    private val config: LeaseDrainConfig,
    private val metrics: DeliveryMetrics,
    private val clock: Clock = Clock.System,
) {
    private val logger = applicationLogger(DeliveryWorker::class.java)

    suspend fun runOnce() {
        drainer.drain(
            leaseDuration = config.leaseDuration,
            eventId = { it.inboxEventId?.toString() ?: it.id.toString() },
            failureFields = { it.failureFields() },
            claim = {
                repository
                    .claim(config.batchSize, config.leaseDuration, config.maxAttempts, handlers.keys)
                    .also { claimed ->
                        if (claimed.isEmpty()) metrics.emptyPoll() else metrics.claimed(claimed.size)
                    }
            },
            process = { dispatch(it) },
        )
    }

    private val ClaimedDelivery.logReference: String?
        get() = channel.referenceForLogging(reference)

    private fun ClaimedDelivery.failureFields() =
        mapOf(
            MdcKeys.DELIVERY_ID to id.toString(),
            MdcKeys.DELIVERY_CHANNEL to channel.toString(),
            MdcKeys.REFERENCE to logReference,
            MdcKeys.HANDLER to (handlers[channel]?.javaClass?.simpleName ?: "missing"),
        )

    private fun ClaimedDelivery.logFields(): Map<String, Any> =
        buildMap {
            put(MdcKeys.EVENT_ID, (inboxEventId ?: id).toString())
            put(MdcKeys.DELIVERY_ID, id.toString())
            logReference?.let { put(MdcKeys.REFERENCE, it) }
        }

    private suspend fun dispatch(delivery: ClaimedDelivery) {
        // Keep delivery fields on MDC through suspend points during dispatch.
        ApplicationMdc.putCloseable(MdcKeys.DELIVERY_CHANNEL, delivery.channel.toString()).use {
            val referenceContext = delivery.logReference?.let { ApplicationMdc.putCloseable(MdcKeys.REFERENCE, it) }
            referenceContext.use {
                withContext(MDCContext()) {
                    dispatchToHandler(delivery)
                }
            }
        }
    }

    private suspend fun dispatchToHandler(delivery: ClaimedDelivery) {
        val handler = handlers[delivery.channel]
        if (handler == null) {
            // Leave row CLAIMED for lease reclaim instead of forcing terminal failure. A missing
            // handler is a configuration error, not poison data, so it must not spend an attempt.
            logger.event(DeliveryLogEvents.handlerMissing)
            return
        }
        val closed = delivery.payload.closedSendingWindow(clock.now())
        if (closed != null) {
            if (repository.postponeUntil(delivery.claim, closed.opensAt)) {
                metrics.postponed(delivery.channel)
            } else {
                metrics.claimLost(delivery.channel)
            }
            return
        }
        if (!repository.beginAttempt(delivery.claim, config.maxAttempts)) {
            // A peer reclaimed or terminated the row, or the poison gate owns its spent attempts.
            logger.event(DeliveryLogEvents.claimSkipped)
            return
        }
        when (val outcome = handler.handle(delivery)) {
            DeliveryOutcome.Sent -> markSent(delivery)
            is DeliveryOutcome.Failed -> markFailed(delivery, outcome.reason)
        }
    }

    private suspend fun markSent(delivery: ClaimedDelivery) {
        if (repository.markSent(delivery.claim)) {
            metrics.sent(delivery.channel)
            logger.info("Delivery sent successfully", delivery.logFields())
        } else {
            metrics.claimLost(delivery.channel)
            logger.event(DeliveryLogEvents.sentTransitionFailed)
        }
    }

    private suspend fun markFailed(
        delivery: ClaimedDelivery,
        reason: String,
    ) {
        if (repository.markFailed(delivery.claim, reason)) {
            metrics.failed(delivery.channel)
            logger.event(
                DeliveryLogEvents.markedFailed,
                DeliveryFailureContext(
                    eventId = (delivery.inboxEventId ?: delivery.id).toString(),
                    deliveryId = delivery.id.toString(),
                    reference = delivery.logReference,
                    reason = reason,
                ),
            )
        } else {
            metrics.claimLost(delivery.channel)
            logger.event(DeliveryLogEvents.failedTransitionFailed)
        }
    }
}
