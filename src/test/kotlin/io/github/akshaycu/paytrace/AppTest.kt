package io.github.akshaycu.paytrace

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.BeforeEach
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.net.InetSocketAddress

/** Runs the real application with a real database and Kafka. Only Claude is replaced. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(FakeClaude.Config::class)
abstract class AppTest {
    @BeforeEach
    fun resetClaude() = FakeClaude.reset()

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun services(registry: DynamicPropertyRegistry) =
            LocalServices.properties.forEach { (name, value) -> registry.add(name) { value } }
    }
}

/** A stand-in for the Claude API with scripted replies, so the tests are free and repeatable. */
object FakeClaude {
    private val json = ObjectMapper()
    private val replies = ArrayDeque<String>()
    val requests = mutableListOf<JsonNode>()

    private val server = HttpServer.create(InetSocketAddress("localhost", 0), 0).apply {
        createContext("/") { exchange ->
            requests.add(json.readTree(exchange.requestBody))
            val body = replies.removeFirstOrNull()
            val bytes = (body ?: """{"type":"error","error":{"type":"api_error","message":"down"}}""").toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(if (body == null) 500 else 200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        start()
    }

    fun reset() {
        requests.clear()
        replies.clear()
    }

    fun callsTool(name: String, input: Map<String, Any>) {
        replies += reply("tool_use", mapOf("type" to "tool_use", "id" to "toolu_1", "name" to name, "input" to input))
    }

    fun answers(value: Map<String, Any>) {
        replies += reply("end_turn", mapOf("type" to "text", "text" to json.writeValueAsString(value)))
    }

    fun toolResult(request: Int): JsonNode = requests[request]["messages"].last()["content"].single()

    private fun reply(stop: String, block: Map<String, Any>) = json.writeValueAsString(
        mapOf(
            "id" to "msg_1", "type" to "message", "role" to "assistant", "model" to "claude-opus-5-6",
            "content" to listOf(block), "stop_reason" to stop, "stop_sequence" to null,
            "usage" to mapOf("input_tokens" to 1, "output_tokens" to 1),
        ),
    )

    @TestConfiguration
    open class Config {
        @Bean
        @Primary
        open fun fakeClaude(): AnthropicClient = AnthropicOkHttpClient.builder()
            .apiKey("test").baseUrl("http://localhost:${server.address.port}").maxRetries(0).build()
    }
}
