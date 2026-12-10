package no.nav.budstikka.infrastructure.kafka.producer

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import no.nav.budstikka.application.logging.MdcKeys
import no.nav.budstikka.application.worker.LeaseBudgetDrainer
import no.nav.budstikka.testsupport.structuredFields
import org.apache.kafka.clients.producer.Callback
import org.apache.kafka.clients.producer.MockProducer
import org.apache.kafka.clients.producer.Producer
import org.apache.kafka.clients.producer.ProducerRecord
import org.apache.kafka.clients.producer.RecordMetadata
import org.apache.kafka.clients.producer.RoundRobinPartitioner
import org.apache.kafka.common.serialization.StringSerializer
import org.slf4j.LoggerFactory
import java.util.concurrent.Future
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

class MessagePublisherTest :
    FunSpec({
        test("publishes the topic, key and value to Kafka") {
            val producer = MockProducer(true, RoundRobinPartitioner(), StringSerializer(), StringSerializer())
            val publisher = KafkaMessagePublisher { producer }
            val message =
                publishedMessage(
                    topic = "min-side.aapen-microfrontend-v1",
                    id = "12345678901",
                    value = """{"type":"MicrofrontendEnable"}""",
                )
            publisher.publish(message)

            with(producer.history().single()) {
                topic() shouldBe message.topic
                key() shouldBe message.id
                value() shouldBe message.value
            }
        }

        test("does not create producer when closed before first publish") {
            var createdProducers = 0
            val publisher =
                KafkaMessagePublisher {
                    createdProducers++
                    MockProducer(true, RoundRobinPartitioner(), StringSerializer(), StringSerializer())
                }

            publisher.close()

            createdProducers shouldBe 0
        }

        test("does not create producer when publishing after close") {
            var createdProducers = 0
            val publisher =
                KafkaMessagePublisher {
                    createdProducers++
                    MockProducer(true, RoundRobinPartitioner(), StringSerializer(), StringSerializer())
                }

            publisher.close()
            shouldThrow<IllegalStateException> {
                publisher.publish(
                    publishedMessage(),
                )
            }

            createdProducers shouldBe 0
        }

        test("closes producer during cleanup after it has been used") {
            val producer = MockProducer(true, RoundRobinPartitioner(), StringSerializer(), StringSerializer())
            val publisher = KafkaMessagePublisher { producer }

            publisher.publish(
                publishedMessage(),
            )
            publisher.close()

            producer.closed() shouldBe true
        }

        test("propagates kafka send exception") {
            val exception = RuntimeException("broker unavailable")
            val delegate = MockProducer(true, RoundRobinPartitioner(), StringSerializer(), StringSerializer())
            val failingProducer =
                object : Producer<String, String> by delegate {
                    override fun send(
                        record: ProducerRecord<String, String>,
                        callback: Callback?,
                    ): Future<RecordMetadata> = throw exception
                }
            val publisher = KafkaMessagePublisher { failingProducer }

            shouldThrow<RuntimeException> {
                publisher.publish(
                    publishedMessage(),
                )
            }.message shouldBe exception.message
        }

        test("a send failure is logged with the topic and the error type") {
            val delegate = MockProducer(true, RoundRobinPartitioner(), StringSerializer(), StringSerializer())
            val failingProducer =
                object : Producer<String, String> by delegate {
                    override fun send(
                        record: ProducerRecord<String, String>,
                        callback: Callback?,
                    ): Future<RecordMetadata> = throw IllegalStateException("broker unavailable")
                }

            val failure = drainOneFailingPublish(KafkaMessagePublisher { failingProducer })

            failure.structuredFields()[MdcKeys.FAILED_DEPENDENCIES] shouldBe "kafka:my-test-topic:IllegalStateException"
        }

        test("a publish timeout fails only the claimed row and is logged with the topic") {
            val publisher =
                KafkaMessagePublisher(
                    producerFactory = {
                        MockProducer(false, RoundRobinPartitioner(), StringSerializer(), StringSerializer())
                    },
                    timeoutMillis = 100.milliseconds,
                )
            val failure = drainOneFailingPublish(publisher)

            assertSoftly(failure.structuredFields()) {
                get(MdcKeys.ERROR_TYPE) shouldBe "KafkaPublishTimeoutException"
                get(MdcKeys.FAILED_DEPENDENCIES) shouldBe "kafka:my-test-topic:timeout"
            }
        }
    })

private fun publishedMessage(
    topic: String = "my-test-topic",
    id: String = "1",
    value: String = "value",
) = PublishedMessage(
    topic = topic,
    id = id,
    value = value,
)

private suspend fun drainOneFailingPublish(publisher: MessagePublisher): ILoggingEvent {
    val logger = LoggerFactory.getLogger(LeaseBudgetDrainer::class.java) as Logger
    val appender = ListAppender<ILoggingEvent>().apply { start() }
    logger.addAppender(appender)
    try {
        LeaseBudgetDrainer(leaseBudgetFraction = 0.8, maxConsecutiveItemFailures = 3).drain(
            leaseDuration = 5.minutes,
            eventId = { "event-$it" },
            claim = { listOf(1) },
            process = { publisher.publish(publishedMessage(topic = "my-test-topic")) },
        )
    } finally {
        logger.detachAppender(appender)
        appender.stop()
    }
    return appender.list.single { it.formattedMessage.contains("Failed processing claimed row") }
}
