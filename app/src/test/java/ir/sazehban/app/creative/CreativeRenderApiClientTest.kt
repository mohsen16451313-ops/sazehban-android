package ir.sazehban.app.creative

import org.junit.Test

class CreativeRenderApiClientTest {
    private val tokenProvider = CreativeAccessTokenProvider { "short-lived-test-token" }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonTlsServerEndpoint() {
        CreativeRenderApiClient("http://render.example.ir", tokenProvider)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsCredentialsEmbeddedInServerUrl() {
        CreativeRenderApiClient("https://user:password@render.example.ir", tokenProvider)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsQueryParametersInServerUrl() {
        CreativeRenderApiClient("https://render.example.ir?token=secret", tokenProvider)
    }

    @Test
    fun acceptsTlsEndpointWithoutEmbeddedCredentials() {
        CreativeRenderApiClient("https://render.example.ir", tokenProvider)
    }
}
