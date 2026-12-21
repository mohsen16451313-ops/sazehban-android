package ir.sazehban.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AiEndpointConfigTest {
    @Test fun acceptsHttpsBaseUrlAndBuildsChatEndpoint() {
        assertEquals("https://api.example.com/v1/chat/completions",
            AiEndpointConfig("https://api.example.com/v1/", "model-x").validatedEndpoint())
    }

    @Test fun rejectsHttpAndInsecureEndpoints() {
        assertThrows(IllegalArgumentException::class.java) {
            AiEndpointConfig("http://api.example.com/v1", "model-x").validatedEndpoint()
        }
    }

    @Test fun rejectsMissingModel() {
        assertThrows(IllegalArgumentException::class.java) {
            AiEndpointConfig("https://api.example.com/v1", " ").validatedEndpoint()
        }
    }

    @Test fun rejectsMalformedHttpsUrl() {
        assertThrows(Exception::class.java) {
            AiEndpointConfig("https://", "model-x").validatedEndpoint()
        }
    }

    @Test fun rejectsFullChatPathToAvoidDuplicatePath() {
        assertThrows(IllegalArgumentException::class.java) {
            AiEndpointConfig("https://api.example.com/v1/chat/completions", "model-x").validatedEndpoint()
        }
    }
}
