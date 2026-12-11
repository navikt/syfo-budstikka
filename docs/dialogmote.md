# Dialogmøtevarsler gjennom Budstikka

> Overgangsdokument for flyttingen fra esyfovarsel. Slettes når esyfovarsel er slått av.

Guiden viser hvilke Budstikka-kall isdialogmote bruker for dialogmøtehendelsene som i dag går gjennom esyfovarsel (`SM_DIALOGMOTE_*` og `NL_DIALOGMOTE_*`), og hvilke varsler som skal lukkes. Den nye løsningen skiller dialogmøte og møtebehov i hver sin microfrontend. Generelle regler står i [sende-varsler.md](sende-varsler.md), og cutover per flyt i [migrering.md](migrering.md). Fakta om esyfovarsel er kontrollert mot [`navikt/esyfovarsel` `56ed5eb`](https://github.com/navikt/esyfovarsel/tree/56ed5eb), der tekstene ligger i `VarselTexts.kt`.

## Forutsetninger

- `budstikka-kontrakt` 0.7.0 eller nyere, og skrivetilgang til `team-esyfo.budstikka.v1`.
- `EventId` lagres transaksjonelt med møteendringen og gjenbrukes ved retry.
- Bruk `SendingWindow.ONGOING` der funksjonen har parameteret, så en lukking ikke kan nå fram før en opprettelse som venter på sendevinduet. Unntaket er referatbeskjeden til leder.
- isdialogmote sender bare SM-hendelser når den sykmeldte kan varsles digitalt, og distribuerer brev selv. Bruk derfor ikke `brevFallback`.

## Referanser

Bruk stabile UUID-er som isdialogmote allerede har, aldri fødselsnummer. isdialogmote må selv huske hvilke referanser som er åpne per møte; esyfovarsel gjør det i dag i tabellen `UTSENDT_VARSEL`.

| Objekt | `reference` | Brukes til |
| --- | --- | --- |
| Brukervarsel | arbeidstakerbrevets uuid | `brukervarselInactivate` |
| Ditt Sykefravær | arbeidstakerbrevets uuid | `dittSykefravaerInactivate` |
| Dine Sykmeldte | arbeidsgiverbrevets uuid | `dineSykmeldteVarselInactivate` |
| Kalenderavtale | arbeidsgiverbrevets uuid for INNKALT, NYTT_TID_STED eller ENDRET | `kalenderavtaleUpdate`; hver tid/sted-versjon er en egen avtale |

## Sykmeldt

Lenkebase i prod er `https://www.nav.no/syk/dialogmoter`. Ekstern varsling er `ExternalNotification.smsOnly()`. Ditt Sykefravær-meldinger får `visibleUntil` = nå + 4 uker.

| Hendelse | Brukervarsel | Ditt Sykefravær |
| --- | --- | --- |
| INNKALT | `OPPGAVE` «Du er innkalt til dialogmøte - vi trenger svaret ditt», lenke `{base}/sykmeldt` | Opprett samme tekst. Lukk tidligere INNKALT, NYTT_TID_STED og ENDRET. |
| NYTT_TID_STED | `OPPGAVE` «Dialogmøtet med Nav er flyttet» | Opprett «Du har mottatt et brev om endret dialogmøte». Lukk som over. |
| ENDRET | `OPPGAVE` «Dialogmøtet med Nav er endret» | Som NYTT_TID_STED |
| AVLYST | `BESKJED` «Dialogmøtet med Nav er avlyst» | Opprett «Du har mottatt et brev om avlyst dialogmøte». Lukk som over. |
| REFERAT | `BESKJED` «Du har mottatt et referat fra dialogmøte», lenke `{base}/sykmeldt/referat/{brevUuid}` | Opprett samme tekst. Lukk som over. |
| LEST | `brukervarselInactivate` for brevet som er lest | Ingen endring |

- **Lukking:** før avlysning, nytt tid/sted, endring og referat sender isdialogmote `brukervarselInactivate` for åpne INNKALT-, NYTT_TID_STED- og ENDRET-varsler.
- **`messageType`:** behold esyfovarsels `ESYFOVARSEL_DIALOGMOTE_<TYPE>` (ENDRET blir `ESYFOVARSEL_DIALOGMOTE_ENDRET`), eller avklar nye verdier med Flex.

## Separate microfrontender

Den gamle `syfo-dialog`-microfrontenden viser dialogmøte eller møtebehov. Den får kjøre ferdig for eksisterende prosesser. Den nye løsningen bruker to separate ID-er:

- `syfo-dialogmote` for dialogmøte, med isdialogmote som produsent.
- `syfo-motebehov` for møtebehov, med syfomotebehov som produsent.

De nye produsentene må ikke bruke `syfo-dialog` mens gamle produsenter fortsatt kan sende kommandoer. Budstikka ordner beslutninger per person og microfrontend-ID, ikke per møte. En nyere kommando kansellerer bare en ventende planlagt skjuling som ennå ikke er blitt en leveranse. Rekkefølgen mellom leveranser som allerede er laget, er ikke garantert ved retry; se [sende-varsler.md](sende-varsler.md#opprett-og-lukk). Med separate ID-er påvirker kommandoer for det ene kortet aldri det andre.

Møtebehov-sporet flyttes først, med målrettet backfill av eksisterende møtebehovsynlighet. Filter og resultat må verifiseres før backfill kjøres. Dialogmøteflaten tas ikke i bruk før visning og synlighet ved flere samtidige møter er avklart i [#417](https://github.com/navikt/syfo-budstikka/issues/417). Dagens sykmeldtflater viser høyst ett dialogmøtepanel: både dialogmote-frontend (`DialogmoteData.moteinnkalling`) og microfrontenden velger det ut fra siste relevante brev, der `REFERAT_ENDRET` er utelatt, ikke fra en liste over møter. Ikke utled en regel for `visibleUntil` eller skjuling per møte fra dette dokumentet.

## Nærmeste leder

Ved beslutning slår Budstikka opp aktiv nærmeste leder, og navnet til den sykmeldte når en sak trenger det. Levering, nye forsøk og sakoperasjoner bruker det lagrede grunnlaget og gjør ingen nye oppslag, også for kalenderavtaler. Reglene for oppslag og feil (`MISSING_ACTIVE_LEADER`, `MISSING_EMAIL_ADDRESS`) står i [sende-varsler.md](sende-varsler.md#sak-og-kalenderavtale). Et manglende navn er gyldig og gir saken den generelle tittelen «Dialogmøte».

Arbeidsgivervarsler og kalenderavtaler til nærmeste leder bruker `sakstype = Arbeidsgiversak.Type.DIALOGMOTE`; isdialogmote sender ingen sak. Budstikka legger alt i lederrelasjonens dialogmøtesak, med lenke til Dine Sykmeldte basert på den lagrede relasjons-id-en. syfomotebehov bruker samme sakstype, så møtebehov havner i samme sak. E-posttekstene er HTML; bruk `Kalenderavtale.EmailNotification.html` og `Arbeidsgivervarsel.HtmlEmailNotification` med statisk markup.

For et `Arbeidsgivervarsel` til nærmeste leder er lenken valgfri i overloadene med `sakstype`. Uten egen lenke peker varselet til lederens side i Dine Sykmeldte. Eldre generiske `arbeidsgivervarselCreate`-overloads krever fortsatt en lenke, og det samme gjør `kalenderavtaleCreate` og Altinn-mottakere. Reglene for egne arbeidsgivervarsel-lenker og for oppslag per kalenderoperasjon står i [sende-varsler.md](sende-varsler.md#sak-og-kalenderavtale).

Produsenter kan først utelate lenken til nærmeste leder når hele Budstikka-runtime er rullet ut med støtte for standardlenken, ikke bare når produsenten har oppdatert kontraktversjonen. Utrulling og håndtering av gamle leveranser står i [migreringsveiledningen](migrering.md#lagret-beslutningsgrunnlag-for-arbeidsgivervarsel).

| Hendelse | Kall, i denne rekkefølgen |
| --- | --- |
| INNKALT | `dineSykmeldteVarselCreate(DIALOGMOTE_INNKALLING, "Innkalling til dialogmøte")`, deretter `kalenderavtaleCreate(reference = arbeidsgiverbrevUuid, text = "Dialogmøte med {fornavn}", startAt = møtetidspunkt, email = innkallingstekstene, saksstatus = UNDER_BEHANDLING)` |
| NYTT_TID_STED, ENDRET | `dineSykmeldteVarselCreate(DIALOGMOTE_ENDRING, "Endring av dialogmøte")`, `kalenderavtaleUpdate(forrige referanse, tilstand = AVLYST)` uten e-post, deretter `kalenderavtaleCreate` med ny referanse, nytt tidspunkt, endringstekstene og `saksstatus = UNDER_BEHANDLING` |
| AVLYST | `dineSykmeldteVarselCreate(DIALOGMOTE_AVLYSNING, "Avlysning av dialogmøte")`, deretter `kalenderavtaleUpdate(tilstand = AVLYST, email = avlysningstekstene, saksstatus = FERDIG)` |
| REFERAT | `kalenderavtaleUpdate(tilstand = AVHOLDT)` uten e-post, deretter `arbeidsgivervarselCreate(recipient = NarmesteLeder(sykmeldt), htmlEmail = referattekstene, sakstype = DIALOGMOTE, text = "Du har mottatt et referat fra dialogmøte", saksstatus = FERDIG)` |
| SVAR | `kalenderavtaleUpdate` med `ARBEIDSGIVER_HAR_GODTATT` (KOMMER), `ARBEIDSGIVER_VIL_AVLYSE` (KOMMER_IKKE) eller `ARBEIDSGIVER_VIL_ENDRE_TID_ELLER_STED` (NYTT_TID_STED), og `dineSykmeldteVarselInactivate` for møtets åpne Dine Sykmeldte-referanser |

Ved nytt tidspunkt får lederen én e-post, på den nye avtalen, ikke to som i dag.

**Lederbytte:** nytt innhold havner automatisk i den nye lederens sak. En oppdatering av en eksisterende avtale treffer avtalen i den gamle saken, mens e-post og status går til den nye lederen. Trenger produktet at den nye lederen ser avtalen, avlyser isdialogmote den gamle uten e-post og oppretter en ny.

## Uten nærmeste leder

`AG_VARSEL_ALTINN_RESSURS` sendes i dag av syfo-dokumentporten når isdialogmote mangler nærmeste leder. Dokumentporten skal bruke `arbeidsgivervarselCreate` med `Arbeidsgivervarsel.AltinnResource`, `sykmeldt`, `sakstype = DIALOGMOTE` og dialog-id-en sin som `sakId`, så alle varsler om samme ansatte og virksomhet havner i samme sak.

## Endringer fra esyfovarsel

- Saken gjelder lederrelasjonen, ikke ett møte, så statusen gjelder alle lederens dialogmøter og møtebehov for den ansatte.
- esyfovarsel lukker alle åpne Dine Sykmeldte-varsler for leder, ansatt og virksomhet ved svar. isdialogmote lukker bare møtets egne.
- Budstikka prøver sak- og kalenderkall på nytt innenfor attempt-budsjettet; esyfovarsel gjør ikke det.
- esyfovarsel sender ikke noe til Dine Sykmeldte ved referat. `DIALOGMOTE_REFERAT` finnes hvis produktet ønsker det.
