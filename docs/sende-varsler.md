# Sende varsler med Budstikka

Bruk `no.nav.syfo:budstikka-kontrakt` når en sykefraværsapp skal sende et varsel på
`team-esyfo.budstikka.v1`. [README](../README.md) viser avhengighet og komplett mapping til
`ProducerRecord`.

## Før du sender

Appen trenger minst Kotlin 2.3 og Java 21 og eier sin egen Kafka-producer. NAIS-manifestet må ha
riktig `kafka.pool`: `nav-dev` i dev og `nav-prod` i prod. Før appen kan sende, må den ha en
eksplisitt `write` ACL i topic-definisjonene i syfo-budstikka-repoet:
[`nais/topics/kafka-dev.yaml`](../nais/topics/kafka-dev.yaml) og
[`nais/topics/kafka-prod.yaml`](../nais/topics/kafka-prod.yaml).
Kontrakten publiserer ikke `kafka-clients`.

Bruk bare `Budstikka`-fasaden. Den returnerer `EncodedDispatch`, der `topic`, `key`, `value` og
`eventId`-header allerede hører sammen. Rå wire-typer er for Budstikka som konsument og skal ikke
settes sammen i en produsent.

## Støttede funksjoner

| Funksjon | Bruk |
| --- | --- |
| `brukervarselCreate` | Opprett beskjed eller oppgave på Min side. |
| `brukervarselInactivate` | Lukk et tidligere brukervarsel. |
| `dineSykmeldteVarselCreate` | Opprett in-app-aktivitet i Dine Sykmeldte. |
| `dineSykmeldteVarselInactivate` | Lukk en tidligere aktivitet i Dine Sykmeldte. |
| `dittSykefravaerCreate` | Opprett INFO-melding i Ditt Sykefravær. |
| `dittSykefravaerInactivate` | Lukk en tidligere Ditt Sykefravær-melding. |
| `arbeidsgivervarselCreate` | Send varsel til Nærmeste leder eller en Altinn-ressurs, i sak etter `sakstype`. |
| `arbeidsgiveroppgaveComplete` | Marker en oppgave som utført når arbeidsgiveren har gjort det oppgaven ber om. |
| `arbeidsgiveroppgaveExpire` | Marker en oppgave som utgått når den ikke lenger er aktuell. |
| `arbeidsgivervarselDelete` | Slett en beskjed eller oppgave permanent. |
| `brevCreate` | Send et dokument gjennom dokumentdistribusjon. |
| `microfrontendEnable` | Vis en mikrofrontend på Min side. |
| `microfrontendDisable` | Skjul en tidligere aktivert mikrofrontend. |
| `kalenderavtaleCreate` | Opprett en kalenderavtale for Nærmeste leder, i sak etter `sakstype`. |
| `kalenderavtaleUpdate` | Endre tilstand eller tekst på en kalenderavtale. |

`dittSykefravaerCreate` krever `messageType`: en stabil, analytics-synlig kategori som
aldri må inneholde personopplysninger. Budstikka sender alltid downstream-varianten `INFO`
med `lukkbar = true`; produsenten velger ikke presentasjonsvariant. `reference` kobler
opprettelse og lukking, og begge operasjonene må bruke samme `reference` og `sykmeldt`.
Dette er Budstikkas additive producer-API. Flexs eksisterende Kafka-kontrakt på
`flex.ditt-sykefravaer-melding` eies fortsatt av `ditt-sykefravaer-backend`.

## Sendevindu

`brukervarselCreate` og `arbeidsgivervarselCreate` bruker som standard
`BUDSTIKKA_OPENING_HOURS`: mandag til fredag fra kl. 09.00 til kl. 20.00 norsk tid,
unntatt helligdager og julaften. Utenfor vinduet holder Budstikka varselet til vinduet
åpner igjen. `dineSykmeldteVarselCreate` bruker som standard `ONGOING` og sendes med en
gang, men kan velge `BUDSTIKKA_OPENING_HOURS`.

Budstikka sjekker vinduet på nytt rett før varselet leveres. Faller et forsinket varsel
eller et nytt forsøk utenfor vinduet, venter det til neste åpning. Ventetiden teller ikke
som et mislykket forsøk.

Lukking, mikrofrontend, kalenderavtaler og brev, også reservebrev, har ikke sendevindu og
sendes med en gang. Når Min side har mottatt varselet, bestemmer Min side når SMS og
e-post går ut. Min side [revarsler oppgaver automatisk](https://tms-docs.nav.no/varsler/start/#revarsling)
og kan samle eksterne varsler.

Ferdigstiller produsenten et varsel som venter på vinduet, blir varselet likevel sendt når
vinduet åpner. Dette følges opp i [#26](https://github.com/navikt/syfo-budstikka/issues/26).

## Opprett og lukk

`reference` er produsentens egen kobling mellom en opprettelse og en senere lukking. Velg en stabil,
ikke-tom referanse som appen kan finne igjen. For `brukervarselInactivate` og
`dineSykmeldteVarselInactivate` bruker du samme `reference` og samme mottaker som ved opprettelse.

For `arbeidsgivervarselCreate` med `sakstype` identifiserer `reference` ett konkret varsel innen
virksomheten og sakstypen, på tvers av produsenter og mottakere. Bruk en ugjennomsiktig, unik
nøkkel, for eksempel en UUID eller en nøkkel med produsentprefiks. Ikke gjenbruk den for et nytt
varsel eller ved bytte av mottaker. Referansen er forskjellig fra `sakId`: flere varsler kan høre
til samme sak.

Mikrofrontend bruker et enable/disable-par. Min side matcher på mottaker og `microfrontendId`, ikke
på `reference`, men referansen skal fortsatt være med for korrelasjon og egen bokføring. Med
`visibleUntil` planlegger Budstikka en disable som behandles på eller etter tidspunktet.
Tidspunktet kan ligge høyst 335 dager fram; en passert frist gir en umiddelbar disable.
Når Budstikka behandler en nyere enable eller disable for samme mottaker og `microfrontendId`,
kansellerer den en ventende planlagt disable fra en eldre enable. Sender du en ny enable med
senere `visibleUntil`, forlenger du synligheten. Uten `visibleUntil` bestiller du ingen automatisk
skjuling. Kanselleringen gjelder ikke leveranser Budstikka allerede har laget, og rekkefølgen
mellom dem ved retry er ikke garantert. Dette følges i
[#315](https://github.com/navikt/syfo-budstikka/issues/315).
Brev kan ikke lukkes.

Ta automatisk skjuling og forlengelse i bruk først når alle Budstikka-instansene har
runtime-støtten. Stans produsentenes bruk av funksjonen før tilbakerulling. Kartlegg enable-meldinger
som ligger i Kafka eller venter på behandling i inbox, og sørg for at nødvendig skjuling håndteres
før tilbakerullingen. Eldre kode ignorerer `visibleUntil` og lager ingen planlagt disable når den
behandler disse meldingene. En ny sending med samme `EventId` reparerer ikke den manglende planen
så lenge enable-meldingen finnes i inbox.

Lagrede planlagte disables kan fortsatt bli sendt etter tilbakerulling. Eldre kode kansellerer dem
ikke når en nyere enable eller disable behandles.

### Lukk arbeidsgivervarsel

Fra kontrakt 0.8.0 velger produsenten hva som skal skje på Min side – arbeidsgiver.
Bruk `arbeidsgiveroppgaveComplete` når nærmeste leder for eksempel har svart på «Svar møtebehov».
Hvis oppgaven ikke lenger er aktuell fordi Nav allerede har kalt inn til møte, bruker du
`arbeidsgiveroppgaveExpire`. I begge tilfeller ber Budstikka Fager endre status uten å slette
oppgaven eller endre den planlagte slettetiden. En oppgave som allerede er utført, beholder den statusen.

Bruk `arbeidsgivervarselDelete` bare når en beskjed eller oppgave skal fjernes permanent.
Det tilsvarer `arbeidsgivervarselInactivate` i 0.7.0. Sletting kan ikke angres.

Alle tre kallene krever samme `reference`, `orgnummer` og `sakstype` som ved opprettelse.
Lagre en egen `EventId` for hver operasjon og gjenbruk den ved nye forsøk.
Du trenger ingen id fra Fager.

```kotlin
val completed = Budstikka.arbeidsgiveroppgaveComplete(
    eventId = completionEventId,
    reference = notificationReference,
    orgnummer = orgnummer,
    sakstype = Arbeidsgiversak.Type.DIALOGMOTE,
)
```

Ingen av kallene endrer saksstatus eller kalenderavtaler. Fager avbryter eventuelle påminnelser
og tilhørende ekstern varsling når oppgaven blir utført eller utgått. Ikke regn med at lukking
stopper SMS eller e-post bestilt ved opprettelse.

Finner ikke Fager varselet, regner Budstikka lukkingen som håndtert. Lukking kansellerer ikke
en opprettelse som venter på sendevinduet eller et nytt forsøk. Varselet kan derfor komme senere.
Varsler opprettet uten `sakstype` kan ikke lukkes med disse kallene. Rull ut støtte i hele
Budstikka før produsentene tar i bruk de nye statusene. Se [migrering til 0.8.0](releases/kontrakt/0.8.0.md).

## EventId, retry og partisjonering

`EventId` er en teknisk id for én dispatch. Opprett den med `EventId.new()`, lagre den transaksjonelt
sammen med arbeidet som utløser varselet og gjør det før første Kafka-sending. Ved timeout, restart,
outbox-recovery eller annen retry henter appen den samme lagrede id-en. En ny id på retry kan gi et
nytt varsel i stedet for deduplisering.

Kafka-nøkkelen og `EventId` har ulike roller:

- `EncodedDispatch.key` er mottakerens id og holder varsler til samme mottaker ordnet på én partisjon.
  Den er persondata og skal ikke logges.
- `EventId` ligger i headeren `eventId` og brukes til deduplisering og korrelasjon. Den finnes ikke i
  JSON-payloaden.

`EncodedDispatch.value` inneholder varseltekst og identifikatorer. Ikke logg payload, nøkkel eller
fritekst. `reference` er produsentens korrelasjons-id og kan logges når produsenten har et konkret
operasjonelt behov og har vurdert innhold, tilgang og oppbevaringstid. Bruk en ugjennomsiktig intern
id; aldri fødselsnummer, andre direkte personidentifikatorer eller sammensatte forretningsverdier.
Budstikka logger ikke `reference` for arbeidsgivervarsler. Bruk `eventId` for å spore den enkelte
operasjonen og `deliveryId` for å spore leveransen.

## Ekstern varsling og brev

Bare `brukervarselCreate` støtter `ExternalNotification`. Velg
`smsAndEmail`, `smsOnly` eller `emailOnly` når Min side-varselet også skal ha ekstern varsling.

Det samme brukervarselet kan ha `BrevFallback` når et ferdig opprettet journalpostdokument skal
sendes hvis personen ikke kan varsles digitalt. `brevCreate` brukes når appen skal sende et dokument
direkte. Dokumentdistribusjon velger normalt kanal selv; `tvingSentralPrint` er et eksplisitt unntak
for papir.

Dine Sykmeldte har bare in-app-varsel. Ikke legg til SMS- eller e-postforventninger der.
`dineSykmeldteVarselCreate` tar heller ikke en lenke. Dine Sykmeldte plasserer aktiviteten fra
`sykmeldt`, `orgnummer` og `oppgavetype`, og lager selv riktig lenke fra den gjeldende
Nærmeste leder-relasjonen.

`arbeidsgivervarselCreate` bruker enten `Arbeidsgivervarsel.NarmesteLeder(sykmeldt)` eller
`Arbeidsgivervarsel.AltinnResource(resource)`. Bruk mottakerspesifikke `externalNotification`-verdier,
ikke `ExternalNotification`. Nærmeste leder-oppslaget og e-postleveringen skjer i Budstikka.
Den ordinære overloaden behandler `emailText` som ren tekst og escaper den før levering. For HTML,
bruk mottakerens overload med `Arbeidsgivervarsel.HtmlEmailNotification`; Altinn-overloaden krever
også `smsText`. `emailHtmlBody` videresendes da uendret til Arbeidsgivernotifikasjoner. Bruk bare
statisk, reviewet markup; ikke interpoler personopplysninger eller andre ukontrollerte verdier.
Budstikka saniterer ikke HTML-en: overloaden er en eksplisitt tillitsgrense mot produsenten.
`tag` må samsvare med produsentens registrerte merkelapp, og Altinn `resource` må samsvare med
produsentens registrerte Altinn-ressurs i Arbeidsgivernotifikasjoner. Ellers feiler leveringen
terminalt.
Beslutningen feiler terminalt når en aktiv nærmeste leder mangler. Når ekstern varsling er valgt,
feiler beslutningen også terminalt hvis lederen mangler e-postadresse. Til tross for navnet styrer
ikke `visibleUntil` bare synlighet. Feltet planlegger ugjenkallelig hard sletting av varselet og
tilhørende data fra Fagers database og Kafka. Det stopper ikke eksterne varsler som allerede er
planlagt. Uten `visibleUntil` sletter Fager dataene etter fire måneder.

## Sak og kalenderavtale

Alt innhold i Min side – arbeidsgiver hører til en sak, og Budstikka eier sakene. Du velger
`sakstype` (`Arbeidsgiversak.Type`) på `arbeidsgivervarselCreate`, `kalenderavtaleCreate` og
`kalenderavtaleUpdate`. Budstikka legger innholdet i riktig sak og oppretter den ved behov. Typen
bestemmer merkelapp og tittel, for eksempel «Dialogmøte med Lisa Nordmann». Detaljene står i KDoc.

- **Nærmeste leder:** én sak per sakstype og lederrelasjon, med lenke til Dine Sykmeldte. En ny leder
  får sin egen sak. For `arbeidsgivervarselCreate` er `link` valgfri: uten lenke lenker varselet til
  saken. Utelat lenken først når all Budstikka-kode med denne standarden er rullet ut; se
  [release note 0.7.0](releases/kontrakt/0.7.0.md#wire--og-utrullingskompatibilitet).
  Standardlenken er `{dineSykmeldteUrl}/{relationId}`, også uten `sakstype`, og bruker relasjons-id-en
  lagret ved beslutning. En egen lenke bevares, bortsett fra at alle forekomster av den eksakte
  plassholderen `NARMESTE_LEDER_ID` erstattes med lagret relasjons-id, også midt i stien:
  `https://www.nav.no/oppfolgingsplan/NARMESTE_LEDER_ID/detaljer`. En allerede innbakt id byttes ikke.
  Egne arbeidsgivervarsel-lenker må bruke HTTPS med host `nav.no` eller et reelt underdomene, for eksempel
  `www.ekstern.dev.nav.no`, uten userinfo. Ugyldige lenker avvises før inbox-save med `INVALID_LINK`;
  regelen gjelder ikke Altinn eller kalenderavtaler. Lenken sendes til Fager, den hentes ikke over HTTP.
- **Altinn-ressurs:** her finnes ingen lederrelasjon, så du oppgir `sykmeldt` for tittelen og en stabil
  `sakId` per virksomhet og sykmeldt, for eksempel en dialog-id. Arbeidsgiveren ser den, så den er aldri
  et fødselsnummer. Én sak per sakstype, ressurs, virksomhet og `sakId`. `link` er påkrevd.
- **Status:** valgfri `saksstatus` setter sakens status etter innholdet. På `kalenderavtaleUpdate`
  gjelder den nåværende leders sak og settes før oppdateringen. En ny sak får «Mottatt», og uten
  `saksstatus` beholder saken statusen den har.
- **Levetid:** saken slettes med alt innhold fire måneder etter siste varsel, avtale eller status, og
  tidligst fire måneder etter møtet.
- **Kalenderavtale:** `reference` er avtalens identitet; bruk den igjen i `kalenderavtaleUpdate`.
  `link` er alltid påkrevd ved opprettelse; kalenderavtaler har ingen standardlenke.
  Start og slutt kan ikke endres, så ved nytt tidspunkt avlyser du den gamle og oppretter en ny.
- **Begrensninger:** rekkefølgen mellom leveranser er ikke garantert (#315), så et forsinket nytt forsøk
  kan overskrive en nyere oppdatering eller status. Fager dedupliserer ikke oppdateringer av
  kalenderavtaler, så et nytt forsøk kan gi dobbel e-post.
- **Uten sakstype:** overloadene med `tag` og `CaseAssociation` er deprecated. De virker til Fager
  krever sak, og fjernes i første minor-versjon etter at syfo-oppfolgingsplan-backend, den eneste
  kjente brukeren, har gått over til `sakstype`.

Bakgrunnen står i [ADR 0019](adr/0019-budstikka-eier-arbeidsgiversakene-og-produsenten-velger-sakstype.md).

Budstikka lagrer aktiv leder, e-postliste og relasjons-id ved beslutning, før utsending.
Når `sakstype` er satt, lagres også navnet til den sykmeldte hvis registeret har det, for begge
mottakertypene. Null navn gir en generell sakstittel. Leveransen og nye forsøk bruker samme lagrede
verdier, selv om registeret endres. Manglende aktiv leder eller manglende e-post ved bestilt ekstern
varsling avslutter beslutningen med `MISSING_ACTIVE_LEADER` eller `MISSING_EMAIL_ADDRESS`.
Midlertidige oppslagsfeil forsøkes på nytt og gjøres ikke om til manglende navn.

For kalenderavtaler til Nærmeste leder hentes leder og valgfritt navn i Decision ved opprettelse.
Ved oppdatering hentes leder bare når e-post er bestilt eller `saksstatus` er satt, og navn bare
når `saksstatus` er satt. Ren tekst-/tilstandsoppdatering gjør ingen oppslag. E-postadresse er
påkrevd bare ved bestilt ekstern varsling. Mangler gir de samme to feilårsakene på inbox `FAILED`,
ikke Kafka-dead-letter. Kalenderavtaler med Altinn-mottaker gjør ingen oppslag og er fortsatt
ikke støttet av kanalhandleren.

## Feil og personvern

Fasaden validerer obligatoriske felt og kaster `IllegalArgumentException` med parameterets navn,
aldri verdien. Rett data og bruk fortsatt samme lagrede `EventId` når den samme dispatchen forsøkes
på nytt.

Identifikatorer, referanser, journalpost-id-er og varseltekst kan være persondata. En `reference` som
logges etter regelen over, skal behandles som pseudonyme personopplysninger. Andre identifikatorer,
payload, varseltekst og fritekst skal ikke legges i logger, exceptions eller metrics. Eksempler og
tester skal bruke tydelig syntetiske verdier.

## Versjonering og utvikling

Oppgrader kontrakten med semantisk versjonering. Les release-notatene og test produsenten mot ny
versjon før oppgradering. Første versjon, `0.1.0`, er en pilot og er ikke esyfovarsel-paritet.
`1.0.0` vurderes først etter pilot- og paritetsgjennomgang.

Budstikka utvikler fasaden consumer-first: nye funksjoner og additive felt skal ikke tvinge
produsenter over natten. En deprecering skal først dokumenteres med alternativ og migreringsfrist.
En breaking endring i producer-API-et i `0.x` krever ny minor-versjon, release-notat, migrering og en
eksplisitt, reviewet endring av kompatibilitetspolicyen eller -gaten i samme R3-leveranse. Det finnes
ingen ordinær bypass-flag.

Rå wire er utelatt fra JVM-sammenligningen av producer-API-et, men er fortsatt styrt av golden
serialiseringstester og ny-topic-policyen. En Arbeidsgivervarsel-variant som verken er eksponert i et
publisert producer-API eller sendt på topic-et, kan rettes på v1 før første bruk. Etter publisering
eller bruk krever breaking wire-endringer et nytt Kafka-topic, normalt `.v2`, med parallell migrering.

Hver ny release må ha et eget, kontrollert release-notat med riktig versjon og migrering. Publisering
startes bare av en autorisert tagg `kontrakt/vX.Y.Z` fra `main`; workflowen avviser duplikatversjoner og
publiserer først etter kompatibilitets- og consumer-sjekker. Baseline-sjekken krever i tillegg at hver
ny versjon er høyere enn den høyeste publiserte kontraktversjonen: En patch på en eldre minor-linje
(for eksempel `0.2.1` etter at `0.3.0` er publisert) støttes bevisst ikke; rettinger leveres som ny
versjon på toppen av linjen.

Kompatibilitets- og release-gatene for kontraktendringer stopper med vilje når Nav-speilet er nede
eller ligger etter release-taggene; vanlige app- og dokumentasjons-PR-er er ikke avhengige av speilet.
Vent til speilet har tatt igjen releasen, og kjør den feilede jobben på nytt.

Hvis en beskyttet release-tagg finnes, men publisering feilet før pakkeopplasting, blokkerer
kontraktrelevante PR-gater og senere releaser med vilje fordi den autoritative taggen mangler en
eksakt speilet POM. Kjør først de feilede workflow-jobbene på nytt når verken kode eller bytes må
endres. Må koden endres før publisering, skal en vedlikeholder bruke den aksepterte, kontrollerte
ruleset-bypassen til å slette den feilede, upubliserte taggen, deretter merge rettingen og opprette
release-taggen på nytt (eller bruke den eksplisitt valgte erstatningsversjonen); kontroller at verken
pakke eller GitHub Release finnes før en versjon brukes på nytt. Slett eller repoint aldri en tagg
for en versjon der pakken allerede er publisert: pakkeversjoner er uforanderlige.

Før første release må vedlikeholderne konfigurere en aktiv GitHub-tag ruleset som matcher
`refs/tags/kontrakt/v*` uten ekskluderinger og begrenser opprettelse, oppdatering og sletting av tagger.
Workflowen stopper før bygg og publisering uten denne kontrollen.

Kontrollerte bypass-aktører for organisasjon eller team kan finnes som en operasjonell nød- og
styringsmekanisme. Workflowen verifiserer ref-matching og begrensningene for opprettelse, oppdatering
og sletting, men kan ikke kontrollere bypass-aktørene fordi GitHub skjuler dem uten skrivetilgang til
ruleset. Pakkeversjoner er uforanderlige, og preflighten for eksakt versjon hindrer at publiserte bytes
overskrives. Dette er en akseptert R3-risiko og skal omtales i draft-PR-beskrivelsen.

Hvis speilverifisering eller opprettelse av GitHub Release feiler etter opplasting, kjør bare de feilede
jobbene på nytt; pakkeversjonen forblir uforanderlig, og en ny versjon kreves bare ved endrede bytes,
ikke for å prøve etterfølgende verifiserings- eller releasejobber på nytt.

Ved release oppdaterer du avhengighetsversjonen i README og holder fixture-/eksempel-Kafka-client-versjonen
lik hvis den bevisst endres; behold den bevisste Kotlin 2.3.21-gulvpinnen.
