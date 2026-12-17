package no.nav.budstikka.application.inbox

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf
import io.ktor.server.application.Application
import io.ktor.server.plugins.di.dependencies
import io.ktor.server.testing.TestApplication
import io.ktor.server.testing.testApplication
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import no.nav.budstikka.application.delivery.DocumentDistributor
import no.nav.budstikka.application.logging.MdcKeys
import no.nav.budstikka.application.port.ClaimToken
import no.nav.budstikka.application.port.ClaimedDelivery
import no.nav.budstikka.application.port.ClaimedInboxMessage
import no.nav.budstikka.application.port.DeliveryClaim
import no.nav.budstikka.application.port.DeliveryRepository
import no.nav.budstikka.application.port.InboxClaim
import no.nav.budstikka.application.port.InboxMessage
import no.nav.budstikka.application.port.InboxMessageRepository
import no.nav.budstikka.application.port.OrderedCommand
import no.nav.budstikka.application.worker.LeaseBudgetDrainer
import no.nav.budstikka.application.worker.LeaseDrainConfig
import no.nav.budstikka.bootstrap.gateModule
import no.nav.budstikka.contract.ArbeidsgiveroppgaveUpdate
import no.nav.budstikka.contract.Arbeidsgiveroppgavetilstand
import no.nav.budstikka.contract.ArbeidsgivervarselCreate
import no.nav.budstikka.contract.ArbeidsgivervarselInactivate
import no.nav.budstikka.contract.BrukervarselCreate
import no.nav.budstikka.contract.Dispatch
import no.nav.budstikka.contract.MicrofrontendDisable
import no.nav.budstikka.contract.MicrofrontendEnable
import no.nav.budstikka.contract.NarmesteLeder
import no.nav.budstikka.contract.Sakstype
import no.nav.budstikka.contract.SendingWindow
import no.nav.budstikka.contract.Varseltype
import no.nav.budstikka.domain.decision.Channel
import no.nav.budstikka.domain.decision.DeathGate
import no.nav.budstikka.domain.decision.DeathLookup
import no.nav.budstikka.domain.decision.Decision
import no.nav.budstikka.domain.decision.DecisionProcess
import no.nav.budstikka.domain.decision.DecisionRule
import no.nav.budstikka.domain.decision.DeliveryDraft
import no.nav.budstikka.domain.decision.DropReason
import no.nav.budstikka.domain.decision.Operation
import no.nav.budstikka.domain.decision.OrderingKey
import no.nav.budstikka.domain.decision.ReservationLookup
import no.nav.budstikka.domain.decision.SendingWindowGate
import no.nav.budstikka.domain.foundation.calendar.NorwegianRodeDager
import no.nav.budstikka.fakes.FakeDeathLookup
import no.nav.budstikka.fakes.FakeDocumentDistributor
import no.nav.budstikka.fakes.FakeReservationLookup
import no.nav.budstikka.fakes.FakeTransactionRunner
import no.nav.budstikka.fakes.RecordingInboxMetrics
import no.nav.budstikka.fakes.TEST_ORGNUMMER
import no.nav.budstikka.fakes.TEST_SYKMELDT
import no.nav.budstikka.fakes.deadLookupFor
import no.nav.budstikka.fakes.inboxMessage
import no.nav.budstikka.infrastructure.MutableClock
import no.nav.budstikka.infrastructure.worker.BackgroundLoop
import no.nav.budstikka.testsupport.renderedLogData
import no.nav.budstikka.testsupport.structuredFields
import org.slf4j.LoggerFactory
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val osloTz = TimeZone.of("Europe/Oslo")

fun Application.configureTestDeps() {
    dependencies {
        provide<DeathLookup> {
            FakeDeathLookup()
        }
        provide<DocumentDistributor> {
            FakeDocumentDistributor()
        }
        provide<ReservationLookup> {
            FakeReservationLookup()
        }

        gateModule()
    }
}

class InboxMessageWorkerTest :
    FunSpec({
        lateinit var testApplication: TestApplication
        lateinit var application: Application
        lateinit var decisionProcess: DecisionProcess

        beforeSpec {
            testApplication =
                TestApplication {
                    application {
                        configureTestDeps()
                        application = this
                    }
                }

            testApplication.start()

            // resolve the decision rules from the application DI context to mitigate
            // forgetting any rules in production code. This ensures that the test uses the same rules as the application.
            val rules = application.dependencies.resolve<List<DecisionRule>>()
            decisionProcess = DecisionProcess(rules)
        }

        afterSpec {
            testApplication.stop()
        }

        test("runOnce marks claimed messages processed") {
            val eventId = UUID.fromString("00000000-0000-0000-0000-000000000001")
            val repository =
                PollingInboxMessageRepository(
                    messages = listOf(inboxMessage(eventId)),
                )
            val worker = workerWith(repository, batchSize = 10, decisionProcess = decisionProcess)

            worker.runOnce()

            repository.lastPollLimit shouldBe 10
            repository.processedEventIds.shouldContainExactly(eventId)
            repository.failedMessages.shouldBeEmpty()
        }

        test("inbox logging keeps correlation but omits the reference throughout an arbeidsgivervarsel lifecycle") {
            val eventId = UUID.fromString("00000000-0000-0000-0000-000000000010")
            val reference = "synthetic-employer-reference"
            val employerMessages =
                listOf(
                    ArbeidsgivervarselCreate(
                        TEST_ORGNUMMER,
                        NarmesteLeder(TEST_SYKMELDT),
                        text = "Synthetic task",
                        sakstype = Sakstype.DIALOGMOTE,
                        sendingWindow = SendingWindow.ONGOING,
                    ),
                    ArbeidsgiveroppgaveUpdate(TEST_ORGNUMMER, Sakstype.DIALOGMOTE, Arbeidsgiveroppgavetilstand.UTFOERT),
                    ArbeidsgivervarselInactivate(reference, TEST_ORGNUMMER, Sakstype.DIALOGMOTE),
                ).map { inboxMessage(reference = reference, content = it) }
            val repository =
                PollingInboxMessageRepository(
                    messages = listOf(inboxMessage(eventId, reference = "ref-1")) + employerMessages,
                )

            val logbackLogger = LoggerFactory.getLogger(InboxMessageWorker::class.java) as Logger
            val appender = ListAppender<ILoggingEvent>().apply { start() }
            logbackLogger.addAppender(appender)
            try {
                workerWith(repository, decisionProcess = decisionProcess).runOnce()
            } finally {
                logbackLogger.detachAppender(appender)
                appender.stop()
            }

            val logs = appender.list.filter { it.formattedMessage.contains("Inbox message processed") }
            employerMessages.forEach { message ->
                val log = logs.single { it.mdcPropertyMap[MdcKeys.EVENT_ID] == message.eventId.toString() }
                log.mdcPropertyMap.containsKey(MdcKeys.REFERENCE) shouldBe false
                log.renderedLogData() shouldNotContain reference
            }
            with(logs.single { it.mdcPropertyMap[MdcKeys.EVENT_ID] == eventId.toString() }) {
                level shouldBe Level.INFO
                val fields = structuredFields()
                fields[MdcKeys.RESULT] shouldBe "PROCESSED"
                fields[MdcKeys.DELIVERY_COUNT] shouldBe 1
                mdcPropertyMap[MdcKeys.EVENT_ID] shouldBe eventId.toString()
                mdcPropertyMap[MdcKeys.REFERENCE] shouldBe "ref-1"
            }
        }

        test("runOnce records inbox metrics for processed outcomes") {
            val eventId1 = UUID.fromString("00000000-0000-0000-0000-000000000003")
            val eventId2 = UUID.fromString("00000000-0000-0000-0000-000000000004")
            val repository =
                PollingInboxMessageRepository(
                    messages = listOf(inboxMessage(eventId1), inboxMessage(eventId2)),
                )
            val metrics = RecordingInboxMetrics()

            workerWith(repository, metrics = metrics, decisionProcess = decisionProcess).runOnce()

            metrics.claimedCount.get() shouldBe 2
            metrics.processedCount.get() shouldBe 2
            metrics.failedCount.get() shouldBe 0
            metrics.emptyPollCount.get() shouldBe 0
        }

        test("the application's rules decide an enable whose visibleUntil has passed as a disable") {
            val enable = MicrofrontendEnable(TEST_SYKMELDT, "syfo-dialog", visibleUntil = Clock.System.now() - 1.days)

            val decision = decisionProcess.process(Dispatch("ref", enable)).shouldBeInstanceOf<Decision.Processed>()

            decision.deliveries.map { it.operation to it.content } shouldContainExactly
                listOf(Operation.INACTIVATE to MicrofrontendDisable(TEST_SYKMELDT, "syfo-dialog"))
        }

        test("runOnce counts and warns when a scheduled disable is capped at the retention horizon") {
            val eventId = UUID.fromString("00000000-0000-0000-0000-000000000012")
            val enable =
                MicrofrontendEnable(
                    personIdentifier = TEST_SYKMELDT,
                    microfrontendId = "syfo-dialog",
                    visibleUntil = Clock.System.now() + 400.days,
                )
            val repository = PollingInboxMessageRepository(messages = listOf(inboxMessage(eventId, content = enable)))
            val metrics = RecordingInboxMetrics()
            val logbackLogger = LoggerFactory.getLogger(InboxMessageWorker::class.java) as Logger
            val appender = ListAppender<ILoggingEvent>().apply { start() }

            logbackLogger.addAppender(appender)
            try {
                workerWith(repository, metrics = metrics, decisionProcess = decisionProcess).runOnce()
            } finally {
                logbackLogger.detachAppender(appender)
                appender.stop()
            }

            metrics.processedCount.get() shouldBe 1
            metrics.scheduledDisableCappedCount.get() shouldBe 1
            with(appender.list.single { it.level == Level.WARN }) {
                formattedMessage shouldContain "disable scheduled at the horizon"
                formattedMessage shouldNotContain TEST_SYKMELDT.value
                formattedMessage shouldNotContain "syfo-dialog"
                mdcPropertyMap[MdcKeys.EVENT_ID] shouldBe eventId.toString()
            }
        }

        test("runOnce counts a reclaimed claim as a lost decision CAS without logging a domain outcome") {
            val eventId = UUID.fromString("00000000-0000-0000-0000-000000000011")
            val repository =
                PollingInboxMessageRepository(
                    messages = listOf(inboxMessage(eventId, reference = "lost-cas")),
                    reclaimAfterAttempt = true,
                )
            val metrics = RecordingInboxMetrics()
            val logbackLogger = LoggerFactory.getLogger(InboxMessageWorker::class.java) as Logger
            val appender = ListAppender<ILoggingEvent>().apply { start() }

            logbackLogger.addAppender(appender)
            try {
                workerWith(repository, metrics = metrics, decisionProcess = decisionProcess).runOnce()
            } finally {
                logbackLogger.detachAppender(appender)
                appender.stop()
            }

            metrics.claimedCount.get() shouldBe 1
            metrics.processedCount.get() shouldBe 0
            metrics.decisionCasLostCount.get() shouldBe 1
            repository.processedEventIds.shouldBeEmpty()
            appender.list.filter { it.formattedMessage.contains("Inbox message processed") }.shouldBeEmpty()
        }

        test("runOnce records a dropped metric when a gate drops the message") {
            val eventId = UUID.fromString("00000000-0000-0000-0000-000000000005")
            val deadContent = BrukervarselCreate(TEST_SYKMELDT, Varseltype.BESKJED, "text")
            val repository =
                PollingInboxMessageRepository(
                    messages = listOf(inboxMessage(eventId, content = deadContent)),
                )
            val metrics = RecordingInboxMetrics()

            workerWith(
                repository,
                metrics = metrics,
                decisionProcess = DecisionProcess(listOf(DeathGate(deadLookupFor(TEST_SYKMELDT)))),
            ).runOnce()

            metrics.droppedCounts[DropReason.DEAD]?.get() shouldBe 1
            metrics.processedCount.get() shouldBe 0
        }

        test("runOnce records an empty poll when nothing is claimed") {
            val repository = PollingInboxMessageRepository(messages = emptyList())
            val metrics = RecordingInboxMetrics()

            workerWith(repository, metrics = metrics, decisionProcess = decisionProcess).runOnce()

            metrics.emptyPollCount.get() shouldBe 1
            metrics.claimedCount.get() shouldBe 0
        }

        test("runOnce stops draining when the lease budget is exhausted") {
            val clock = MutableClock(Instant.fromEpochSeconds(0))
            val repository =
                PollingInboxMessageRepository(
                    messages = listOf(inboxMessage(UUID.randomUUID()), inboxMessage(UUID.randomUUID())),
                    onPoll = {
                        // advance the clock to exhaust the lease budget after the first poll
                        clock.current += 1.milliseconds
                    },
                )
            val worker =
                workerWith(
                    repository,
                    leaseDuration = 1.milliseconds,
                    leaseBudgetFraction = 0.1,
                    clock = clock,
                    decisionProcess = decisionProcess,
                )

            worker.runOnce()

            repository.processedEventIds.shouldBeEmpty()
            repository.failedMessages.shouldBeEmpty()
        }

        test("closing the composed loop stops polling") {
            val polled = CountDownLatch(2)
            val repository =
                PollingInboxMessageRepository(
                    messages = emptyList(),
                ) {
                    polled.countDown()
                }
            val worker =
                workerWith(
                    repository,
                    batchSize = LeaseDrainConfig.DEFAULT_BATCH_SIZE,
                    decisionProcess = decisionProcess,
                )
            val loop = BackgroundLoop("inbox-message-worker", 10.milliseconds, iteration = worker::runOnce)

            loop.start()
            polled.await(5, TimeUnit.SECONDS) shouldBe true
            loop.close()

            val pollCountAfterClose = repository.pollCount.get()
            Thread.sleep(100)
            repository.pollCount.get() shouldBe pollCountAfterClose
        }

        test("runOnce marks messages outside sending window as waiting with nextRetry in the future") {
            val now = NorwegianRodeDager.easterSunday(2025).atTime(3, 0).toInstant(osloTz)
            val clock = MutableClock(now)
            val repository =
                PollingInboxMessageRepository(
                    messages =
                        listOf(
                            inboxMessage(
                                UUID.randomUUID(),
                                reference = "ref-1",
                                content =
                                    BrukervarselCreate(
                                        TEST_SYKMELDT,
                                        Varseltype.OPPGAVE,
                                        "test",
                                        sendingWindow = SendingWindow.BUDSTIKKA_OPENING_HOURS,
                                    ),
                            ),
                        ),
                )
            val worker =
                workerWith(
                    repository,
                    decisionProcess = DecisionProcess(listOf(SendingWindowGate(clock))),
                    clock = clock,
                )

            worker.runOnce()

            repository.waitingMessages.size shouldBe 1
            val (_, nextRetry) = repository.waitingMessages.values.single()

            (nextRetry > now) shouldBe true
        }

        test("runOnce persistst reason for waiting messages") {
            val now = NorwegianRodeDager.easterSunday(2025).atTime(3, 0).toInstant(osloTz)
            val clock = MutableClock(now)
            val repository =
                PollingInboxMessageRepository(
                    messages =
                        listOf(
                            inboxMessage(
                                UUID.randomUUID(),
                                reference = "ref-1",
                                content =
                                    BrukervarselCreate(
                                        TEST_SYKMELDT,
                                        Varseltype.OPPGAVE,
                                        "test",
                                        sendingWindow = SendingWindow.BUDSTIKKA_OPENING_HOURS,
                                    ),
                            ),
                        ),
                )
            val worker =
                workerWith(
                    repository,
                    decisionProcess = DecisionProcess(listOf(SendingWindowGate(clock))),
                    clock = clock,
                )

            worker.runOnce()

            repository.waitingMessages.size shouldBe 1
            val (reason, _) = repository.waitingMessages.values.single()

            reason shouldContain "Closed Sunday"
        }

        test("Claim picks up messages in waiting state after nextRetry has passed") {
            val now = MutableClock(LocalDateTime(2026, Month.AUGUST, 2, 23, 0).toInstant(osloTz))
            val clock = MutableClock(now.current)
            val repository =
                PollingInboxMessageRepository(
                    messages =
                        listOf(
                            inboxMessage(
                                UUID.randomUUID(),
                                reference = "ref-1",
                                content =
                                    BrukervarselCreate(
                                        TEST_SYKMELDT,
                                        Varseltype.OPPGAVE,
                                        "test",
                                        sendingWindow = SendingWindow.BUDSTIKKA_OPENING_HOURS,
                                    ),
                            ),
                        ),
                )
            val worker =
                workerWith(
                    repository,
                    decisionProcess = DecisionProcess(listOf(SendingWindowGate(clock))),
                    clock = clock,
                )

            // first runOnce marks the message as waiting
            worker.runOnce()
            repository.waitingMessages.size shouldBe 1

            // advance the clock to after nextRetry
            clock.current += 10.hours

            // second runOnce should pick up the message again
            worker.runOnce()
            repository.processedEventIds.size shouldBe 1
        }
    })

private fun workerWith(
    repository: PollingInboxMessageRepository,
    batchSize: Int = 10,
    leaseDuration: Duration = 5.minutes,
    leaseBudgetFraction: Double = 0.8,
    maxConsecutiveItemFailures: Int = LeaseDrainConfig.DEFAULT_MAX_CONSECUTIVE_ITEM_FAILURES,
    clock: Clock = Clock.System,
    metrics: InboxMetrics = NoInboxMetrics,
    decisionProcess: DecisionProcess,
): InboxMessageWorker =
    InboxMessageWorker(
        repository = repository,
        effectuator =
            EffectuateDecision(
                transactionRunner = FakeTransactionRunner(),
                inboxMessageRepository = repository,
                deliveryRepository = RecordingDeliveryRepository(),
            ),
        decisionProcess = decisionProcess,
        drainer =
            LeaseBudgetDrainer(
                leaseBudgetFraction = leaseBudgetFraction,
                maxConsecutiveItemFailures = maxConsecutiveItemFailures,
                clock = clock,
            ),
        config =
            LeaseDrainConfig(
                interval = 1.seconds,
                batchSize = batchSize,
                leaseDuration = leaseDuration,
                leaseBudgetFraction = leaseBudgetFraction,
                maxAttempts = LeaseDrainConfig.DEFAULT_MAX_ATTEMPTS,
                maxConsecutiveItemFailures = maxConsecutiveItemFailures,
            ),
        metrics = metrics,
    )

private class PollingInboxMessageRepository(
    private val messages: List<InboxMessage>,
    private val reclaimAfterAttempt: Boolean = false,
    private val onPoll: () -> Unit = {},
) : InboxMessageRepository {
    var lastPollLimit: Int? = null
        private set
    val pollCount = AtomicInteger(0)
    val processedEventIds = mutableListOf<UUID>()
    val failedMessages = mutableListOf<Pair<UUID, String>>()
    val waitingMessages = mutableMapOf<UUID, Pair<String, Instant>>()
    private var currentToken: ClaimToken? = null

    override suspend fun saveBatch(messages: List<InboxMessage>) = Unit

    override suspend fun claim(
        limit: Int,
        lease: Duration,
        maxAttempts: Int,
    ): List<ClaimedInboxMessage> {
        lastPollLimit = limit
        pollCount.incrementAndGet()
        onPoll()
        val claimToken = ClaimToken.generate()
        currentToken = claimToken
        return messages.map { ClaimedInboxMessage(it, claimToken) }
    }

    val attemptedEventIds = mutableListOf<UUID>()

    override suspend fun beginAttempt(
        claim: InboxClaim,
        maxAttempts: Int,
    ): Boolean {
        attemptedEventIds += claim.eventId
        if (claim.token != currentToken) return false
        if (reclaimAfterAttempt) currentToken = ClaimToken.generate()
        return true
    }

    override fun markProcessedInTransaction(claim: InboxClaim): Boolean {
        if (claim.token != currentToken) return false
        processedEventIds += claim.eventId
        return true
    }

    override fun markDroppedInTransaction(
        claim: InboxClaim,
        reason: String,
    ): Boolean = claim.token == currentToken

    override fun markFailedInTransaction(
        claim: InboxClaim,
        reason: String,
    ): Boolean {
        if (claim.token != currentToken) return false
        failedMessages += claim.eventId to reason
        return true
    }

    override fun markOutsideSendingWindowInTransaction(
        claim: InboxClaim,
        reason: String,
        nextRetry: Instant,
    ): Boolean {
        if (claim.token != currentToken) return false
        waitingMessages += claim.eventId to (reason to nextRetry)
        return true
    }

    override fun lockOrderedCommandInTransaction(
        eventId: UUID,
        key: OrderingKey,
    ): OrderedCommand = OrderedCommand(Clock.System.now(), earlierScheduled = emptyList(), laterCommandDecided = false)

    override fun cancelPendingInTransaction(eventIds: List<UUID>): Int = eventIds.size

    override fun saveDerivedInTransaction(
        sourceEventId: UUID,
        message: InboxMessage,
        waitReason: String,
        notBefore: Instant,
    ): Boolean = true
}

private class RecordingDeliveryRepository : DeliveryRepository {
    val saved = mutableListOf<Pair<UUID, List<DeliveryDraft>>>()

    override fun saveInTransaction(
        inboxEventId: UUID,
        draft: List<DeliveryDraft>,
    ) {
        saved += inboxEventId to draft
    }

    override suspend fun claim(
        limit: Int,
        lease: Duration,
        maxAttempts: Int,
        channels: Set<Channel>,
    ): List<ClaimedDelivery> = emptyList()

    override suspend fun beginAttempt(
        claim: DeliveryClaim,
        maxAttempts: Int,
    ): Boolean = true

    override suspend fun markSent(claim: DeliveryClaim): Boolean = true

    override suspend fun postponeUntil(
        claim: DeliveryClaim,
        nextAttempt: Instant,
    ): Boolean = true

    override suspend fun markFailed(
        claim: DeliveryClaim,
        reason: String,
    ): Boolean = true
}
