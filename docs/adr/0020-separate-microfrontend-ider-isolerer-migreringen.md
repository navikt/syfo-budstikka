# ADR 0020 — Separate microfrontend-ID-er isolerer migreringen

Status: Besluttet
Dato: 2026-12-04

Den gamle kombinerte `syfo-dialog`-microfrontenden får kjøre ferdig mens nye produsenter tar i bruk separate ID-er: `syfo-motebehov` for møtebehov fra syfomotebehov og `syfo-dialogmote` for dialogmøte fra isdialogmote. Budstikka ordner beslutninger og kansellerer ventende planlagte skjulinger per person og microfrontend-ID, så separate ID-er hindrer at kommandoer for møtebehov og dialogmøte påvirker hverandres kort. De isolerer ikke to avsendere av samme ID: når både esyfovarsel og Budstikka kan styre `syfo-motebehov` for samme person, må cutover-verifikasjonen dekke overlappen. Møtebehov migreres først med målrettet backfill. Dialogmøte-cutover venter til visning og synlighet ved flere samtidige møter er avklart i [#417](https://github.com/navikt/syfo-budstikka/issues/417).
