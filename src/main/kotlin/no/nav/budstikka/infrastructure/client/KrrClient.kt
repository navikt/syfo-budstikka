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
 * Looks up digital contact status in digdir-krr-proxy (`POST /rest/v1/personer`). `kanVarsles == false`
 * means the person cannot receive external varsling, whether because of reservation or missing verified
 * contact details.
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
            val person = response.personer[ident.value] ?: error("KRR response contains no person record for the ident")
            return !person.kanVarsles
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
)

@Serializable
internal data class KrrPerson(
    val kanVarsles: Boolean,
)
