package no.nav.budstikka.infrastructure.database.dispatch

import no.nav.budstikka.infrastructure.database.config.transact
import org.jetbrains.exposed.v1.jdbc.Database
import java.sql.SQLException

internal suspend fun Database.persistMessageBatch(insert: () -> Unit) {
    transact {
        try {
            insert()
        } catch (error: SQLException) {
            // Exposed logs SQL failures before retrying. Keep retries but not the driver's row values.
            throw SQLException("Kafka message batch persistence failed", error.sqlState, error.errorCode)
        }
    }
}
