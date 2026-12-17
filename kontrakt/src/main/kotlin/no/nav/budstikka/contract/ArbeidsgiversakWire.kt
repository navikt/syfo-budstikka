@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package no.nav.budstikka.contract

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.Instant

/*
 * Wire types for Arbeidsgivernotifikasjoner. Budstikka owns the sak the content belongs
 * to; the producer chooses its [Sakstype]. All variants partition on the organisation, like
 * [ArbeidsgivervarselCreate].
 */

/** Budstikka-owned sak for content in Arbeidsgivernotifikasjoner. */
@InternalBudstikkaWire
@Serializable
enum class Sakstype { DIALOGMOTE, OPPFOLGINGSPLAN }

/** Saksstatus a producer asks Budstikka to set, after the content. */
@InternalBudstikkaWire
@Serializable
enum class Saksstatus { MOTTATT, UNDER_BEHANDLING, FERDIG }

@InternalBudstikkaWire
@Serializable
enum class Arbeidsgiveroppgavetilstand { UTFOERT, UTGAATT }

/**
 * A separate discriminator is essential: older readers ignore unknown fields on
 * ArbeidsgivervarselInactivate and would permanently delete the task.
 */
@InternalBudstikkaWire
@Serializable
@SerialName("ArbeidsgiveroppgaveUpdate")
data class ArbeidsgiveroppgaveUpdate(
    val orgnummer: Orgnummer,
    val sakstype: Sakstype,
    val tilstand: Arbeidsgiveroppgavetilstand,
) : DispatchContent {
    override val partitionKey: String get() = orgnummer.value

    override fun toString(): String = "ArbeidsgiveroppgaveUpdate(tilstand=$tilstand)"
}

/** Kalenderavtale state in Arbeidsgivernotifikasjoner. */
@InternalBudstikkaWire
@Serializable
enum class Kalenderavtaletilstand {
    VENTER_SVAR_FRA_ARBEIDSGIVER,
    ARBEIDSGIVER_VIL_AVLYSE,
    ARBEIDSGIVER_VIL_ENDRE_TID_ELLER_STED,
    ARBEIDSGIVER_HAR_GODTATT,
    AVLYST,
    AVHOLDT,
}

/** Physical meeting place shown on a kalenderavtale. */
@InternalBudstikkaWire
@Serializable
data class Kalenderavtalelokasjon(
    val adresse: String,
    val postnummer: String,
    val poststed: String,
) {
    /** Omits the address. */
    override fun toString(): String = "Kalenderavtalelokasjon()"
}

/**
 * Creates a kalenderavtale in the [sakstype] sak of the recipient's leader relation. The dispatch
 * reference is the event's downstream eksternId, so [KalenderavtaleUpdate] addresses it by the same
 * reference.
 */
@InternalBudstikkaWire
@Serializable
@SerialName("KalenderavtaleCreate")
data class KalenderavtaleCreate(
    val orgnummer: Orgnummer,
    @SerialName("mottaker")
    val recipient: ArbeidsgiverRecipient,
    val sakstype: Sakstype,
    val text: String,
    val link: String,
    val startAt: Instant,
    val endAt: Instant? = null,
    val lokasjon: Kalenderavtalelokasjon? = null,
    val digital: Boolean = false,
    val tilstand: Kalenderavtaletilstand = Kalenderavtaletilstand.VENTER_SVAR_FRA_ARBEIDSGIVER,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val saksstatus: Saksstatus? = null,
) : DispatchContent {
    override val partitionKey: String get() = orgnummer.value

    /** Omits free text, times and identifiers. */
    override fun toString(): String =
        "KalenderavtaleCreate(tilstand=$tilstand, hasEndAt=${endAt != null}, hasLokasjon=${lokasjon != null}, " +
            "digital=$digital)"
}

/**
 * Updates the kalenderavtale whose eksternId is the dispatch reference; [sakstype] gives its
 * merkelapp. Decision resolves [recipient]'s leader when email or [saksstatus] is requested,
 * and the sykmeldt's optional name only for [saksstatus]. Other updates need no register lookup.
 */
@InternalBudstikkaWire
@Serializable
@SerialName("KalenderavtaleUpdate")
data class KalenderavtaleUpdate(
    val orgnummer: Orgnummer,
    @SerialName("mottaker")
    val recipient: ArbeidsgiverRecipient,
    val sakstype: Sakstype,
    val tilstand: Kalenderavtaletilstand? = null,
    val text: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val saksstatus: Saksstatus? = null,
) : DispatchContent {
    override val partitionKey: String get() = orgnummer.value

    /** Omits free text and identifiers. */
    override fun toString(): String = "KalenderavtaleUpdate(tilstand=$tilstand, hasText=${text != null})"
}
