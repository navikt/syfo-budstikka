package no.nav.budstikka.infrastructure.kafka.producer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import no.nav.budstikka.application.worker.recordDependencyFailure
import org.apache.kafka.clients.producer.Producer
import org.apache.kafka.clients.producer.ProducerRecord
import org.apache.kafka.clients.producer.RecordMetadata
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

data class PublishedMessage(
    val topic: String,
    val id: String,
    val value: String,
)

fun interface MessagePublisher : AutoCloseable {
    suspend fun publish(message: PublishedMessage)

    override fun close() = Unit
}

internal class KafkaMessagePublisher(
    private val timeoutMillis: Duration = 3000.milliseconds,
    private val producerFactory: () -> Producer<String, String>,
) : MessagePublisher,
    AutoCloseable {
    private val producer = AtomicReference<Producer<String, String>?>()
    private val closed = AtomicBoolean(false)
    private val producerLock = Any()

    /**
     * Every failure is recorded as `kafka:<topic>` on the lease-worker row. A timeout fails as
     * [KafkaPublishTimeoutException], not as a cancellation: a `TimeoutCancellationException` would
     * pass through the worker unlogged and stop its loop.
     */
    override suspend fun publish(message: PublishedMessage) {
        val activeProducer = producer()
        val dependency = "kafka:${message.topic}"
        val metadata =
            try {
                withTimeoutOrNull(timeoutMillis) {
                    activeProducer.sendAwait(ProducerRecord(message.topic, message.id, message.value))
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                recordDependencyFailure(dependency, error.javaClass.simpleName)
                throw error
            }
        if (metadata == null) {
            recordDependencyFailure(dependency, "timeout")
            throw KafkaPublishTimeoutException(message.topic, timeoutMillis)
        }
    }

    override fun close() {
        if (closed.getAndSet(true)) return
        producer.getAndSet(null)?.close()
    }

    private fun producer(): Producer<String, String> {
        check(!closed.get()) { "MessagePublisher is closed" }
        return producer.get()
            ?: synchronized(producerLock) {
                check(!closed.get()) { "MessagePublisher is closed" }
                producer.get()
                    ?: producerFactory().also(producer::set)
            }
    }

    private suspend fun Producer<String, String>.sendAwait(record: ProducerRecord<String, String>): RecordMetadata =
        suspendCancellableCoroutine { continuation ->
            send(record) { metadata, exception ->
                if (exception == null) {
                    continuation.resume(metadata)
                } else {
                    continuation.resumeWithException(exception)
                }
            }
        }
}

internal class KafkaPublishTimeoutException(
    topic: String,
    timeout: Duration,
) : RuntimeException("Publishing to Kafka topic $topic timed out after $timeout")
