package io.github.akshaycu.paytrace

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.springframework.boot.SpringApplication
import org.springframework.kafka.test.EmbeddedKafkaKraftBroker

/** Real PostgreSQL and Kafka, started inside the test run, so Docker is not needed. */
object LocalServices {
    private val postgres: EmbeddedPostgres = EmbeddedPostgres.start()
    private val kafka = EmbeddedKafkaKraftBroker(1, 3).apply {
        // Kafka reserves disk space for every partition, and Windows cannot always delete it afterwards. This keeps it small.
        brokerProperty("offsets.topic.num.partitions", "1")
        brokerProperty("log.index.size.max.bytes", "65536")
        afterPropertiesSet()
    }

    val brokers: String get() = kafka.brokersAsString

    val properties: Map<String, String> = mapOf(
        "spring.datasource.url" to postgres.getJdbcUrl("postgres", "postgres"),
        "spring.datasource.username" to "postgres",
        "spring.datasource.password" to "postgres",
        "spring.kafka.bootstrap-servers" to kafka.brokersAsString,
    )
}

/** Runs the whole application locally: see the README. */
fun main() {
    SpringApplication(PaytraceApplication::class.java).run(*LocalServices.properties.map { "--${it.key}=${it.value}" }.toTypedArray())
}
