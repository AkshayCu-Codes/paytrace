package io.github.akshaycu.paytrace

import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.boot.test.web.server.LocalManagementPort
import org.springframework.http.HttpStatus
import org.springframework.kafka.core.KafkaTemplate
import java.time.Duration

class MetricsTest @Autowired constructor(private val kafka: KafkaTemplate<String, String>) : AppTest() {
    @LocalManagementPort
    private var managementPort = 0

    private fun management(path: String) =
        TestRestTemplate().getForEntity("http://localhost:$managementPort/actuator/$path", String::class.java)

    private fun metrics() = management("prometheus").body!!

    private fun rejected() = metrics().lines()
        .single { it.startsWith("paytrace_events_total{") && "result=\"rejected\"" in it }.substringAfterLast(' ').toDouble()

    @Test
    fun `counts rejected events`() {
        val before = rejected()
        kafka.send("payment-events", merchant, "not json").get()

        await().atMost(Duration.ofSeconds(30)).untilAsserted { assertTrue(rejected() > before) }
    }

    @Test
    fun `reports its health and nothing else on the management port`() {
        assertEquals(HttpStatus.OK, management("health").statusCode)
        assertEquals(HttpStatus.UNAUTHORIZED, management("env").statusCode)
    }

    @Test
    fun `visitors cannot read the metrics`() {
        val reply = visitor().http.getForEntity("/actuator/prometheus", String::class.java)

        assertEquals(HttpStatus.NOT_FOUND, reply.statusCode)
        assertFalse("paytrace_events" in reply.body.orEmpty())
    }
}
