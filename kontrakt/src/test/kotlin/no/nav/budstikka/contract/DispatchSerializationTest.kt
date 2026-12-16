// Wire-level tests: the envelope and the serialised content DTOs are the subject here.
@file:OptIn(InternalBudstikkaWire::class)

package no.nav.budstikka.contract

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.util.UUID
import kotlin.time.Instant

class DispatchSerializationTest :
    FunSpec({
        context("serialization roundtrip preserves all variants") {
            val variants: List<Pair<String, DispatchContent>> =
                listOf(
                    "BrukervarselCreate" to
                        BrukervarselCreate(
                            personIdentifier = SYNTHETIC_SYKMELDT,
                            varseltype = Varseltype.OPPGAVE,
                            text = "Du har en oppgave",
                            link = "https://nav.no/x",
                            visibleUntil = Instant.parse("2026-01-01T00:00:00Z"),
                            externalVarsling = ExternalNotification.smsAndEmail(smsText = SYNTHETIC_SMS_TEXT),
                            brevFallback = BrevFallback(journalpostId = "jp-1"),
                            sendingWindow = SendingWindow.BUDSTIKKA_OPENING_HOURS,
                        ),
                    "LedervarselCreate" to
                        LedervarselCreate(
                            sykmeldt = SYNTHETIC_SYKMELDT,
                            orgnummer = SYNTHETIC_ORGNUMMER,
                            oppgavetype = Oppgavetype.DIALOGMOTE_INNKALLING,
                            text = "Din ansatte",
                        ),
                    "DittSykefravaerCreate" to
                        DittSykefravaerCreate(
                            personIdentifier = SYNTHETIC_SYKMELDT,
                            text = "Nytt på Ditt sykefravær",
                            messageType = "DIALOGMOTE",
                        ),
                    "ArbeidsgivervarselCreate-NL-without-external-varsling" to
                        ArbeidsgivervarselCreate(
                            orgnummer = SYNTHETIC_ORGNUMMER,
                            recipient = NarmesteLeder(sykmeldt = SYNTHETIC_SYKMELDT),
                            tag = "Dialogmøte",
                            text = "Dialogmøte",
                            link = "https://nav.no/ag",
                            meldingstype = ArbeidsgiverMeldingstype.OPPGAVE,
                            sakstilknytning = Sakstilknytning(sakId = "sak-1"),
                        ),
                    "ArbeidsgivervarselCreate-NL-with-external-varsling" to
                        ArbeidsgivervarselCreate(
                            orgnummer = SYNTHETIC_ORGNUMMER,
                            recipient =
                                NarmesteLeder(
                                    sykmeldt = SYNTHETIC_SYKMELDT,
                                    externalVarsling =
                                        NarmesteLederExternalVarsling(
                                            emailTitle = "E-posttittel",
                                            emailText = "<p>E-posttekst</p>",
                                            emailBodyFormat = EmailBodyFormat.HTML,
                                        ),
                                ),
                            tag = "Dialogmøte",
                            text = "Dialogmøte",
                            link = "https://nav.no/ag",
                        ),
                    "ArbeidsgivervarselCreate-Altinn-without-external-varsling" to
                        ArbeidsgivervarselCreate(
                            orgnummer = SYNTHETIC_ORGNUMMER,
                            recipient = AltinnResource(resource = "nav_syfo_dialogmote"),
                            tag = "Oppfølging",
                            text = "Oppfølging",
                            link = "https://nav.no/ag",
                        ),
                    "ArbeidsgivervarselCreate-Altinn-with-external-varsling" to
                        ArbeidsgivervarselCreate(
                            orgnummer = SYNTHETIC_ORGNUMMER,
                            recipient =
                                AltinnResource(
                                    resource = "nav_syfo_dialogmote",
                                    externalVarsling =
                                        AltinnExternalVarsling(
                                            emailTitle = "E-posttittel",
                                            emailText = "<p>E-posttekst</p>",
                                            smsText = "SMS-tekst",
                                            emailBodyFormat = EmailBodyFormat.HTML,
                                        ),
                                ),
                            tag = "Oppfølging",
                            text = "Oppfølging",
                            link = "https://nav.no/ag",
                        ),
                    "BrevCreate" to
                        BrevCreate(
                            personIdentifier = SYNTHETIC_SYKMELDT,
                            journalpostId = "jp-2",
                        ),
                    "MicrofrontendEnable" to
                        MicrofrontendEnable(
                            personIdentifier = SYNTHETIC_SYKMELDT,
                            microfrontendId = "mf-1",
                        ),
                    "MicrofrontendDisable" to
                        MicrofrontendDisable(
                            personIdentifier = SYNTHETIC_SYKMELDT,
                            microfrontendId = "mf-1",
                        ),
                    "BrukervarselInactivate" to
                        BrukervarselInactivate(reference = "ref-123", sykmeldt = SYNTHETIC_SYKMELDT),
                    "LedervarselInactivate" to
                        LedervarselInactivate(reference = "ref-123", sykmeldt = SYNTHETIC_SYKMELDT),
                    "DittSykefravaerInactivate" to
                        DittSykefravaerInactivate(reference = "ref-123", sykmeldt = SYNTHETIC_SYKMELDT),
                    "ArbeidsgivervarselInactivate" to
                        ArbeidsgivervarselInactivate(
                            reference = "ref-123",
                            orgnummer = SYNTHETIC_ORGNUMMER,
                        ),
                    "ArbeidsgiveroppgaveUpdate" to
                        ArbeidsgiveroppgaveUpdate(SYNTHETIC_ORGNUMMER, Sakstype.DIALOGMOTE, Arbeidsgiveroppgavetilstand.UTGAATT),
                    "ArbeidsgivervarselCreate med sakstype" to
                        ArbeidsgivervarselCreate(
                            orgnummer = SYNTHETIC_ORGNUMMER,
                            recipient =
                                AltinnResource(
                                    resource = "nav_syfo_dialogmote",
                                    externalVarsling = AltinnExternalVarsling("Tittel", "E-post", "SMS"),
                                    sykmeldt = SYNTHETIC_SYKMELDT,
                                    sakId = "dialog-1",
                                ),
                            text = "Referat",
                            link = "https://nav.no/ag",
                            sakstype = Sakstype.DIALOGMOTE,
                            saksstatus = Saksstatus.FERDIG,
                        ),
                    "KalenderavtaleCreate" to
                        KalenderavtaleCreate(
                            orgnummer = SYNTHETIC_ORGNUMMER,
                            recipient =
                                NarmesteLeder(
                                    sykmeldt = SYNTHETIC_SYKMELDT,
                                    externalVarsling = NarmesteLederExternalVarsling("Tittel", "E-post"),
                                ),
                            sakstype = Sakstype.DIALOGMOTE,
                            text = "Dialogmøte",
                            link = "https://nav.no/ag",
                            startAt = Instant.parse("2026-11-02T09:00:00Z"),
                            endAt = Instant.parse("2026-11-02T10:00:00Z"),
                            lokasjon = Kalenderavtalelokasjon("Gate 1", "0001", "Oslo"),
                            digital = true,
                            tilstand = Kalenderavtaletilstand.ARBEIDSGIVER_HAR_GODTATT,
                        ),
                    "KalenderavtaleUpdate" to
                        KalenderavtaleUpdate(
                            orgnummer = SYNTHETIC_ORGNUMMER,
                            recipient = NarmesteLeder(sykmeldt = SYNTHETIC_SYKMELDT),
                            sakstype = Sakstype.OPPFOLGINGSPLAN,
                            tilstand = Kalenderavtaletilstand.AVLYST,
                            text = "Avlyst",
                        ),
                )

            variants.forEach { (name, content) ->
                test("roundtrip preserves $name") {
                    roundtrip(content) shouldBe envelope(content)
                }
            }
        }

        test("polymorphic discriminator uses a stable type name") {
            dispatchJson.encodeToString(
                envelope(
                    BrevCreate(
                        SYNTHETIC_SYKMELDT,
                        "jp-9",
                    ),
                ),
            ) shouldContain "\"type\":\"BrevCreate\""
        }

        test("ArbeidsgiverRecipient wire form retains recipient type and external varsling fields") {
            val altinnPayload =
                dispatchJson.encodeToString(
                    envelope(
                        ArbeidsgivervarselCreate(
                            orgnummer = SYNTHETIC_ORGNUMMER,
                            recipient =
                                AltinnResource(
                                    "nav_syfo_dialogmote",
                                    AltinnExternalVarsling(
                                        emailTitle = "Tittel",
                                        smsText = "SMS",
                                        emailText = "E-post",
                                    ),
                                ),
                            tag = "Dialogmøte",
                            text = "Tekst",
                            link = "https://nav.no",
                        ),
                    ),
                )
            val narmesteLederPayload =
                dispatchJson.encodeToString(
                    envelope(
                        ArbeidsgivervarselCreate(
                            orgnummer = SYNTHETIC_ORGNUMMER,
                            recipient =
                                NarmesteLeder(
                                    SYNTHETIC_SYKMELDT,
                                    NarmesteLederExternalVarsling(
                                        emailTitle = "Tittel",
                                        emailText = "E-post",
                                    ),
                                ),
                            tag = "Dialogmøte",
                            text = "Tekst",
                            link = "https://nav.no",
                        ),
                    ),
                )

            altinnPayload shouldContain "\"mottaker\":{\"type\":\"AltinnRessurs\""
            altinnPayload shouldContain
                "\"externalVarsling\":{\"emailTitle\":\"Tittel\",\"emailText\":\"E-post\",\"smsText\":\"SMS\"}"
            narmesteLederPayload shouldContain "\"mottaker\":{\"type\":\"NarmesteLeder\""
            narmesteLederPayload shouldContain
                "\"externalVarsling\":{\"emailTitle\":\"Tittel\",\"emailText\":\"E-post\"}"
            narmesteLederPayload shouldNotContain "\"smsText\""
        }

        test("literal 0.2.0 Arbeidsgivervarsel payloads keep plain-text semantics") {
            val narmesteLederPayload =
                """{"reference":"legacy-nl","content":{"type":"ArbeidsgivervarselCreate","orgnummer":"999999999","mottaker":{"type":"NarmesteLeder","sykmeldt":"00000000000","externalVarsling":{"emailTitle":"Tittel","emailText":"A & <B>"}},"tag":"Oppfølging","text":"Tekst","link":"https://nav.no","meldingstype":"BESKJED","sakstilknytning":null,"visibleUntil":null,"sendingWindow":"BUDSTIKKA_OPENING_HOURS"}}"""
            val altinnPayload =
                """{"reference":"legacy-altinn","content":{"type":"ArbeidsgivervarselCreate","orgnummer":"999999999","mottaker":{"type":"AltinnRessurs","resource":"nav_syfo_dialogmote","externalVarsling":{"emailTitle":"Tittel","emailText":"A & <B>","smsText":"SMS"}},"tag":"Oppfølging","text":"Tekst","link":"https://nav.no","meldingstype":"BESKJED","sakstilknytning":null,"visibleUntil":null,"sendingWindow":"BUDSTIKKA_OPENING_HOURS"}}"""

            val narmesteLeder =
                (dispatchJson.decodeFromString<Dispatch>(narmesteLederPayload).content as ArbeidsgivervarselCreate)
                    .recipient as NarmesteLeder
            val altinn =
                (dispatchJson.decodeFromString<Dispatch>(altinnPayload).content as ArbeidsgivervarselCreate)
                    .recipient as AltinnResource

            narmesteLeder.externalVarsling shouldBe
                NarmesteLederExternalVarsling(emailTitle = "Tittel", emailText = "A & <B>")
            altinn.externalVarsling shouldBe
                AltinnExternalVarsling(emailTitle = "Tittel", emailText = "A & <B>", smsText = "SMS")
        }

        context("Arbeidsgivervarsel link") {
            fun payload(mottaker: String) =
                """{"reference":"ref-1","content":{"type":"ArbeidsgivervarselCreate","orgnummer":"${SYNTHETIC_ORGNUMMER.value}",""" +
                    """"mottaker":$mottaker,"text":"Hei","sakstype":"DIALOGMOTE"}}"""

            test("a Nærmeste leder notification without link is read and encodes without the field") {
                val content =
                    dispatchJson
                        .decodeFromString<Dispatch>(
                            payload("""{"type":"NarmesteLeder","sykmeldt":"${SYNTHETIC_SYKMELDT.value}"}"""),
                        ).content as ArbeidsgivervarselCreate

                content.link shouldBe null
                dispatchJson.encodeToString(envelope(content)) shouldNotContain "\"link\""
            }

            test("an Altinn notification without link is rejected on receipt") {
                shouldThrow<IllegalArgumentException> {
                    dispatchJson.decodeFromString<Dispatch>(
                        payload(
                            """{"type":"AltinnRessurs","resource":"nav_syfo_dialogmote",""" +
                                """"sykmeldt":"${SYNTHETIC_SYKMELDT.value}","sakId":"dialog-1"}""",
                        ),
                    )
                }.message shouldBe "link is required for an Altinn resource"
            }
        }

        test("partitionKey is not serialized (computed getter without backing field)") {
            dispatchJson.encodeToString(envelope(BrevCreate(SYNTHETIC_SYKMELDT, "jp-9"))) shouldNotContain "partitionKey"
        }

        context("SendingWindow null-tolerance (legacy messages produced before non-null migration)") {
            test("BrukervarselCreate with sendingWindow: null maps to BUDSTIKKA_OPENING_HOURS") {
                val payload =
                    """{"reference":"ref-1","content":{"type":"BrukervarselCreate","personIdentifier":"${SYNTHETIC_SYKMELDT.value}","varseltype":"BESKJED","text":"Hei","sendingWindow":null}}"""
                val dispatch = dispatchJson.decodeFromString<Dispatch>(payload)
                (dispatch.content as BrukervarselCreate).sendingWindow shouldBe SendingWindow.BUDSTIKKA_OPENING_HOURS
            }

            test("ArbeidsgivervarselCreate with sendingWindow: null maps to BUDSTIKKA_OPENING_HOURS") {
                val payload =
                    """{"reference":"ref-2","content":{"type":"ArbeidsgivervarselCreate","orgnummer":"${SYNTHETIC_ORGNUMMER.value}","mottaker":{"type":"AltinnRessurs","resource":"nav_syfo_dialogmote"},"tag":"Dialogmøte","text":"Hei","link":"https://nav.no","sendingWindow":null}}"""
                val dispatch = dispatchJson.decodeFromString<Dispatch>(payload)
                (dispatch.content as ArbeidsgivervarselCreate).sendingWindow shouldBe SendingWindow.BUDSTIKKA_OPENING_HOURS
            }

            test("LedervarselCreate with sendingWindow: null maps to ONGOING") {
                val payload =
                    """{"reference":"ref-3","content":{"type":"LedervarselCreate","sykmeldt":"${SYNTHETIC_SYKMELDT.value}","orgnummer":"${SYNTHETIC_ORGNUMMER.value}","oppgavetype":"DIALOGMOTE_INNKALLING","text":"Hei","sendingWindow":null}}"""
                val dispatch = dispatchJson.decodeFromString<Dispatch>(payload)
                (dispatch.content as LedervarselCreate).sendingWindow shouldBe SendingWindow.ONGOING
            }

            test("legacy LedervarselCreate link is accepted and dropped") {
                val legacyPayload =
                    """{"reference":"ref-legacy","content":{"type":"LedervarselCreate",""" +
                        """"sykmeldt":"${SYNTHETIC_SYKMELDT.value}","orgnummer":"${SYNTHETIC_ORGNUMMER.value}",""" +
                        """"oppgavetype":"DIALOGMOTE_INNKALLING","text":"Hei","link":"https://nav.no/legacy",""" +
                        """"visibleUntil":null,"sendingWindow":"ONGOING"}}"""

                val dispatch = dispatchJson.decodeFromString<Dispatch>(legacyPayload)

                dispatch.content shouldBe
                    LedervarselCreate(
                        sykmeldt = SYNTHETIC_SYKMELDT,
                        orgnummer = SYNTHETIC_ORGNUMMER,
                        oppgavetype = Oppgavetype.DIALOGMOTE_INNKALLING,
                        text = "Hei",
                    )
                dispatchJson.encodeToString(dispatch) shouldNotContain "\"link\""
            }
        }

        context("ExternalVarsling -> ExternalNotification rename is invisible on the wire") {
            // This nested object carries no class discriminator (unlike DispatchContent's `type`
            // field), so nothing here depends on the Kotlin class name: only the field name
            // `externalVarsling` and its own property names are on the wire. This payload is
            // shaped exactly like a message already produced before the class was renamed from
            // ExternalVarsling to ExternalNotification, and must keep decoding unchanged.
            val legacyPayload =
                """{"reference":"ref-legacy","content":{"type":"BrukervarselCreate",""" +
                    """"personIdentifier":"${SYNTHETIC_SYKMELDT.value}","varseltype":"BESKJED","text":"Hei",""" +
                    """"link":null,"visibleUntil":null,""" +
                    """"externalVarsling":{"channels":["SMS","EMAIL"],"smsText":"$SYNTHETIC_SMS_TEXT",""" +
                    """"emailTitle":null,"emailText":null},"brevFallback":null,""" +
                    """"sendingWindow":"BUDSTIKKA_OPENING_HOURS"}}"""

            test("a pre-rename payload with the externalVarsling field decodes into ExternalNotification") {
                val dispatch = dispatchJson.decodeFromString<Dispatch>(legacyPayload)
                (dispatch.content as BrukervarselCreate).externalVarsling shouldBe
                    ExternalNotification.smsAndEmail(smsText = SYNTHETIC_SMS_TEXT)
            }

            test("re-encoding the decoded content reproduces the same externalVarsling field name and shape") {
                val dispatch = dispatchJson.decodeFromString<Dispatch>(legacyPayload)
                dispatchJson.encodeToString(dispatch) shouldBe legacyPayload
            }
        }

        test("serialized payload carries the raw value (partitioning needs a real id)") {
            dispatchJson.encodeToString(
                envelope(
                    BrevCreate(
                        SYNTHETIC_SYKMELDT,
                        "jp-9",
                    ),
                ),
            ) shouldContain SYNTHETIC_SYKMELDT.value
        }

        test("a payload encoded by the producer facade decodes back into the same content") {
            val encoded =
                Budstikka.brukervarselCreate(
                    eventId = EventId(UUID.fromString("00000000-0000-4000-8000-000000000003")),
                    reference = "ref-123",
                    sykmeldt = SYNTHETIC_SYKMELDT,
                    varseltype = Varseltype.OPPGAVE,
                    text = SYNTHETIC_TEXT,
                    externalVarsling = ExternalNotification.smsAndEmail(smsText = SYNTHETIC_SMS_TEXT),
                )

            dispatchJson.decodeFromString<Dispatch>(encoded.value) shouldBe
                envelope(
                    BrukervarselCreate(
                        personIdentifier = SYNTHETIC_SYKMELDT,
                        varseltype = Varseltype.OPPGAVE,
                        text = SYNTHETIC_TEXT,
                        externalVarsling = ExternalNotification.smsAndEmail(smsText = SYNTHETIC_SMS_TEXT),
                    ),
                )
        }

        test("an Arbeidsgivervarsel encoded by the producer facade preserves arbitrary strings") {
            val encoded =
                Budstikka.arbeidsgivervarselCreate(
                    eventId = EventId(UUID.fromString("00000000-0000-4000-8000-000000000003")),
                    reference = "ref-123",
                    orgnummer = SYNTHETIC_ORGNUMMER,
                    recipient = Arbeidsgivervarsel.NarmesteLeder(SYNTHETIC_SYKMELDT),
                    tag = "producer-owned-tag",
                    text = SYNTHETIC_TEXT,
                    link = "https://nav.no/ag",
                )

            dispatchJson.decodeFromString<Dispatch>(encoded.value) shouldBe
                envelope(
                    ArbeidsgivervarselCreate(
                        orgnummer = SYNTHETIC_ORGNUMMER,
                        recipient = NarmesteLeder(SYNTHETIC_SYKMELDT),
                        tag = "producer-owned-tag",
                        text = SYNTHETIC_TEXT,
                        link = "https://nav.no/ag",
                    ),
                )
        }
    })
