package no.nav.budstikka.infrastructure.client

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import no.nav.budstikka.application.logging.MdcKeys
import no.nav.budstikka.application.worker.AlreadyLoggedWorkerFailure
import no.nav.budstikka.application.worker.LeaseBudgetDrainer
import no.nav.budstikka.testsupport.renderedLogData
import no.nav.budstikka.testsupport.structuredFields
import org.slf4j.LoggerFactory
import java.net.ServerSocket
import kotlin.time.Duration.Companion.minutes

class DependencyFailureRecordingTest :
    FunSpec({
        test("row failure logs name each failed parallel call with exact 5xx and only the class of a 4xx") {
            val statuses =
                mapOf(
                    "pdl.test" to HttpStatusCode.OK,
                    "krr.test" to HttpStatusCode.ServiceUnavailable,
                    "texas.test" to HttpStatusCode.BadRequest,
                    "fager.test" to HttpStatusCode.NotFound,
                    // Dokdist's 410 means the recipient is dead; the exact code must never be logged.
                    "dokdist.test" to HttpStatusCode.Gone,
                )
            val client = clientResponding { host -> statuses.getValue(host) }

            val failures =
                drainOneAbortingItem {
                    coroutineScope {
                        statuses.keys
                            .map { host -> async { client.get("https://$host/person/$PRIVACY_CANARY?ident=$PRIVACY_CANARY") } }
                            .awaitAll()
                    }.forEach { check(it.status.isSuccess()) { "lookup failed" } }
                }

            failures.map { it.level }.shouldContainExactly(Level.WARN, Level.ERROR)
            failures.forAll {
                assertSoftly(it) {
                    structuredFields()[MdcKeys.FAILED_DEPENDENCIES]
                        .toString()
                        .split(",")
                        .shouldContainExactlyInAnyOrder("krr.test:503", "texas.test:4xx", "fager.test:4xx", "dokdist.test:4xx")
                    mdcPropertyMap[MdcKeys.EVENT_ID] shouldBe "event-1"
                    renderedLogData() shouldNotContain PRIVACY_CANARY
                    renderedLogData() shouldNotContain "410"
                }
            }
        }

        test("row failure logs name a real connection failure and keep the original exception") {
            val closedPort = ServerSocket(0).use { it.localPort }
            val client = HttpClient(CIO) { install(DependencyFailureRecording) }

            val failures = client.use { cio -> drainOneAbortingItem { cio.get("http://127.0.0.1:$closedPort/graphql") } }

            failures.forAll {
                val fields = it.structuredFields()
                assertSoftly {
                    fields[MdcKeys.ERROR_TYPE] shouldNotBe null
                    fields[MdcKeys.FAILED_DEPENDENCIES] shouldBe "127.0.0.1:${fields[MdcKeys.ERROR_TYPE]}"
                    it.mdcPropertyMap[MdcKeys.EVENT_ID] shouldBe "event-1"
                }
            }
        }
    })

private const val PRIVACY_CANARY = "privacy-canary"

private fun clientResponding(status: (String) -> HttpStatusCode): HttpClient =
    HttpClient(MockEngine { request -> respond("", status(request.url.host)) }) {
        install(DependencyFailureRecording)
    }

/** Drains one failing row with an abort threshold of one, returning its failure WARN and abort ERROR. */
internal suspend fun drainOneAbortingItem(
    eventId: String = "event-1",
    process: suspend () -> Unit,
): List<ILoggingEvent> {
    val logger = LoggerFactory.getLogger(LeaseBudgetDrainer::class.java) as Logger
    val appender = ListAppender<ILoggingEvent>().apply { start() }
    logger.addAppender(appender)
    try {
        shouldThrow<AlreadyLoggedWorkerFailure> {
            LeaseBudgetDrainer(leaseBudgetFraction = 0.8, maxConsecutiveItemFailures = 1).drain(
                leaseDuration = 5.minutes,
                eventId = { it },
                claim = { listOf(eventId) },
                process = { process() },
            )
        }
    } finally {
        logger.detachAppender(appender)
        appender.stop()
    }
    return appender.list.filter {
        it.mdcPropertyMap[MdcKeys.EVENT_ID] == eventId && it.structuredFields()["event_type"] in ROW_FAILURE_EVENTS
    }
}

private val ROW_FAILURE_EVENTS = setOf("worker.claimed_row.failed", "worker.batch_drain.aborted")
