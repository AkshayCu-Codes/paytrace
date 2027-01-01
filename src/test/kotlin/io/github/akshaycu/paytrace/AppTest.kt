package io.github.akshaycu.paytrace

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.BeforeEach
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.web.client.RestTemplateBuilder
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.http.HttpMethod
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.net.InetSocketAddress
import java.util.UUID
import kotlin.random.Random

/** Runs the real application with a real database and Kafka. Only Claude is replaced. */
@AutoConfigureObservability(tracing = false)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(FakeClaude.Config::class)
abstract class AppTest {
    @LocalServerPort
    private var port = 0

    @Autowired
    protected lateinit var accounts: AccountRepository

    /** The shop this test signs in as. */
    protected val shop by lazy { visitor().apply { signUp() } }
    protected val merchant: String by lazy { accounts.findLogin(shop.email).get().id }

    protected fun visitor() = Visitor(port)

    @BeforeEach
    fun resetClaude() = FakeClaude.reset()

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun services(registry: DynamicPropertyRegistry) =
            (LocalServices.properties + mapOf("paytrace.ai.enabled" to "true", "management.server.port" to "0")).forEach { (name, value) -> registry.add(name) { value } }
    }
}

/** A browser: it keeps cookies and returns the CSRF token in a header. */
class Visitor(port: Int) {
    val email = "${UUID.randomUUID()}@example.com"
    val cookies = mutableMapOf<String, String>()
    var sendsToken = true
    private val address = "203.0.113.${Random.nextInt(1, 255)}, 198.51.${Random.nextInt(255)}.${Random.nextInt(1, 255)}"

    val http = TestRestTemplate(RestTemplateBuilder().rootUri("http://localhost:$port").additionalInterceptors({ request, body, next ->
        request.headers["Cookie"] = cookies.map { "${it.key}=${it.value}" }.joinToString("; ")
        request.headers["X-Forwarded-For"] = address
        if (sendsToken) cookies["XSRF-TOKEN"]?.let { request.headers["X-XSRF-TOKEN"] = it }
        next.execute(request, body).also { response ->
            response.headers["Set-Cookie"].orEmpty().forEach {
                val (name, value) = it.substringBefore(";").split("=", limit = 2)
                if (value.isEmpty()) cookies.remove(name) else cookies[name] = value
            }
        }
    }))

    init {
        session() // like opening the page, which brings the CSRF cookie
    }

    fun session() = http.getForObject("/api/session", JsonNode::class.java)!!
    fun post(path: String, body: Any? = null) = http.postForEntity(path, body, JsonNode::class.java)
    fun delete(path: String) = http.exchange(path, HttpMethod.DELETE, null, String::class.java).statusCode
    fun signUp(email: String = this.email, password: String = PASSWORD) = post("/api/account", mapOf("email" to email, "password" to password))
    fun logIn(email: String = this.email, password: String = PASSWORD) = post("/api/session", mapOf("email" to email, "password" to password))

    companion object {
        const val PASSWORD = "correct horse battery"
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
