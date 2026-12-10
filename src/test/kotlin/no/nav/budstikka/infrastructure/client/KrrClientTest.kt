package no.nav.budstikka.infrastructure.client

import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.serialization.json.Json
import no.nav.budstikka.contract.PersonIdentifier
import no.nav.budstikka.infrastructure.auth.TokenProvider
import no.nav.budstikka.infrastructure.client.config.KrrConfig

private const val IDENT = "11111111111"

class KrrClientTest :
    FunSpec({
        val config =
            KrrConfig(
                url = "http://digdir-krr-proxy.team-rocket/rest/v1/personer",
                scope = "api://dev-gcp.team-rocket.digdir-krr-proxy/.default",
            )
        val ident = PersonIdentifier(IDENT)

        test("kanVarsles=false is interpreted as Reservasjon") {
            KrrClient.parseIsReserved(ident, HttpStatusCode.OK, personsBody(kanVarsles = false)) shouldBe true
        }

        test("kanVarsles=true is interpreted as no Reservasjon") {
            KrrClient.parseIsReserved(ident, HttpStatusCode.OK, personsBody(kanVarsles = true)) shouldBe false
        }

        test("unknown fields are ignored (forward compatible)") {
            KrrClient.parseIsReserved(
                ident,
                HttpStatusCode.OK,
                """{"personer":{"$IDENT":{"personident":"$IDENT","aktiv":true,"kanVarsles":false,"spraak":"nb","noeNytt":1}},"noeNytt":1}""",
            ) shouldBe true
        }

        test("person_ikke_funnet in feil is interpreted as Reservasjon (cannot be notified digitally)") {
            KrrClient.parseIsReserved(
                ident,
                HttpStatusCode.OK,
                """{"personer":{},"feil":{"$IDENT":"person_ikke_funnet"}}""",
            ) shouldBe true
        }

        test("any other feil code throws sanitized so the row is retried (never the ident or the code)") {
            val exception =
                shouldThrow<IllegalStateException> {
                    KrrClient.parseIsReserved(
                        ident,
                        HttpStatusCode.OK,
                        """{"feil":{"$IDENT":"skjermet"}}""",
                    )
                }
            assertSoftly {
                exception.message shouldNotContain IDENT
                exception.message shouldNotContain "skjermet"
            }
        }

        test("an ident missing from both personer and feil throws sanitized") {
            val exception =
                shouldThrow<IllegalStateException> {
                    KrrClient.parseIsReserved(
                        ident,
                        HttpStatusCode.OK,
                        """{"personer":{"22222222222":{"personident":"22222222222","aktiv":true,"kanVarsles":true}}}""",
                    )
                }
            exception.message shouldNotContain IDENT
        }

        test("non-2xx throws with the status code only (never a body containing fnr)") {
            val exception =
                shouldThrow<IllegalStateException> {
                    KrrClient.parseIsReserved(ident, HttpStatusCode.InternalServerError, """{"fnr":"$IDENT"}""")
                }
            assertSoftly {
                exception.message shouldContain "500"
                exception.message shouldNotContain IDENT
            }
        }

        test("a person without kanVarsles (aktiv=false: IKKE_REGISTRERT or SLETTET in KRR) cannot be notified digitally") {
            KrrClient.parseIsReserved(
                ident,
                HttpStatusCode.OK,
                """{"personer":{"$IDENT":{"personident":"$IDENT","aktiv":false}}}""",
            ) shouldBe true
        }

        test("a person record whose personident is missing or differs from the requested ident throws sanitized") {
            listOf(
                """{"aktiv":false}""",
                """{"personident":"22222222222","aktiv":false}""",
            ).forEach { record ->
                val exception =
                    shouldThrow<IllegalStateException> {
                        KrrClient.parseIsReserved(ident, HttpStatusCode.OK, """{"personer":{"$IDENT":$record}}""")
                    }
                assertSoftly {
                    exception.message shouldNotContain IDENT
                    exception.message shouldNotContain "22222222222"
                }
            }
        }

        test("a completely corrupt (non-JSON) body throws sanitized without a cause that may carry fnr") {
            val exception =
                shouldThrow<IllegalStateException> {
                    KrrClient.parseIsReserved(ident, HttpStatusCode.OK, "ikke-json-med-fnr-$IDENT")
                }
            assertSoftly {
                exception.message shouldContain "200"
                exception.message shouldNotContain IDENT
                // No cause: the kotlinx exception (which may render the body with fnr) must not be chained.
                exception.cause shouldBe null
            }
        }

        test("isReserved POSTs the ident as personidenter to krr.url with a token for the KRR scope") {
            val tokenProvider = RecordingKrrTokenProvider("tok-42")
            var capturedMethod: HttpMethod? = null
            var capturedUrl: String? = null
            var capturedAuth: String? = null
            var capturedBody: String? = null
            val httpClient =
                HttpClient(
                    MockEngine { request ->
                        capturedMethod = request.method
                        capturedUrl = request.url.toString()
                        capturedAuth = request.headers[HttpHeaders.Authorization]
                        capturedBody = request.body.toByteArray().decodeToString()
                        respond(
                            content = personsBody(kanVarsles = false),
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    },
                )

            val reserved = KrrClient(httpClient, config, tokenProvider).isReserved(ident)

            assertSoftly {
                reserved shouldBe true
                tokenProvider.requestedTarget shouldBe config.scope
                capturedMethod shouldBe HttpMethod.Post
                capturedUrl shouldBe config.url
                capturedAuth shouldBe "Bearer tok-42"
                capturedBody?.let { Json.parseToJsonElement(it) } shouldBe
                    Json.parseToJsonElement("""{"personidenter":["$IDENT"]}""")
            }
        }
    })

private fun personsBody(kanVarsles: Boolean): String =
    """{"personer":{"$IDENT":{"personident":"$IDENT","aktiv":true,"kanVarsles":$kanVarsles,"reservert":${!kanVarsles}}},"feil":{}}"""

private class RecordingKrrTokenProvider(
    private val token: String,
) : TokenProvider {
    var requestedTarget: String? = null

    override suspend fun token(target: String): String {
        requestedTarget = target
        return token
    }
}
