package com.grocery.pricetracker.sync

import com.grocery.pricetracker.R
import com.grocery.pricetracker.str
import com.grocery.pricetracker.domain.ParsedItem
import kotlinx.coroutines.delay
import java.time.LocalDate
import kotlin.random.Random

data class SyncedReceipt(
    val externalId: String,
    val date: LocalDate?,
    val storeName: String?,
    val items: List<ParsedItem>,
    val receiptTotalCents: Long?,
    /** An order already imported from a screenshot with the same store, day and total. */
    val duplicateOfPurchaseId: Long? = null,
    /** Product image URL per item (same order as [items]); null when unknown. */
    val imageUrls: List<String?> = emptyList(),
) {
    val itemsTotalCents: Long get() = items.sumOf { it.lineTotalCents }
}

class NotLoggedInException : Exception(str(R.string.err_not_logged_in))

/** The site answered with its bot-check page: stop and try again later. */
class BlockedException : Exception(str(R.string.err_blocked))

/** Waits [minMs] plus a random part up to [jitterMs], so requests look like a person browsing. */
suspend fun politePause(minMs: Long, jitterMs: Long) = delay(minMs + Random.nextLong(jitterMs))

/** The background page never got past the site's check page. */
class ChallengeException : Exception(str(R.string.err_challenge))
