# Migrering: esyfovarsel → syfo-budstikka

En flyt flyttes som en hel prosess. Systemet som behandler opprettelsen
beholder ansvaret for alle senere oppdateringer og ferdigstillinger. Det
hindrer dobbeltvarsling og at budstikka prøver å lukke en referanse som bare
esyfovarsel kjenner.

## Kildegrunnlag

Fakta om esyfovarsel i dette dokumentet ble kontrollert 2026-08-07 mot
[`navikt/esyfovarsel` commit
`4a29705189f584f5caa9371bc5ae51caffef379e`](https://github.com/navikt/esyfovarsel/commit/4a29705189f584f5caa9371bc5ae51caffef379e).
Observasjonene gjelder denne revisjonen og må kontrolleres på nytt før en
senere cutover.

## Bekreftet i esyfovarsel

- `VarselBusKafkaConsumer` leser `team-esyfo.varselbus` og sender hendelsen til
  `VarselBusService`.
- En hendelse med `ferdigstill=true` går direkte til `SenderFacade`. Andre
  hendelser rutes etter type til en spesifikk service. Hendelser til sykmeldte
  behandles også av microfrontend-flyten.
- Når esyfovarsel oppretter en leveranse, lagrer `SenderFacade` kanal og
  ekstern referanse i `UTSENDT_VARSEL`.
- Ved ferdigstilling finner `SenderFacade` uferdigstilte rader etter sykmeldt,
  virksomhet og hendelsestype. Den bruker deretter den lagrede eksterne
  referansen til å lukke riktig kanal.
- Den felles hendelsesformen har ingen obligatorisk, kanal-uavhengig referanse
  som en ny tjeneste kan bruke til å lukke alle gamle leveranser. Brev inngår
  heller ikke i esyfovarsels ferdigstillingsoperasjon.

Kanalinventar og kanalspesifikke detaljer eies av
[esyfovarsel-kanalkartet](esyfovarsel-kanalkart.md), ikke av denne planen.
Hvordan dialogmøtevarslene sendes gjennom Budstikka, står i
[dialogmøteguiden](dialogmote.md).

## Foreslått cutover

1. Produsenten setter `varselsystem` til `ESYFOVARSEL` eller `BUDSTIKKA` når
   den oppretter en prosess. Flagget lagres hos produsenten, ikke i budstikka.
2. Produsenten ruter alle senere hendelser for prosessen, inkludert
   ferdigstilling, til systemet flagget peker på. En prosess må aldri sendes til
   begge systemene.
3. For en tilstandsmaskin eller en serie med oppfølgingshendelser er
   migreringsenheten prosessen eller grupperingen, ikke én enkelt hendelse.
   Produsenten må sende opprettelsen og senere hendelser for prosessen med samme
   Kafka-partisjonsnøkkel, slik at rekkefølgen bevares.
4. Hver produsent og hver flyt flyttes separat. Før cutover må budstikka støtte
   alle nødvendige kanaler, oppdateringer og ferdigstillinger for flyten.
5. Produsenten beholder esyfovarsel-rutingen for prosesser merket
   `ESYFOVARSEL` til de er ferdige. Den gamle rutingen kan fjernes først når
   produsenten kan dokumentere at ingen slike prosesser er åpne.
6. En rollback påvirker bare nye prosesser. Eksisterende flagg beholdes, slik
   at de fortsatt rutes til systemet som opprettet dem.
7. En flyt der alle leveranser utløper av seg selv og aldri ferdigstilles kan
   i stedet flippes hardt per type, uten flagg: nye opprettelser går til
   budstikka, og eksisterende leveranser får utløpe i esyfovarsel.
8. Flytt flyter uten lukking først, slik at leveransekjeden bevises med lav
   risiko. Flyter som deler en tilstandsmaskin over flere oppfølgingshendelser
   flyttes sist, alltid på prosessgrense.

### Separate microfrontender for møtebehov og dialogmøte

Den gamle `syfo-dialog`-microfrontenden får kjøre ferdig for eksisterende prosesser. Nye produsenter bruker hver sin ID: `syfo-motebehov` for møtebehov fra syfomotebehov og `syfo-dialogmote` for dialogmøte fra isdialogmote. Ikke gjenbruk `syfo-dialog` mens gamle produsenter fortsatt kan sende kommandoer. Budstikka ordner beslutninger per person og microfrontend-ID, men garanterer ikke rekkefølgen mellom leveranser som allerede er laget; se [sende-varsler.md](sende-varsler.md#opprett-og-lukk). Med separate ID-er påvirker kommandoer for det ene kortet aldri det andre.

Flytt møtebehov først, med målrettet backfill av eksisterende møtebehovsynlighet. Backfill flytter synligheten, ikke rutingen. Prosesser som er opprettet i esyfovarsel, rutes dit til de er ferdige (punkt 5), og esyfovarsel styrer da også `syfo-motebehov` for dem. Før kjøring må det være verifisert at ferdigstilling av en slik prosess slår av `syfo-motebehov`, ikke bare `syfo-dialog`. Verifiser også filter og resultat. Når syfomotebehov senere ruter nye prosesser til Budstikka, kan både esyfovarsel og Budstikka styre `syfo-motebehov` for samme person. Separate ID-er isolerer ikke disse to avsenderne: ferdigstilling av en gammel prosess i esyfovarsel kan skjule kortet for en nyere prosess i Budstikka. Cutover-verifikasjonen må dekke overlapp mellom gammel og ny ruting for samme person. Dialogmøte-cutover venter på avklaring av visning og synlighet når flere møter overlapper; se [#417](https://github.com/navikt/syfo-budstikka/issues/417). Dette er separat fra møtebehov-sporet. Se også [dialogmøteguiden](dialogmote.md#separate-microfrontender) og [ADR 0020](adr/0020-separate-microfrontend-ider-isolerer-migreringen.md).

## Åpen produktbeslutning: møtebehov

`MotebehovVarselService` sender bare varsel til nærmeste leder når den
sykmeldte har en `SENDT` sykmelding for den aktuelle virksomheten. Dette er en
egen domeneregel og ikke en del av KRR-gaten.

[#167](https://github.com/navikt/syfo-budstikka/issues/167) eier beslutningen
om regelen skal ligge hos produsenten, budstikka eller utgå. Cutover for denne
flyten må ikke anta samme oppførsel før produktansvarlig har valgt og
akseptansekriteriene i saken er oppfylt.

## Lagret beslutningsgrunnlag for arbeidsgivervarsel

Første utrulling av V12 og den nye Decision-/Delivery-koden krever **kort, kontrollert stopp/start
uten overlapp mellom gammel og ny worker-kode**. En vanlig rullerende utrulling er ikke trygg:
gamle Delivery-readers ignorerer snapshotkolonnene og kan sende en ny `RESOLVED`-rad etter et nytt
registeroppslag. En aktiveringsbryter løser ikke dette og er ikke innført.

1. Stopp gammel Budstikka-kode kontrollert og vent til alle gamle workers og pågående
   transaksjoner er avsluttet. Kafka- og databasekøene skal beholdes; ikke slett, requeue eller
   backfill leveranser for å omgå overgangen.
2. Start bare ny kode. Flyway kjører expand-migreringen V12 ved oppstart; den tar inbox-lås før
   delivery-lås og har `lock_timeout=5s`. Etter at alle beslutningsporter er passert, lagrer
   Decision lederens fødselsnummer, e-postliste, relasjons-id og eventuelt navn atomisk med inbox
   og leveranse. Nye leveranser får `RESOLVED`; et manglende navn er gyldig og aktiverer ikke
   legacy-oppslag. Delivery bruker dette snapshotet også ved nye forsøk. Gamle
   `READY`/`CLAIMED`-rader beholder `LEGACY` og kan fullføres med den eksplisitte reserven for
   arbeidsgivervarsler. Kalenderavtaler har ingen gamle writers eller legacy-reserve.
3. Kontroller at ingen gammel kode kjører, og følg køene, oppslagsfeil og den faste loggmeldingen
   «Resolving legacy delivery snapshot». Kartlegg gjenstående `LEGACY`-rader i `READY`/`CLAIMED`
   uten å hente personfelter: `SELECT state, count(*) FROM delivery WHERE snapshot_state = 'LEGACY'
   GROUP BY state;`. Ikke bruk fravær av loggmeldingen alene som bevis på at køen er tømt.
4. Produsenter kan først utelate Nærmeste leder-lenken når alle Budstikka-instansene kjører den nye
   runtime-koden, ikke bare når kontraktversjonen er oppdatert. Tilbakerulling til gammel kode
   krever også stopp/start og en særskilt vurdering av allerede lagrede `RESOLVED`-rader og
   meldinger uten lenke. Ikke start gamle readers på den nye køen.

En **senere, separat utrulling** skal fjerne `LegacyDeliverySnapshotResolver`, fjerne gammel
skrivekompatibilitet og stramme gjenværende krav etter at ingen gamle skrivere eller
`LEGACY`-leveranser i `READY`/`CLAIMED` finnes. Terminal historikk beholdes til vanlig retensjon
sletter den. Denne oppryddingen er ikke levert med V12, og #364 er ikke ferdig ryddet før den er
gjennomført. Det ligger ingen stage-2-migrering i samme release: Flyway kjører alle migreringene ved
oppstart. `CHECK NOT VALID` ville heller ikke unntatt gamle rader fra sjekk ved UPDATE.

Dette er operatørveiledning, ikke en utført produksjonsoperasjon.

## Stabil identitet for arbeidsgivervarsler

Et arbeidsgivervarsel med `sakstype` bruker en fast id fra virksomhet og `reference` som Fagers
`eksternId`. Varsler uten `sakstype` beholder hendelsesbasert identitet, altså id-en til
inbox-hendelsen, som før. Budstikka regner ut identiteten ved hvert forsøk fra feltene på
leveransen, så overgangen krever ingen databasemigrering.

Eldre Budstikka-kode gir alle arbeidsgivervarsler hendelsesbasert identitet, også dem med
`sakstype`, og lar lukkinger feile terminalt. Ta derfor `sakstype` i bruk først når alle
instansene kjører den nye koden. Ved tilbakerulling må produsentene stanse nye `sakstype`-kall til
den nye koden er rullet ut igjen. Opprettelser som allerede venter, sendes da med hendelsesbasert
identitet og kan senere ikke lukkes med `reference`.

Lukking kansellerer ikke en opprettelse som venter eller kommer senere. Produsenten må håndtere
det før en flyt flyttes hit; se [Lukk arbeidsgivervarsel](sende-varsler.md#lukk-arbeidsgivervarsel).
