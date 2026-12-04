# ADR 0020 — Separate microfrontend-ID-er isolerer migreringen

Status: Besluttet
Dato: 2026-12-04

Den gamle kombinerte `syfo-dialog`-microfrontenden får kjøre ferdig mens nye produsenter tar i bruk separate ID-er: `syfo-motebehov` for møtebehov og `syfo-dialogmote` for dialogmøte. Siden Budstikka ordner synlighetskommandoer per person og microfrontend-ID, hindrer dette at gamle og nye produsenter skjuler hverandres flater. Møtebehov migreres først med målrettet backfill; dialogmøte-cutover venter til synlighet ved flere samtidige møter er avklart.
