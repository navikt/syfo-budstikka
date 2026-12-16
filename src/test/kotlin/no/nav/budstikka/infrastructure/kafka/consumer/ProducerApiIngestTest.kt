package no.nav.budstikka.infrastructure.kafka.consumer

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import no.nav.budstikka.application.inbox.NoInboxMetrics
import no.nav.budstikka.contract.ArbeidsgiveroppgaveUpdate
import no.nav.budstikka.contract.Arbeidsgiversak
import no.nav.budstikka.contract.Arbeidsgivervarsel
import no.nav.budstikka.contract.ArbeidsgivervarselCreate
import no.nav.budstikka.contract.ArbeidsgivervarselInactivate
import no.nav.budstikka.contract.BrevCreate
import no.nav.budstikka.contract.BrukervarselCreate
import no.nav.budstikka.contract.BrukervarselInactivate
import no.nav.budstikka.contract.Budstikka
import no.nav.budstikka.contract.EmailBodyFormat
import no.nav.budstikka.contract.EncodedDispatch
import no.nav.budstikka.contract.EventId
import no.nav.budstikka.contract.ExternalNotification
import no.nav.budstikka.contract.Kalenderavtale
import no.nav.budstikka.contract.KalenderavtaleCreate
import no.nav.budstikka.contract.KalenderavtaleUpdate
import no.nav.budstikka.contract.LedervarselCreate
import no.nav.budstikka.contract.LedervarselInactivate
import no.nav.budstikka.contract.MicrofrontendDisable
import no.nav.budstikka.contract.MicrofrontendEnable
import no.nav.budstikka.contract.Oppgavetype
import no.nav.budstikka.contract.Orgnummer
import no.nav.budstikka.contract.PersonIdentifier
import no.nav.budstikka.contract.Varseltype
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.common.header.internals.RecordHeaders
import org.apache.kafka.common.record.TimestampType
import java.util.Optional
import java.util.UUID
import kotlin.time.Instant

private val SYKMELDT = PersonIdentifier("1".repeat(11))
private val ORGNUMMER = Orgnummer("999999999")

/**
 * The producing and the consuming side of `budstikka.v1` meet here: a record built exactly the way a
 * Produsent builds it from `:kontrakt` must be accepted by budstikka's own ingest. It proves the two
 * sides share one contract, so neither can drift without a failing test. That both sides also agree
 * on the topic is proven by [no.nav.budstikka.infrastructure.kafka.config.BudstikkaTopicConfigTest].
 */
class ProducerApiIngestTest :
    FunSpec({
        val eventId = EventId(UUID.fromString("00000000-0000-4000-8000-0000000000ff"))

        context("every producer-facing variant is ingested, never dead-lettered") {
            val variants =
                listOf<Pair<String, EncodedDispatch>>(
                    "brukervarselCreate" to
                        Budstikka.brukervarselCreate(
                            eventId = eventId,
                            reference = "ref-1",
                            sykmeldt = SYKMELDT,
                            varseltype = Varseltype.OPPGAVE,
                            text = "Du har en oppgave",
                            externalVarsling = ExternalNotification.smsOnly(smsText = "Sjekk Min side"),
                        ),
                    "brukervarselInactivate" to
                        Budstikka.brukervarselInactivate(eventId = eventId, reference = "ref-1", sykmeldt = SYKMELDT),
                    "dineSykmeldteVarselCreate" to
                        Budstikka.dineSykmeldteVarselCreate(
                            eventId = eventId,
                            reference = "ref-1",
                            sykmeldt = SYKMELDT,
                            orgnummer = ORGNUMMER,
                            oppgavetype = Oppgavetype.DIALOGMOTE_SVAR_BEHOV,
                            text = "Syntetisk spørsmål om møtebehov",
                        ),
                    "dineSykmeldteVarselInactivate" to
                        Budstikka.dineSykmeldteVarselInactivate(eventId = eventId, reference = "ref-1", sykmeldt = SYKMELDT),
                    "arbeidsgivervarselCreate" to
                        Budstikka.arbeidsgivervarselCreate(
                            eventId = eventId,
                            reference = "ref-1",
                            orgnummer = ORGNUMMER,
                            recipient = Arbeidsgivervarsel.NarmesteLeder(sykmeldt = SYKMELDT),
                            htmlEmail =
                                Arbeidsgivervarsel.HtmlEmailNotification(
                                    emailTitle = "Syntetisk tittel",
                                    emailHtmlBody = "<p><strong>Syntetisk e-post</strong></p>",
                                ),
                            tag = "Oppfølging",
                            text = "Syntetisk varseltekst",
                            link = "https://nav.no/arbeidsgiver",
                        ),
                    "arbeidsgivervarselDelete" to
                        Budstikka.arbeidsgivervarselDelete(
                            eventId = eventId,
                            reference = "ref-1",
                            orgnummer = ORGNUMMER,
                            sakstype = Arbeidsgiversak.Type.DIALOGMOTE,
                        ),
                    "arbeidsgiveroppgaveComplete" to
                        Budstikka.arbeidsgiveroppgaveComplete(eventId, "ref-1", ORGNUMMER, Arbeidsgiversak.Type.DIALOGMOTE),
                    "arbeidsgiveroppgaveExpire" to
                        Budstikka.arbeidsgiveroppgaveExpire(eventId, "ref-1", ORGNUMMER, Arbeidsgiversak.Type.DIALOGMOTE),
                    "brevCreate" to
                        Budstikka.brevCreate(
                            eventId = eventId,
                            reference = "ref-1",
                            sykmeldt = SYKMELDT,
                            journalpostId = "jp-1",
                        ),
                    "microfrontendEnable" to
                        Budstikka.microfrontendEnable(
                            eventId = eventId,
                            reference = "ref-1",
                            sykmeldt = SYKMELDT,
                            microfrontendId = "syk-dialog",
                        ),
                    "microfrontendDisable" to
                        Budstikka.microfrontendDisable(
                            eventId = eventId,
                            reference = "ref-1",
                            sykmeldt = SYKMELDT,
                            microfrontendId = "syk-dialog",
                        ),
                    "arbeidsgivervarselCreate with sakstype" to
                        Budstikka.arbeidsgivervarselCreate(
                            eventId = eventId,
                            reference = "ref-1",
                            orgnummer = ORGNUMMER,
                            recipient = Arbeidsgivervarsel.NarmesteLeder(SYKMELDT),
                            sakstype = Arbeidsgiversak.Type.DIALOGMOTE,
                            text = "Referat",
                            link = "https://nav.no/ag",
                        ),
                    "kalenderavtaleCreate" to
                        Budstikka.kalenderavtaleCreate(
                            eventId = eventId,
                            reference = "ref-1",
                            orgnummer = ORGNUMMER,
                            sykmeldt = SYKMELDT,
                            sakstype = Arbeidsgiversak.Type.DIALOGMOTE,
                            text = "Dialogmøte",
                            link = "https://nav.no/ag",
                            startAt = Instant.parse("2026-11-02T09:00:00Z"),
                        ),
                    "kalenderavtaleUpdate" to
                        Budstikka.kalenderavtaleUpdate(
                            eventId = eventId,
                            reference = "ref-1",
                            orgnummer = ORGNUMMER,
                            sykmeldt = SYKMELDT,
                            sakstype = Arbeidsgiversak.Type.DIALOGMOTE,
                            tilstand = Kalenderavtale.Tilstand.AVLYST,
                        ),
                )
            val expectedTypes =
                mapOf(
                    "brukervarselCreate" to BrukervarselCreate::class,
                    "brukervarselInactivate" to BrukervarselInactivate::class,
                    "dineSykmeldteVarselCreate" to LedervarselCreate::class,
                    "dineSykmeldteVarselInactivate" to LedervarselInactivate::class,
                    "arbeidsgivervarselCreate" to ArbeidsgivervarselCreate::class,
                    "arbeidsgivervarselDelete" to ArbeidsgivervarselInactivate::class,
                    "arbeidsgiveroppgaveComplete" to ArbeidsgiveroppgaveUpdate::class,
                    "arbeidsgiveroppgaveExpire" to ArbeidsgiveroppgaveUpdate::class,
                    "brevCreate" to BrevCreate::class,
                    "microfrontendEnable" to MicrofrontendEnable::class,
                    "microfrontendDisable" to MicrofrontendDisable::class,
                    "arbeidsgivervarselCreate with sakstype" to ArbeidsgivervarselCreate::class,
                    "kalenderavtaleCreate" to KalenderavtaleCreate::class,
                    "kalenderavtaleUpdate" to KalenderavtaleUpdate::class,
                )

            variants.forEach { (name, encoded) ->
                test("$name is hydrated into the inbox") {
                    val inboxRepository = FakeInboxMessageRepository()
                    val deadLetterRepository = FakeDeadLetterRepository()
                    val handler = InboxMessageHandler(inboxRepository, deadLetterRepository, NoInboxMetrics)

                    handler.handleBatch(listOf(encoded.toConsumerRecord()))

                    deadLetterRepository.savedDeadLetters.shouldBeEmpty()
                    with(inboxRepository.savedEvents.single()) {
                        this.eventId shouldBe eventId.value
                        reference shouldBe "ref-1"
                        content.partitionKey shouldBe encoded.key
                        content::class shouldBe expectedTypes.getValue(name)
                    }
                }
            }
        }

        test("malformed task updates go to dead letter without blocking a valid update in the same batch") {
            val inbox = FakeInboxMessageRepository()
            val deadLetters = FakeDeadLetterRepository()
            val handler = InboxMessageHandler(inbox, deadLetters, NoInboxMetrics)
            val update = Budstikka.arbeidsgiveroppgaveComplete(eventId, "ref-1", ORGNUMMER, Arbeidsgiversak.Type.DIALOGMOTE)
            val invalid =
                listOf(
                    update.value.replace("ref-1", " "),
                    update.value.replace("ref-1", "ref\\u0000invalid"),
                    update.value.replace(ORGNUMMER.value, "invalid"),
                    update.value.replace("UTFOERT", "DELETE"),
                )

            val records = invalid.mapIndexed { index, value -> literalConsumerRecord(value, UUID.randomUUID(), index.toLong()) }
            handler.handleBatch(records + update.toConsumerRecord(offset = records.size.toLong()))

            inbox.savedEvents.map { it.eventId } shouldBe listOf(eventId.value)
            deadLetters.savedDeadLetters.map { it.failureReason } shouldBe List(invalid.size) { "UNPARSEABLE_PAYLOAD" }
        }

        test("a redelivered record keeps the eventId budstikka deduplicates on") {
            val inboxRepository = FakeInboxMessageRepository()
            val deadLetterRepository = FakeDeadLetterRepository()
            val handler = InboxMessageHandler(inboxRepository, deadLetterRepository, NoInboxMetrics)
            val encoded =
                Budstikka.brevCreate(
                    eventId = eventId,
                    reference = "ref-1",
                    sykmeldt = SYKMELDT,
                    journalpostId = "jp-1",
                )

            handler.handleBatch(listOf(encoded.toConsumerRecord(), encoded.toConsumerRecord(offset = 1L)))

            inboxRepository.savedEvents.map { it.eventId }.distinct() shouldBe listOf(eventId.value)
            deadLetterRepository.savedDeadLetters.shouldBeEmpty()
        }

        test("a Brukervarsel encoded by the library still carries its text into the inbox") {
            val inboxRepository = FakeInboxMessageRepository()
            val handler = InboxMessageHandler(inboxRepository, FakeDeadLetterRepository(), NoInboxMetrics)
            val encoded =
                Budstikka.brukervarselCreate(
                    eventId = eventId,
                    reference = "ref-1",
                    sykmeldt = SYKMELDT,
                    varseltype = Varseltype.BESKJED,
                    text = "Du har fått et nytt varsel",
                )

            handler.handleBatch(listOf(encoded.toConsumerRecord()))

            inboxRepository.savedEvents
                .single()
                .content
                .shouldBeInstanceOf<BrukervarselCreate>()
                .text shouldBe "Du har fått et nytt varsel"
        }

        test("an Arbeidsgivervarsel encoded by the library carries explicit HTML into the inbox") {
            val inboxRepository = FakeInboxMessageRepository()
            val handler = InboxMessageHandler(inboxRepository, FakeDeadLetterRepository(), NoInboxMetrics)
            val encoded =
                Budstikka.arbeidsgivervarselCreate(
                    eventId = eventId,
                    reference = "ref-html",
                    orgnummer = ORGNUMMER,
                    recipient = Arbeidsgivervarsel.NarmesteLeder(sykmeldt = SYKMELDT),
                    htmlEmail =
                        Arbeidsgivervarsel.HtmlEmailNotification(
                            emailTitle = "Syntetisk tittel",
                            emailHtmlBody = "<p><strong>Syntetisk e-post</strong></p>",
                        ),
                    tag = "Oppfølging",
                    text = "Syntetisk varseltekst",
                    link = "https://nav.no/arbeidsgiver",
                )

            handler.handleBatch(listOf(encoded.toConsumerRecord()))

            val content =
                inboxRepository.savedEvents
                    .single()
                    .content
                    .shouldBeInstanceOf<ArbeidsgivervarselCreate>()
            val recipient = content.recipient.shouldBeInstanceOf<no.nav.budstikka.contract.NarmesteLeder>()
            recipient.externalVarsling?.emailText shouldBe "<p><strong>Syntetisk e-post</strong></p>"
            recipient.externalVarsling?.emailBodyFormat shouldBe EmailBodyFormat.HTML
        }

        test("literal 0.2.0 Arbeidsgivervarsel payloads are ingested with legacy format") {
            val inboxRepository = FakeInboxMessageRepository()
            val deadLetterRepository = FakeDeadLetterRepository()
            val handler = InboxMessageHandler(inboxRepository, deadLetterRepository, NoInboxMetrics)
            val narmesteLederPayload =
                """{"reference":"legacy-nl","content":{"type":"ArbeidsgivervarselCreate","orgnummer":"999999999","mottaker":{"type":"NarmesteLeder","sykmeldt":"${SYKMELDT.value}","externalVarsling":{"emailTitle":"Tittel","emailText":"A & <B>"}},"tag":"Oppfølging","text":"Tekst","link":"https://nav.no","meldingstype":"BESKJED","sakstilknytning":null,"visibleUntil":null,"sendingWindow":"BUDSTIKKA_OPENING_HOURS"}}"""
            val altinnPayload =
                """{"reference":"legacy-altinn","content":{"type":"ArbeidsgivervarselCreate","orgnummer":"999999999","mottaker":{"type":"AltinnRessurs","resource":"nav_syfo_dialogmote","externalVarsling":{"emailTitle":"Tittel","emailText":"A & <B>","smsText":"SMS"}},"tag":"Oppfølging","text":"Tekst","link":"https://nav.no","meldingstype":"BESKJED","sakstilknytning":null,"visibleUntil":null,"sendingWindow":"BUDSTIKKA_OPENING_HOURS"}}"""

            handler.handleBatch(
                listOf(
                    literalConsumerRecord(
                        narmesteLederPayload,
                        UUID.fromString("00000000-0000-4000-8000-000000000101"),
                    ),
                    literalConsumerRecord(
                        altinnPayload,
                        UUID.fromString("00000000-0000-4000-8000-000000000102"),
                        offset = 1,
                    ),
                ),
            )

            deadLetterRepository.savedDeadLetters.shouldBeEmpty()
            inboxRepository.savedEvents.forEach { event ->
                val recipient = event.content.shouldBeInstanceOf<ArbeidsgivervarselCreate>().recipient
                when (recipient) {
                    is no.nav.budstikka.contract.NarmesteLeder -> {
                        recipient.externalVarsling?.emailText shouldBe "A & <B>"
                        recipient.externalVarsling?.emailBodyFormat shouldBe null
                    }
                    is no.nav.budstikka.contract.AltinnResource -> {
                        recipient.externalVarsling?.emailText shouldBe "A & <B>"
                        recipient.externalVarsling?.emailBodyFormat shouldBe null
                    }
                }
            }
        }
    })

/** Exactly the conversion a Produsent performs: nothing in the library knows about kafka-clients. */
private fun EncodedDispatch.toConsumerRecord(offset: Long = 0L): ConsumerRecord<String, String?> {
    val recordHeaders = RecordHeaders()
    headerBytes().forEach { (name, bytes) -> recordHeaders.add(name, bytes) }
    return ConsumerRecord(
        topic,
        0,
        offset,
        offset,
        TimestampType.NO_TIMESTAMP_TYPE,
        -1,
        -1,
        key,
        value,
        recordHeaders,
        Optional.empty(),
    )
}

private fun literalConsumerRecord(
    value: String,
    eventId: UUID,
    offset: Long = 0,
): ConsumerRecord<String, String?> =
    ConsumerRecord(
        Budstikka.TOPIC,
        0,
        offset,
        offset,
        TimestampType.NO_TIMESTAMP_TYPE,
        -1,
        -1,
        ORGNUMMER.value,
        value,
        RecordHeaders().add("eventId", eventId.toString().toByteArray()),
        Optional.empty(),
    )
