package no.nav.budstikka.infrastructure.auth.config

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.server.plugins.di.DependencyRegistry
import io.ktor.server.plugins.di.resolve
import no.nav.budstikka.infrastructure.auth.TexasTokenProvider
import no.nav.budstikka.infrastructure.auth.TokenProvider
import no.nav.budstikka.infrastructure.client.DependencyFailureRecording

fun DependencyRegistry.authModule() {
    provide<HttpClient> { HttpClient(CIO) { install(DependencyFailureRecording) } }.cleanup(HttpClient::close)
    provide<TokenProvider> {
        TexasTokenProvider(
            httpClient = resolve(),
            config = resolve(),
        )
    }
}
