// This suite asserts the privacy behaviour of the whole contract surface — including the raw wire
// DTOs. Testing the engine room is exactly what the opt-in is for.
@file:OptIn(InternalBudstikkaWire::class)

package no.nav.budstikka.contract

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

private val EVENT_ID = EventId(UUID.fromString("00000000-0000-4000-8000-0000000000a2"))

/**
 * The contract carries person data, ids that point at a person's case or document, and text written
 * for a person. Nothing here may reach a log line by accident, so neither `toString` nor a validation
 * failure is allowed to reproduce an identifier, a reference, a downstream id, a link, a notification
 * text or a raw payload. Values below are deliberately synthetic and unmistakable: if one of them
 * shows up in a string, that string leaks.
 * The eventId remains visible because it is the technical correlation key.
 */
class ContractPrivacyTest :
    FunSpec({
        val secrets =
            listOf(
                SYNTHETIC_SYKMELDT.value,
                SYNTHETIC_ORGNUMMER.value,
                SYNTHETIC_TEXT,
                SYNTHETIC_SMS_TEXT,
                SYNTHETIC_EMAIL_TITLE,
                SYNTHETIC_EMAIL_TEXT,
                SYNTHETIC_REFERENCE,
                SYNTHETIC_JOURNALPOST_ID,
                SYNTHETIC_SAK_ID,
                SYNTHETIC_MICROFRONTEND_ID,
                SYNTHETIC_LINK,
                "SENSITIVE-PRODUCER-TAG",
                "sensitive-producer-resource",
                "SENSITIVE-POSTNUMMER",
            )

        fun String.shouldNotLeak() = secrets.forEach { secret -> this shouldNotContain secret }

        val externalVarsling =
            ExternalNotification.smsAndEmail(
                smsText = SYNTHETIC_SMS_TEXT,
                emailTitle = SYNTHETIC_EMAIL_TITLE,
                emailText = SYNTHETIC_EMAIL_TEXT,
            )
        val brevFallback = BrevFallback(journalpostId = SYNTHETIC_JOURNALPOST_ID)
        val sakstilknytning = Sakstilknytning(sakId = SYNTHETIC_SAK_ID)
        val narmesteLederExternalVarsling =
            NarmesteLederExternalVarsling(
                emailTitle = SYNTHETIC_EMAIL_TITLE,
                emailText = SYNTHETIC_EMAIL_TEXT,
            )
        val altinnExternalVarsling =
            AltinnExternalVarsling(
                emailTitle = SYNTHETIC_EMAIL_TITLE,
                emailText = SYNTHETIC_EMAIL_TEXT,
                smsText = SYNTHETIC_SMS_TEXT,
            )
        val htmlEmailNotification =
            Arbeidsgivervarsel.HtmlEmailNotification(SYNTHETIC_EMAIL_TITLE, SYNTHETIC_EMAIL_TEXT)
        val kalenderavtalelokasjon =
            Kalenderavtalelokasjon(adresse = SYNTHETIC_TEXT, postnummer = "SENSITIVE-POSTNUMMER", poststed = SYNTHETIC_TEXT)

        context("identifiers mask themselves") {
            test("PersonIdentifier") {
                SYNTHETIC_SYKMELDT.toString() shouldBe "***"
            }

            test("Orgnummer") {
                SYNTHETIC_ORGNUMMER.toString() shouldBe "***"
            }
        }

        context("toString of a wire variant leaks neither identifier, reference, id, link, text nor payload") {
            val variants: List<DispatchContent> =
                listOf(
                    BrukervarselCreate(
                        personIdentifier = SYNTHETIC_SYKMELDT,
                        varseltype = Varseltype.OPPGAVE,
                        text = SYNTHETIC_TEXT,
                        link = SYNTHETIC_LINK,
                        visibleUntil = Instant.parse("2026-01-01T00:00:00Z"),
                        externalVarsling = externalVarsling,
                        brevFallback = brevFallback,
                    ),
                    BrukervarselInactivate(reference = SYNTHETIC_REFERENCE, sykmeldt = SYNTHETIC_SYKMELDT),
                    LedervarselCreate(
                        sykmeldt = SYNTHETIC_SYKMELDT,
                        orgnummer = SYNTHETIC_ORGNUMMER,
                        oppgavetype = Oppgavetype.DIALOGMOTE_INNKALLING,
                        text = SYNTHETIC_TEXT,
                        visibleUntil = Instant.parse("2026-01-01T00:00:00Z"),
                    ),
                    LedervarselInactivate(reference = SYNTHETIC_REFERENCE, sykmeldt = SYNTHETIC_SYKMELDT),
                    DittSykefravaerCreate(
                        personIdentifier = SYNTHETIC_SYKMELDT,
                        text = SYNTHETIC_TEXT,
                        messageType = "DIALOGMOTE",
                        link = SYNTHETIC_LINK,
                    ),
                    DittSykefravaerInactivate(reference = SYNTHETIC_REFERENCE, sykmeldt = SYNTHETIC_SYKMELDT),
                    ArbeidsgivervarselCreate(
                        orgnummer = SYNTHETIC_ORGNUMMER,
                        recipient =
                            NarmesteLeder(
                                sykmeldt = SYNTHETIC_SYKMELDT,
                                externalVarsling = narmesteLederExternalVarsling,
                            ),
                        tag = "SENSITIVE-PRODUCER-TAG",
                        text = SYNTHETIC_TEXT,
                        link = SYNTHETIC_LINK,
                        sakstilknytning = sakstilknytning,
                        visibleUntil = Instant.parse("2026-01-01T00:00:00Z"),
                    ),
                    ArbeidsgivervarselInactivate(reference = SYNTHETIC_REFERENCE, orgnummer = SYNTHETIC_ORGNUMMER),
                    ArbeidsgiveroppgaveUpdate(SYNTHETIC_ORGNUMMER, Sakstype.DIALOGMOTE, Arbeidsgiveroppgavetilstand.UTFOERT),
                    BrevCreate(
                        personIdentifier = SYNTHETIC_SYKMELDT,
                        journalpostId = SYNTHETIC_JOURNALPOST_ID,
                    ),
                    MicrofrontendEnable(
                        personIdentifier = SYNTHETIC_SYKMELDT,
                        microfrontendId = SYNTHETIC_MICROFRONTEND_ID,
                        visibleUntil = Instant.parse("2026-01-01T00:00:00Z"),
                    ),
                    MicrofrontendDisable(
                        personIdentifier = SYNTHETIC_SYKMELDT,
                        microfrontendId = SYNTHETIC_MICROFRONTEND_ID,
                    ),
                    KalenderavtaleCreate(
                        orgnummer = SYNTHETIC_ORGNUMMER,
                        recipient =
                            NarmesteLeder(
                                sykmeldt = SYNTHETIC_SYKMELDT,
                                externalVarsling = narmesteLederExternalVarsling,
                            ),
                        sakstype = Sakstype.DIALOGMOTE,
                        text = SYNTHETIC_TEXT,
                        link = SYNTHETIC_LINK,
                        startAt = Instant.parse("2026-01-01T09:00:00Z"),
                        lokasjon = kalenderavtalelokasjon,
                    ),
                    KalenderavtaleUpdate(
                        orgnummer = SYNTHETIC_ORGNUMMER,
                        recipient =
                            NarmesteLeder(
                                sykmeldt = SYNTHETIC_SYKMELDT,
                                externalVarsling = narmesteLederExternalVarsling,
                            ),
                        sakstype = Sakstype.DIALOGMOTE,
                        tilstand = Kalenderavtaletilstand.AVLYST,
                        text = SYNTHETIC_TEXT,
                    ),
                )

            variants.forEach { content ->
                test("${content::class.simpleName} and its envelope stay clean") {
                    content.toString().shouldNotLeak()
                    content.toString() shouldContain content::class.simpleName!!
                    Dispatch(reference = SYNTHETIC_REFERENCE, content = content).toString().shouldNotLeak()
                }
            }

            // The suite is only worth its name while it covers everything on the wire, so the sealed
            // hierarchy itself decides the list: a new variant fails here until it is added above.
            test("every variant of the sealed contract is covered") {
                variants.map { it::class }.toSet() shouldBe DispatchContent::class.concreteVariants()
            }
        }

        context("toString of an identifier-bearing helper type stays clean") {
            listOf<Pair<String, Any>>(
                "ExternalNotification" to externalVarsling,
                "NarmesteLederExternalVarsling" to narmesteLederExternalVarsling,
                "AltinnExternalVarsling" to altinnExternalVarsling,
                "HtmlEmailNotification" to htmlEmailNotification,
                "BrevFallback" to brevFallback,
                "Sakstilknytning" to sakstilknytning,
                "NarmesteLeder" to
                    NarmesteLeder(
                        sykmeldt = SYNTHETIC_SYKMELDT,
                        externalVarsling = narmesteLederExternalVarsling,
                    ),
                "AltinnResource" to
                    AltinnResource(
                        resource = "sensitive-producer-resource",
                        externalVarsling = altinnExternalVarsling,
                    ),
                "Kalenderavtalelokasjon" to kalenderavtalelokasjon,
                "AltinnResource med sykmeldt" to
                    AltinnResource(
                        resource = "sensitive-producer-resource",
                        externalVarsling = altinnExternalVarsling,
                        sykmeldt = SYNTHETIC_SYKMELDT,
                        sakId = SYNTHETIC_SAK_ID,
                    ),
                "Kalenderavtale.Lokasjon" to
                    Kalenderavtale.Lokasjon(SYNTHETIC_TEXT, "SENSITIVE-POSTNUMMER", SYNTHETIC_TEXT),
                "Kalenderavtale.EmailNotification.plainText" to
                    Kalenderavtale.EmailNotification.plainText(SYNTHETIC_EMAIL_TITLE, SYNTHETIC_EMAIL_TEXT),
                "Kalenderavtale.EmailNotification.html" to
                    Kalenderavtale.EmailNotification.html(SYNTHETIC_EMAIL_TITLE, SYNTHETIC_EMAIL_TEXT),
            ).forEach { (name, value) ->
                test(name) {
                    value.toString().shouldNotLeak()
                }
            }
        }

        context("EncodedDispatch") {
            val encoded: List<Pair<String, EncodedDispatch>> =
                listOf(
                    "brukervarselCreate" to
                        Budstikka.brukervarselCreate(
                            eventId = EVENT_ID,
                            reference = SYNTHETIC_REFERENCE,
                            sykmeldt = SYNTHETIC_SYKMELDT,
                            varseltype = Varseltype.BESKJED,
                            text = SYNTHETIC_TEXT,
                            link = SYNTHETIC_LINK,
                            externalVarsling = externalVarsling,
                            brevFallback = brevFallback,
                        ),
                    "brukervarselInactivate" to
                        Budstikka.brukervarselInactivate(
                            eventId = EVENT_ID,
                            reference = SYNTHETIC_REFERENCE,
                            sykmeldt = SYNTHETIC_SYKMELDT,
                        ),
                    "dineSykmeldteVarselCreate" to
                        Budstikka.dineSykmeldteVarselCreate(
                            eventId = EVENT_ID,
                            reference = SYNTHETIC_REFERENCE,
                            sykmeldt = SYNTHETIC_SYKMELDT,
                            orgnummer = SYNTHETIC_ORGNUMMER,
                            oppgavetype = Oppgavetype.DIALOGMOTE_INNKALLING,
                            text = SYNTHETIC_TEXT,
                        ),
                    "dineSykmeldteVarselInactivate" to
                        Budstikka.dineSykmeldteVarselInactivate(
                            eventId = EVENT_ID,
                            reference = SYNTHETIC_REFERENCE,
                            sykmeldt = SYNTHETIC_SYKMELDT,
                        ),
                    "dittSykefravaerCreate" to
                        Budstikka.dittSykefravaerCreate(
                            eventId = EVENT_ID,
                            reference = SYNTHETIC_REFERENCE,
                            sykmeldt = SYNTHETIC_SYKMELDT,
                            text = SYNTHETIC_TEXT,
                            messageType = "DIALOGMOTE",
                            link = SYNTHETIC_LINK,
                        ),
                    "dittSykefravaerInactivate" to
                        Budstikka.dittSykefravaerInactivate(
                            eventId = EVENT_ID,
                            reference = SYNTHETIC_REFERENCE,
                            sykmeldt = SYNTHETIC_SYKMELDT,
                        ),
                    "arbeidsgivervarselCreate" to
                        Budstikka.arbeidsgivervarselCreate(
                            eventId = EVENT_ID,
                            reference = SYNTHETIC_REFERENCE,
                            orgnummer = SYNTHETIC_ORGNUMMER,
                            recipient =
                                Arbeidsgivervarsel.NarmesteLeder(
                                    sykmeldt = SYNTHETIC_SYKMELDT,
                                    externalNotification =
                                        Arbeidsgivervarsel.NarmesteLederExternalNotification(
                                            emailTitle = SYNTHETIC_EMAIL_TITLE,
                                            emailText = SYNTHETIC_EMAIL_TEXT,
                                        ),
                                ),
                            tag = "Dialogmøte",
                            text = SYNTHETIC_TEXT,
                            link = SYNTHETIC_LINK,
                        ),
                    "brevCreate" to
                        Budstikka.brevCreate(
                            eventId = EVENT_ID,
                            reference = SYNTHETIC_REFERENCE,
                            sykmeldt = SYNTHETIC_SYKMELDT,
                            journalpostId = SYNTHETIC_JOURNALPOST_ID,
                        ),
                    "microfrontendEnable" to
                        Budstikka.microfrontendEnable(
                            eventId = EVENT_ID,
                            reference = SYNTHETIC_REFERENCE,
                            sykmeldt = SYNTHETIC_SYKMELDT,
                            microfrontendId = SYNTHETIC_MICROFRONTEND_ID,
                        ),
                    "microfrontendDisable" to
                        Budstikka.microfrontendDisable(
                            eventId = EVENT_ID,
                            reference = SYNTHETIC_REFERENCE,
                            sykmeldt = SYNTHETIC_SYKMELDT,
                            microfrontendId = SYNTHETIC_MICROFRONTEND_ID,
                        ),
                    "arbeidsgivervarselDelete" to
                        Budstikka.arbeidsgivervarselDelete(
                            eventId = EVENT_ID,
                            reference = SYNTHETIC_REFERENCE,
                            orgnummer = SYNTHETIC_ORGNUMMER,
                            sakstype = Arbeidsgiversak.Type.DIALOGMOTE,
                        ),
                    "arbeidsgiveroppgaveComplete" to
                        Budstikka.arbeidsgiveroppgaveComplete(
                            EVENT_ID,
                            SYNTHETIC_REFERENCE,
                            SYNTHETIC_ORGNUMMER,
                            Arbeidsgiversak.Type.DIALOGMOTE,
                        ),
                    "arbeidsgiveroppgaveExpire" to
                        Budstikka.arbeidsgiveroppgaveExpire(
                            EVENT_ID,
                            SYNTHETIC_REFERENCE,
                            SYNTHETIC_ORGNUMMER,
                            Arbeidsgiversak.Type.DIALOGMOTE,
                        ),
                    "arbeidsgivervarselCreate with sakstype" to
                        Budstikka.arbeidsgivervarselCreate(
                            eventId = EVENT_ID,
                            reference = SYNTHETIC_REFERENCE,
                            orgnummer = SYNTHETIC_ORGNUMMER,
                            recipient = Arbeidsgivervarsel.NarmesteLeder(SYNTHETIC_SYKMELDT),
                            sakstype = Arbeidsgiversak.Type.DIALOGMOTE,
                            text = SYNTHETIC_TEXT,
                            link = SYNTHETIC_LINK,
                        ),
                    "arbeidsgivervarselCreate to Altinn with sakstype" to
                        Budstikka.arbeidsgivervarselCreate(
                            eventId = EVENT_ID,
                            reference = SYNTHETIC_REFERENCE,
                            orgnummer = SYNTHETIC_ORGNUMMER,
                            recipient = Arbeidsgivervarsel.AltinnResource("sensitive-producer-resource"),
                            sykmeldt = SYNTHETIC_SYKMELDT,
                            sakId = SYNTHETIC_SAK_ID,
                            htmlEmail = Arbeidsgivervarsel.HtmlEmailNotification(SYNTHETIC_EMAIL_TITLE, SYNTHETIC_EMAIL_TEXT),
                            smsText = SYNTHETIC_SMS_TEXT,
                            sakstype = Arbeidsgiversak.Type.DIALOGMOTE,
                            text = SYNTHETIC_TEXT,
                            link = SYNTHETIC_LINK,
                        ),
                    "arbeidsgivervarselCreate to Altinn with sakstype and plain-text notification" to
                        Budstikka.arbeidsgivervarselCreate(
                            eventId = EVENT_ID,
                            reference = SYNTHETIC_REFERENCE,
                            orgnummer = SYNTHETIC_ORGNUMMER,
                            recipient =
                                Arbeidsgivervarsel.AltinnResource(
                                    "sensitive-producer-resource",
                                    Arbeidsgivervarsel.AltinnExternalNotification(
                                        SYNTHETIC_EMAIL_TITLE,
                                        SYNTHETIC_EMAIL_TEXT,
                                        SYNTHETIC_SMS_TEXT,
                                    ),
                                ),
                            sykmeldt = SYNTHETIC_SYKMELDT,
                            sakId = SYNTHETIC_SAK_ID,
                            sakstype = Arbeidsgiversak.Type.DIALOGMOTE,
                            text = SYNTHETIC_TEXT,
                            link = SYNTHETIC_LINK,
                        ),
                    "kalenderavtaleCreate" to
                        Budstikka.kalenderavtaleCreate(
                            eventId = EVENT_ID,
                            reference = SYNTHETIC_REFERENCE,
                            orgnummer = SYNTHETIC_ORGNUMMER,
                            sykmeldt = SYNTHETIC_SYKMELDT,
                            sakstype = Arbeidsgiversak.Type.DIALOGMOTE,
                            text = SYNTHETIC_TEXT,
                            link = SYNTHETIC_LINK,
                            startAt = Instant.parse("2026-01-01T09:00:00Z"),
                            email = Kalenderavtale.EmailNotification.plainText(SYNTHETIC_EMAIL_TITLE, SYNTHETIC_EMAIL_TEXT),
                        ),
                    "kalenderavtaleUpdate" to
                        Budstikka.kalenderavtaleUpdate(
                            eventId = EVENT_ID,
                            reference = SYNTHETIC_REFERENCE,
                            orgnummer = SYNTHETIC_ORGNUMMER,
                            sykmeldt = SYNTHETIC_SYKMELDT,
                            sakstype = Arbeidsgiversak.Type.DIALOGMOTE,
                            tilstand = Kalenderavtale.Tilstand.AVLYST,
                            text = SYNTHETIC_TEXT,
                        ),
                )

            encoded.forEach { (name, dispatch) ->
                test("$name exposes neither key, payload, reference nor free text") {
                    dispatch.toString().shouldNotLeak()
                    dispatch.toString() shouldContain Budstikka.TOPIC
                    dispatch.toString() shouldContain EVENT_ID.value.toString()
                }
            }

            test("the payload itself still carries the values, since delivery needs them") {
                val brukervarsel = encoded.first().second
                brukervarsel.key shouldBe SYNTHETIC_SYKMELDT.value
                brukervarsel.value shouldContain SYNTHETIC_TEXT
                brukervarsel.value shouldContain SYNTHETIC_REFERENCE
            }
        }

        context("Arbeidsgivervarsel facade") {
            val narmesteLeder =
                Arbeidsgivervarsel.NarmesteLeder(
                    SYNTHETIC_SYKMELDT,
                    Arbeidsgivervarsel.NarmesteLederExternalNotification(SYNTHETIC_EMAIL_TITLE, SYNTHETIC_EMAIL_TEXT),
                )
            val altinn =
                Arbeidsgivervarsel.AltinnResource(
                    "nav_syfo_dialogmote",
                    Arbeidsgivervarsel.AltinnExternalNotification(
                        SYNTHETIC_EMAIL_TITLE,
                        SYNTHETIC_EMAIL_TEXT,
                        SYNTHETIC_SMS_TEXT,
                    ),
                )

            test("producer-facing inputs do not leak person data, text, tag or resource") {
                listOf<Any>(
                    narmesteLeder,
                    altinn,
                    narmesteLeder.externalNotification!!,
                    altinn.externalNotification!!,
                    Arbeidsgivervarsel.CaseAssociation(SYNTHETIC_SAK_ID),
                ).forEach { it.toString().shouldNotLeak() }
            }

            test("Ditt Sykefravær validation names messageType without exposing its value") {
                shouldThrow<IllegalArgumentException> {
                    Budstikka.dittSykefravaerCreate(
                        eventId = EVENT_ID,
                        reference = SYNTHETIC_REFERENCE,
                        sykmeldt = SYNTHETIC_SYKMELDT,
                        text = SYNTHETIC_TEXT,
                        messageType = " ",
                    )
                }.message!!.also { it shouldContain "messageType" }.shouldNotLeak()
            }

            test("validation failures name only the parameter") {
                shouldThrow<IllegalArgumentException> {
                    Budstikka.arbeidsgivervarselCreate(
                        EVENT_ID,
                        SYNTHETIC_REFERENCE,
                        SYNTHETIC_ORGNUMMER,
                        narmesteLeder,
                        " ",
                        SYNTHETIC_TEXT,
                        SYNTHETIC_LINK,
                    )
                }.message!!
                    .also { it shouldContain "tag" }
                    .shouldNotLeak()

                shouldThrow<IllegalArgumentException> {
                    Budstikka.arbeidsgivervarselCreate(
                        EVENT_ID,
                        SYNTHETIC_REFERENCE,
                        SYNTHETIC_ORGNUMMER,
                        Arbeidsgivervarsel.AltinnResource(" "),
                        "Dialogmøte",
                        SYNTHETIC_TEXT,
                        SYNTHETIC_LINK,
                    )
                }.message!!
                    .also { it shouldContain "recipient.resource" }
                    .shouldNotLeak()

                Budstikka
                    .arbeidsgivervarselCreate(
                        EVENT_ID,
                        SYNTHETIC_REFERENCE,
                        SYNTHETIC_ORGNUMMER,
                        Arbeidsgivervarsel.AltinnResource("sensitive-producer-resource"),
                        "SENSITIVE-PRODUCER-TAG",
                        SYNTHETIC_TEXT,
                        SYNTHETIC_LINK,
                    ).value shouldContain """"resource":"sensitive-producer-resource""""

                shouldThrow<IllegalArgumentException> {
                    Budstikka.arbeidsgivervarselCreate(
                        EVENT_ID,
                        " ",
                        SYNTHETIC_ORGNUMMER,
                        narmesteLeder,
                        "Dialogmøte",
                        SYNTHETIC_TEXT,
                        SYNTHETIC_LINK,
                    )
                }.message!!.also { it shouldContain "reference" }.shouldNotLeak()

                shouldThrow<IllegalArgumentException> {
                    Budstikka.arbeidsgivervarselCreate(
                        EVENT_ID,
                        SYNTHETIC_REFERENCE,
                        Orgnummer("12"),
                        narmesteLeder,
                        "Dialogmøte",
                        SYNTHETIC_TEXT,
                        SYNTHETIC_LINK,
                    )
                }.message!!.also { it shouldContain "orgnummer" }.shouldNotLeak()

                shouldThrow<IllegalArgumentException> {
                    Budstikka.arbeidsgivervarselCreate(
                        EVENT_ID,
                        SYNTHETIC_REFERENCE,
                        SYNTHETIC_ORGNUMMER,
                        narmesteLeder,
                        "Dialogmøte",
                        " ",
                        SYNTHETIC_LINK,
                    )
                }.message!!.also { it shouldContain "text" }.shouldNotLeak()

                shouldThrow<IllegalArgumentException> {
                    Budstikka.arbeidsgivervarselCreate(
                        EVENT_ID,
                        SYNTHETIC_REFERENCE,
                        SYNTHETIC_ORGNUMMER,
                        Arbeidsgivervarsel.NarmesteLeder(PersonIdentifier("1234")),
                        "Dialogmøte",
                        SYNTHETIC_TEXT,
                        SYNTHETIC_LINK,
                    )
                }.message!!.also { it shouldContain "recipient.sykmeldt" }.also { it shouldNotContain "1234" }.shouldNotLeak()

                shouldThrow<IllegalArgumentException> {
                    Budstikka.arbeidsgivervarselCreate(
                        EVENT_ID,
                        SYNTHETIC_REFERENCE,
                        SYNTHETIC_ORGNUMMER,
                        altinn,
                        "Dialogmøte",
                        SYNTHETIC_TEXT,
                        " ",
                    )
                }.message!!.also { it shouldContain "link" }.shouldNotLeak()

                shouldThrow<IllegalArgumentException> {
                    Budstikka.arbeidsgivervarselCreate(
                        EVENT_ID,
                        SYNTHETIC_REFERENCE,
                        SYNTHETIC_ORGNUMMER,
                        Arbeidsgivervarsel.AltinnResource(
                            "nav_syfo_dialogmote",
                            Arbeidsgivervarsel.AltinnExternalNotification(" ", SYNTHETIC_EMAIL_TEXT, SYNTHETIC_SMS_TEXT),
                        ),
                        "Dialogmøte",
                        SYNTHETIC_TEXT,
                        SYNTHETIC_LINK,
                    )
                }.message!!.also { it shouldContain "recipient.externalNotification.emailTitle" }.shouldNotLeak()

                shouldThrow<IllegalArgumentException> {
                    Budstikka.arbeidsgivervarselCreate(
                        EVENT_ID,
                        SYNTHETIC_REFERENCE,
                        SYNTHETIC_ORGNUMMER,
                        Arbeidsgivervarsel.NarmesteLeder(
                            SYNTHETIC_SYKMELDT,
                            Arbeidsgivervarsel.NarmesteLederExternalNotification(SYNTHETIC_EMAIL_TITLE, " "),
                        ),
                        "Dialogmøte",
                        SYNTHETIC_TEXT,
                        SYNTHETIC_LINK,
                    )
                }.message!!.also { it shouldContain "recipient.externalNotification.emailText" }.shouldNotLeak()

                shouldThrow<IllegalArgumentException> {
                    Budstikka.arbeidsgivervarselCreate(
                        EVENT_ID,
                        SYNTHETIC_REFERENCE,
                        SYNTHETIC_ORGNUMMER,
                        Arbeidsgivervarsel.NarmesteLeder(
                            SYNTHETIC_SYKMELDT,
                            Arbeidsgivervarsel.NarmesteLederExternalNotification(" ", SYNTHETIC_EMAIL_TEXT),
                        ),
                        "Dialogmøte",
                        SYNTHETIC_TEXT,
                        SYNTHETIC_LINK,
                    )
                }.message!!.also { it shouldContain "recipient.externalNotification.emailTitle" }.shouldNotLeak()

                shouldThrow<IllegalArgumentException> {
                    Budstikka.arbeidsgivervarselCreate(
                        EVENT_ID,
                        SYNTHETIC_REFERENCE,
                        SYNTHETIC_ORGNUMMER,
                        Arbeidsgivervarsel.AltinnResource(
                            "nav_syfo_dialogmote",
                            Arbeidsgivervarsel.AltinnExternalNotification(SYNTHETIC_EMAIL_TITLE, " ", SYNTHETIC_SMS_TEXT),
                        ),
                        "Dialogmøte",
                        SYNTHETIC_TEXT,
                        SYNTHETIC_LINK,
                    )
                }.message!!.also { it shouldContain "recipient.externalNotification.emailText" }.shouldNotLeak()

                shouldThrow<IllegalArgumentException> {
                    Budstikka.arbeidsgivervarselCreate(
                        EVENT_ID,
                        SYNTHETIC_REFERENCE,
                        SYNTHETIC_ORGNUMMER,
                        Arbeidsgivervarsel.AltinnResource(
                            "nav_syfo_dialogmote",
                            Arbeidsgivervarsel.AltinnExternalNotification(SYNTHETIC_EMAIL_TITLE, SYNTHETIC_EMAIL_TEXT, " "),
                        ),
                        "Dialogmøte",
                        SYNTHETIC_TEXT,
                        SYNTHETIC_LINK,
                    )
                }.message!!.also { it shouldContain "recipient.externalNotification.smsText" }.shouldNotLeak()

                shouldThrow<IllegalArgumentException> {
                    Budstikka.arbeidsgivervarselCreate(
                        eventId = EVENT_ID,
                        reference = SYNTHETIC_REFERENCE,
                        orgnummer = SYNTHETIC_ORGNUMMER,
                        recipient = Arbeidsgivervarsel.NarmesteLeder(SYNTHETIC_SYKMELDT),
                        htmlEmail = Arbeidsgivervarsel.HtmlEmailNotification(SYNTHETIC_EMAIL_TITLE, " "),
                        tag = "Dialogmøte",
                        text = SYNTHETIC_TEXT,
                        link = SYNTHETIC_LINK,
                    )
                }.message!!.also { it shouldContain "htmlEmail.emailHtmlBody" }.shouldNotLeak()

                shouldThrow<IllegalArgumentException> {
                    Budstikka.arbeidsgivervarselCreate(
                        eventId = EVENT_ID,
                        reference = SYNTHETIC_REFERENCE,
                        orgnummer = SYNTHETIC_ORGNUMMER,
                        recipient =
                            Arbeidsgivervarsel.NarmesteLeder(
                                SYNTHETIC_SYKMELDT,
                                Arbeidsgivervarsel.NarmesteLederExternalNotification(
                                    SYNTHETIC_EMAIL_TITLE,
                                    SYNTHETIC_EMAIL_TEXT,
                                ),
                            ),
                        htmlEmail = htmlEmailNotification,
                        tag = "Dialogmøte",
                        text = SYNTHETIC_TEXT,
                        link = SYNTHETIC_LINK,
                    )
                }.message!!.also { it shouldContain "recipient.externalNotification" }.shouldNotLeak()

                shouldThrow<IllegalArgumentException> {
                    Budstikka.arbeidsgivervarselCreate(
                        eventId = EVENT_ID,
                        reference = SYNTHETIC_REFERENCE,
                        orgnummer = SYNTHETIC_ORGNUMMER,
                        recipient = Arbeidsgivervarsel.AltinnResource("nav_syfo_dialogmote"),
                        htmlEmail = htmlEmailNotification,
                        smsText = " ",
                        tag = "Dialogmøte",
                        text = SYNTHETIC_TEXT,
                        link = SYNTHETIC_LINK,
                    )
                }.message!!.also { it shouldContain "smsText" }.shouldNotLeak()

                shouldThrow<IllegalArgumentException> {
                    Budstikka.arbeidsgivervarselCreate(
                        EVENT_ID,
                        SYNTHETIC_REFERENCE,
                        SYNTHETIC_ORGNUMMER,
                        narmesteLeder,
                        "Dialogmøte",
                        SYNTHETIC_TEXT,
                        SYNTHETIC_LINK,
                        caseAssociation = Arbeidsgivervarsel.CaseAssociation(" "),
                    )
                }.message!!.also { it shouldContain "caseAssociation.caseId" }.shouldNotLeak()
            }

            test("visibleUntil is encoded without changing privacy-safe string representations") {
                val visibleUntil = Instant.parse("2026-02-03T04:05:06Z")

                Budstikka
                    .arbeidsgivervarselCreate(
                        eventId = EVENT_ID,
                        reference = SYNTHETIC_REFERENCE,
                        orgnummer = SYNTHETIC_ORGNUMMER,
                        recipient = narmesteLeder,
                        tag = "Dialogmøte",
                        text = SYNTHETIC_TEXT,
                        link = SYNTHETIC_LINK,
                        visibleUntil = visibleUntil,
                    ).also {
                        it.value shouldContain """"visibleUntil":"2026-02-03T04:05:06Z""""
                        it.toString() shouldNotContain visibleUntil.toString()
                    }.toString()
                    .shouldNotLeak()
            }
        }

        context("validation failures name the parameter, never its value") {
            test("blank reference") {
                shouldThrow<IllegalArgumentException> {
                    Budstikka.brukervarselCreate(
                        eventId = EVENT_ID,
                        reference = "  ",
                        sykmeldt = SYNTHETIC_SYKMELDT,
                        varseltype = Varseltype.BESKJED,
                        text = SYNTHETIC_TEXT,
                    )
                }.message!!.also { it shouldContain "reference" }.shouldNotLeak()
            }

            test("blank text") {
                shouldThrow<IllegalArgumentException> {
                    Budstikka.brukervarselCreate(
                        eventId = EVENT_ID,
                        reference = SYNTHETIC_REFERENCE,
                        sykmeldt = SYNTHETIC_SYKMELDT,
                        varseltype = Varseltype.BESKJED,
                        text = "",
                    )
                }.message!!.also { it shouldContain "text" }.shouldNotLeak()
            }

            test("personident that is not 11 digits") {
                shouldThrow<IllegalArgumentException> {
                    Budstikka.brukervarselCreate(
                        eventId = EVENT_ID,
                        reference = SYNTHETIC_REFERENCE,
                        sykmeldt = PersonIdentifier("1234"),
                        varseltype = Varseltype.BESKJED,
                        text = SYNTHETIC_TEXT,
                    )
                }.message!!
                    .also { it shouldContain "sykmeldt" }
                    .also { it shouldNotContain "1234" }
                    .shouldNotLeak()
            }

            test("orgnummer that is not 9 digits") {
                shouldThrow<IllegalArgumentException> {
                    Budstikka.dineSykmeldteVarselCreate(
                        eventId = EVENT_ID,
                        reference = SYNTHETIC_REFERENCE,
                        sykmeldt = SYNTHETIC_SYKMELDT,
                        orgnummer = Orgnummer("12"),
                        oppgavetype = Oppgavetype.DIALOGMOTE_INNKALLING,
                        text = SYNTHETIC_TEXT,
                    )
                }.message!!
                    .also { it shouldContain "orgnummer" }
                    .also { it shouldNotContain "12" }
                    .shouldNotLeak()
            }

            test("blank journalpostId") {
                shouldThrow<IllegalArgumentException> {
                    Budstikka.brevCreate(
                        eventId = EVENT_ID,
                        reference = SYNTHETIC_REFERENCE,
                        sykmeldt = SYNTHETIC_SYKMELDT,
                        journalpostId = "",
                    )
                }.message!!.also { it shouldContain "journalpostId" }.shouldNotLeak()
            }

            test("blank journalpostId in brevFallback") {
                shouldThrow<IllegalArgumentException> {
                    Budstikka.brukervarselCreate(
                        eventId = EVENT_ID,
                        reference = SYNTHETIC_REFERENCE,
                        sykmeldt = SYNTHETIC_SYKMELDT,
                        varseltype = Varseltype.BESKJED,
                        text = SYNTHETIC_TEXT,
                        brevFallback = BrevFallback(journalpostId = " "),
                    )
                }.message!!.also { it shouldContain "brevFallback.journalpostId" }.shouldNotLeak()
            }

            test("blank microfrontendId") {
                shouldThrow<IllegalArgumentException> {
                    Budstikka.microfrontendEnable(
                        eventId = EVENT_ID,
                        reference = SYNTHETIC_REFERENCE,
                        sykmeldt = SYNTHETIC_SYKMELDT,
                        microfrontendId = " ",
                    )
                }.message!!.also { it shouldContain "microfrontendId" }.shouldNotLeak()
            }

            test("blank microfrontendId on disable") {
                shouldThrow<IllegalArgumentException> {
                    Budstikka.microfrontendDisable(
                        eventId = EVENT_ID,
                        reference = SYNTHETIC_REFERENCE,
                        sykmeldt = SYNTHETIC_SYKMELDT,
                        microfrontendId = "",
                    )
                }.message!!.also { it shouldContain "microfrontendId" }.shouldNotLeak()
            }

            test("microfrontend visibleUntil outside the allowed window") {
                listOf(
                    Clock.System.now() + 336.days,
                ).forEach { visibleUntil ->
                    shouldThrow<IllegalArgumentException> {
                        Budstikka.microfrontendEnable(
                            eventId = EVENT_ID,
                            reference = SYNTHETIC_REFERENCE,
                            sykmeldt = SYNTHETIC_SYKMELDT,
                            microfrontendId = SYNTHETIC_MICROFRONTEND_ID,
                            visibleUntil = visibleUntil,
                        )
                    }.message!!
                        .also { it shouldContain "visibleUntil" }
                        .also { it shouldNotContain visibleUntil.toString() }
                        .shouldNotLeak()
                }
            }

            test("kalenderavtale that ends before it starts") {
                shouldThrow<IllegalArgumentException> {
                    Budstikka.kalenderavtaleCreate(
                        eventId = EVENT_ID,
                        reference = SYNTHETIC_REFERENCE,
                        orgnummer = SYNTHETIC_ORGNUMMER,
                        sykmeldt = SYNTHETIC_SYKMELDT,
                        sakstype = Arbeidsgiversak.Type.DIALOGMOTE,
                        text = SYNTHETIC_TEXT,
                        link = SYNTHETIC_LINK,
                        startAt = Instant.parse("2026-01-01T09:00:00Z"),
                        endAt = Instant.parse("2026-01-01T08:00:00Z"),
                    )
                }.message!!.also { it shouldContain "endAt" }.shouldNotLeak()
            }

            test("blank email on a kalenderavtale") {
                shouldThrow<IllegalArgumentException> {
                    Budstikka.kalenderavtaleCreate(
                        eventId = EVENT_ID,
                        reference = SYNTHETIC_REFERENCE,
                        orgnummer = SYNTHETIC_ORGNUMMER,
                        sykmeldt = SYNTHETIC_SYKMELDT,
                        sakstype = Arbeidsgiversak.Type.DIALOGMOTE,
                        text = SYNTHETIC_TEXT,
                        link = SYNTHETIC_LINK,
                        startAt = Instant.parse("2026-01-01T09:00:00Z"),
                        email = Kalenderavtale.EmailNotification.html(SYNTHETIC_EMAIL_TITLE, " "),
                    )
                }.message!!.also { it shouldContain "email.body" }.shouldNotLeak()
            }

            test("kalenderavtale update without any change") {
                shouldThrow<IllegalArgumentException> {
                    Budstikka.kalenderavtaleUpdate(
                        eventId = EVENT_ID,
                        reference = SYNTHETIC_REFERENCE,
                        orgnummer = SYNTHETIC_ORGNUMMER,
                        sykmeldt = SYNTHETIC_SYKMELDT,
                        sakstype = Arbeidsgiversak.Type.DIALOGMOTE,
                    )
                }.message!!.also { it shouldContain "tilstand" }.shouldNotLeak()
            }
        }
    })

/** Every concrete variant under a sealed contract type, found through the hierarchy, not a hand-list. */
private fun KClass<out DispatchContent>.concreteVariants(): Set<KClass<out DispatchContent>> =
    if (isSealed) sealedSubclasses.flatMap { it.concreteVariants() }.toSet() else setOf(this)
