package no.nav.budstikka.infrastructure.database.delivery

import no.nav.budstikka.application.logging.applicationLogger
import no.nav.budstikka.application.logging.referenceForLogging
import no.nav.budstikka.application.port.ClaimToken
import no.nav.budstikka.application.port.ClaimedDelivery
import no.nav.budstikka.application.port.DeliveryClaim
import no.nav.budstikka.application.port.DeliveryRepository
import no.nav.budstikka.contract.PersonIdentifier
import no.nav.budstikka.domain.NarmesteLederRelasjon
import no.nav.budstikka.domain.PersonName
import no.nav.budstikka.domain.decision.Channel
import no.nav.budstikka.domain.decision.DeliveryDraft
import no.nav.budstikka.domain.decision.DeliverySnapshot
import no.nav.budstikka.domain.decision.Recipient
import no.nav.budstikka.infrastructure.database.config.transact
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.core.plus
import org.jetbrains.exposed.v1.core.vendors.ForUpdateOption
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.update
import java.sql.SQLException
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

class PostgresDeliveryRepository(
    private val database: Database,
) : DeliveryRepository {
    private val logger = applicationLogger(PostgresDeliveryRepository::class.java)

    override fun saveInTransaction(
        inboxEventId: UUID,
        draft: List<DeliveryDraft>,
    ) {
        if (draft.isEmpty()) {
            return
        }
        try {
            DeliveryTable.batchInsert(draft) { draftEntry ->
                this[DeliveryTable.inboxEventId] = inboxEventId
                this[DeliveryTable.reference] = draftEntry.reference
                this[DeliveryTable.operation] = draftEntry.operation.name
                this[DeliveryTable.channel] = draftEntry.channel.name
                val (type, id) = draftEntry.recipient.toColumns()
                this[DeliveryTable.recipientType] = type
                this[DeliveryTable.recipientId] = id
                this[DeliveryTable.payload] = draftEntry.content
                val snapshot = draftEntry.snapshot
                this[DeliveryTable.snapshotState] = "RESOLVED"
                this[DeliveryTable.leaderFnr] = snapshot.leader?.narmesteLederFnr?.value
                this[DeliveryTable.leaderEmails] = snapshot.leader?.epostadresser
                this[DeliveryTable.leaderRelationId] = snapshot.leader?.relationId
                this[DeliveryTable.nameFirst] = snapshot.name?.firstName
                this[DeliveryTable.nameMiddle] = snapshot.name?.middleName
                this[DeliveryTable.nameLast] = snapshot.name?.lastName
                this[DeliveryTable.createdAt] = Clock.System.now()
            }
        } catch (_: SQLException) {
            // PostgreSQL constraint errors and Exposed statements include the complete sensitive row.
            throw IllegalStateException("Delivery snapshot persistence failed")
        }
    }

    override suspend fun claim(
        limit: Int,
        lease: Duration,
        maxAttempts: Int,
        channels: Set<Channel>,
    ): List<ClaimedDelivery> {
        require(limit > 0) { "limit must be greater than 0" }
        require(maxAttempts > 0) { "maxAttempts must be greater than 0" }
        require(channels.isNotEmpty()) { "channels must not be empty" }
        return database.transact {
            val now = Clock.System.now()
            val claimToken = ClaimToken.generate()
            val channelNames = channels.map(Channel::name)
            failPoisonRows(now, maxAttempts, channelNames)
            val claimed =
                DeliveryTable
                    .select(
                        DeliveryTable.id,
                        DeliveryTable.inboxEventId,
                        DeliveryTable.reference,
                        DeliveryTable.channel,
                        DeliveryTable.payload,
                        DeliveryTable.snapshotState,
                        DeliveryTable.leaderFnr,
                        DeliveryTable.leaderEmails,
                        DeliveryTable.leaderRelationId,
                        DeliveryTable.nameFirst,
                        DeliveryTable.nameMiddle,
                        DeliveryTable.nameLast,
                    ).where {
                        (
                            (
                                (DeliveryTable.state eq DeliveryState.READY.name) and
                                    (DeliveryTable.nextAttemptTime.isNull() or (DeliveryTable.nextAttemptTime lessEq now))
                            ) or
                                (
                                    (DeliveryTable.state eq DeliveryState.CLAIMED.name) and
                                        (DeliveryTable.nextAttemptTime lessEq now) and
                                        (DeliveryTable.attempt less maxAttempts)
                                )
                        ) and
                            (DeliveryTable.channel inList channelNames)
                    }.orderBy(
                        DeliveryTable.createdAt to SortOrder.ASC,
                        DeliveryTable.id to SortOrder.ASC,
                    ).limit(limit)
                    .forUpdate(ForUpdateOption.PostgreSQL.ForUpdate(ForUpdateOption.PostgreSQL.MODE.SKIP_LOCKED))
                    .map { row ->
                        ClaimedDelivery(
                            id = row[DeliveryTable.id],
                            claimToken = claimToken,
                            inboxEventId = row[DeliveryTable.inboxEventId],
                            reference = row[DeliveryTable.reference],
                            channel = Channel.valueOf(row[DeliveryTable.channel]),
                            payload = row[DeliveryTable.payload],
                            snapshot = row.snapshot(),
                        )
                    }
            if (claimed.isNotEmpty()) {
                DeliveryTable.update({ DeliveryTable.id inList claimed.map { it.id } }) {
                    it[state] = DeliveryState.CLAIMED.name
                    it[DeliveryTable.claimToken] = claimToken.value
                    it[nextAttemptTime] = now + lease
                }
            }
            claimed
        }
    }

    /**
     * Spends one delivery attempt, guarded in the same statement so concurrent replicas cannot push
     * `attempt` past [maxAttempts]. Claiming deliberately does not touch `attempt`: a row that is
     * claimed but never sent (batch abort, spent lease budget, crash) must keep its budget.
     */
    override suspend fun beginAttempt(
        claim: DeliveryClaim,
        maxAttempts: Int,
    ): Boolean {
        require(maxAttempts > 0) { "maxAttempts must be greater than 0" }
        return database.transact {
            DeliveryTable.update({
                (DeliveryTable.id eq claim.deliveryId) and
                    (DeliveryTable.state eq DeliveryState.CLAIMED.name) and
                    (DeliveryTable.claimToken eq claim.token.value) and
                    (DeliveryTable.attempt less maxAttempts)
            }) {
                it[attempt] = attempt + 1
            } > 0
        }
    }

    /**
     * Expired CLAIMED rows that already spent [maxAttempts] delivery attempts become FAILED. Runs in
     * the same transaction as claim (limited to the
     * [channelNames] handled by this worker), so a deterministic failing row stops being reclaimed
     * and cannot block the queue head (`createdAt ASC`).
     *
     * Because `attempt` is spent by [beginAttempt] and not by claiming, a row that was claimed but
     * never handed to a handler keeps its budget and is not terminated here.
     *
     * Poison rows use `FOR UPDATE SKIP LOCKED` (like the claim), so concurrent replicas terminate
     * distinct rows without blocking each other.
     */
    private fun failPoisonRows(
        now: Instant,
        maxAttempts: Int,
        channelNames: List<String>,
    ) {
        val poisonRows =
            DeliveryTable
                .select(
                    DeliveryTable.id,
                    DeliveryTable.inboxEventId,
                    DeliveryTable.reference,
                    DeliveryTable.operation,
                    DeliveryTable.channel,
                    DeliveryTable.attempt,
                ).where {
                    (DeliveryTable.state eq DeliveryState.CLAIMED.name) and
                        (DeliveryTable.nextAttemptTime lessEq now) and
                        (DeliveryTable.attempt greaterEq maxAttempts) and
                        (DeliveryTable.channel inList channelNames)
                }.forUpdate(ForUpdateOption.PostgreSQL.ForUpdate(ForUpdateOption.PostgreSQL.MODE.SKIP_LOCKED))
                .map { row ->
                    val channel = Channel.valueOf(row[DeliveryTable.channel])
                    PoisonDeliveryRow(
                        id = row[DeliveryTable.id],
                        inboxEventId = row[DeliveryTable.inboxEventId],
                        reference = channel.referenceForLogging(row[DeliveryTable.reference]),
                        operation = row[DeliveryTable.operation],
                        channel = channel.name,
                        attempt = row[DeliveryTable.attempt],
                    )
                }
        if (poisonRows.isEmpty()) {
            return
        }
        val poisonIds = poisonRows.map { it.id }
        DeliveryTable.update({ DeliveryTable.id inList poisonIds }) {
            it[state] = DeliveryState.FAILED.name
            it[claimToken] = null
            it[nextAttemptTime] = null
            it[errorMessage] = "Poison row failed after reaching $maxAttempts attempts"
        }
        poisonRows.forEach { row ->
            logger.event(
                DeliveryRepositoryLogEvents.poisonRowFailed,
                PoisonDeliveryContext(
                    deliveryId = row.id.toString(),
                    eventId = row.inboxEventId?.toString(),
                    reference = row.reference,
                    deliveryOperation = row.operation,
                    deliveryChannel = row.channel,
                    deliveryCount = row.attempt,
                    maxAttempts = maxAttempts,
                ),
            )
        }
    }

    private data class PoisonDeliveryRow(
        val id: UUID,
        val inboxEventId: UUID?,
        val reference: String?,
        val operation: String,
        val channel: String,
        val attempt: Int,
    )

    override suspend fun markSent(claim: DeliveryClaim): Boolean =
        markClaimedAsTerminal(claim, state = DeliveryState.SENT, errorMessage = null)

    override suspend fun postponeUntil(
        claim: DeliveryClaim,
        nextAttempt: Instant,
    ): Boolean =
        database.transact {
            DeliveryTable.update({
                (DeliveryTable.id eq claim.deliveryId) and
                    (DeliveryTable.state eq DeliveryState.CLAIMED.name) and
                    (DeliveryTable.claimToken eq claim.token.value)
            }) {
                it[state] = DeliveryState.READY.name
                it[claimToken] = null
                it[nextAttemptTime] = nextAttempt
            } > 0
        }

    override suspend fun markFailed(
        claim: DeliveryClaim,
        reason: String,
    ): Boolean {
        require(reason.isNotBlank()) { "reason must not be blank" }
        return markClaimedAsTerminal(claim, state = DeliveryState.FAILED, errorMessage = reason)
    }

    private suspend fun markClaimedAsTerminal(
        claim: DeliveryClaim,
        state: DeliveryState,
        errorMessage: String?,
    ): Boolean =
        database.transact {
            DeliveryTable.update({
                (DeliveryTable.id eq claim.deliveryId) and
                    (DeliveryTable.state eq DeliveryState.CLAIMED.name) and
                    (DeliveryTable.claimToken eq claim.token.value)
            }) {
                it[DeliveryTable.state] = state.name
                it[DeliveryTable.claimToken] = null
                it[DeliveryTable.nextAttemptTime] = null
                it[DeliveryTable.errorMessage] = errorMessage
            } > 0
        }
}

private fun ResultRow.snapshot(): DeliverySnapshot =
    when (this[DeliveryTable.snapshotState]) {
        "LEGACY" -> DeliverySnapshot.Legacy
        "RESOLVED" ->
            DeliverySnapshot.Resolved(
                leader =
                    this[DeliveryTable.leaderFnr]?.let {
                        NarmesteLederRelasjon(
                            PersonIdentifier(it),
                            checkNotNull(this[DeliveryTable.leaderEmails]) { "Resolved snapshot missing leader emails" },
                            checkNotNull(this[DeliveryTable.leaderRelationId]) { "Resolved snapshot missing leader relation" },
                        )
                    },
                name =
                    this[DeliveryTable.nameFirst]?.let {
                        PersonName(
                            it,
                            this[DeliveryTable.nameMiddle],
                            checkNotNull(this[DeliveryTable.nameLast]) { "Incomplete snapshot name" },
                        )
                    },
            )
        else -> error("Unknown delivery snapshot state")
    }

private fun Recipient.toColumns(): Pair<String, String> =
    when (this) {
        is Recipient.Person -> "PERSON" to ident.value
        is Recipient.Virksomhet -> "VIRKSOMHET" to orgnummer.value
    }
