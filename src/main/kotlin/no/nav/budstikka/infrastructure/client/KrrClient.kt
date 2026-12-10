package no.nav.budstikka.infrastructure.client

import io.ktor.client.HttpClient
import io.ktor.client.request.accept
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import no.nav.budstikka.contract.PersonIdentifier
import no.nav.budstikka.domain.decision.ReservationLookup
import no.nav.budstikka.infrastructure.auth.TokenProvider
import no.nav.budstikka.infrastructure.client.config.KrrConfig
import sharedJson

/**
 * Looks up digital contact status in digdir-krr-proxy (`POST /rest/v1/personer`). Only `kanVarsles == true`
 * allows external varsling. A false or missing `kanVarsles` (missing when the person is not active in KRR)
 * means reservation or no verified contact details. `person_ikke_funnet` means the same; any other `feil`
 * code is unexpected for a system token and fails the lookup so the row is retried.
 */
class KrrClient(
    private val httpClient: HttpClient,
    private val config: KrrConfig,
    private val tokenProvider: TokenProvider,
) : ReservationLookup {
    override suspend fun isReserved(ident: PersonIdentifier): Boolean {
        val accessToken = tokenProvider.token(config.scope)
        val response =
            httpClient.post(config.url) {
                contentType(ContentType.Application.Json)
                accept(ContentType.Application.Json)
                bearerAuth(accessToken)
                setBody(sharedJson.encodeToString(KrrLookupRequest(personidenter = setOf(ident.value))))
            }
        return parseIsReserved(ident, response.status, response.bodyAsText())
    }

    companion object {
        private const val PERSON_NOT_FOUND = "person_ikke_funnet"

        internal fun parseIsReserved(
            ident: PersonIdentifier,
            status: HttpStatusCode,
            responseBody: String,
        ): Boolean {
            check(status.isSuccess()) { "KRR responded with status ${status.value}" }
            val response =
                try {
                    sharedJson.decodeFromString<KrrLookupResponse>(responseBody)
                } catch (_: SerializationException) {
                    // Do not retain the cause: its message can echo the body, including fnr, in a stacktrace.
                    error("KRR returned an invalid response with status ${status.value}")
                }
            response.personer[ident.value]?.let { person ->
                check(person.personident == ident.value) { "KRR returned a person record for a different ident" }
                return person.kanVarsles != true
            }
            val errorCode = response.feil[ident.value] ?: error("KRR response contains neither personer nor feil for the ident")
            check(errorCode == PERSON_NOT_FOUND) { "KRR returned an unexpected feil code for the ident" }
            return true
        }
    }
}

@Serializable
internal data class KrrLookupRequest(
    val personidenter: Set<String>,
)

@Serializable
internal data class KrrLookupResponse(
    val personer: Map<String, KrrPerson> = emptyMap(),
    val feil: Map<String, String> = emptyMap(),
)

@Serializable
internal data class KrrPerson(
    // Required by the KRR contract; parseIsReserved checks it against the requested ident.
    val personident: String,
    // Omitted by KRR when the person is IKKE_REGISTRERT or SLETTET (aktiv=false).
    val kanVarsles: Boolean? = null,
)
