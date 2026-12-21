package dev.sharedledger.sync

import dev.sharedledger.data.PendingChange
import dev.sharedledger.data.SHOPPING_BASE
import dev.sharedledger.data.ShoppingItem
import dev.sharedledger.domain.id
import dev.sharedledger.data.ledgerJson
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal fun PendingChange.payload(): JsonObject? =
    runCatching { ledgerJson.parseToJsonElement(body) as? JsonObject }.getOrNull()

internal fun PendingChange.deletesEntry(body: JsonObject? = payload()): Boolean =
    kind == "entry" && body?.string("deletedAt") != null

internal val PendingChange.key get() = kind to recordId

internal val shoppingKinds = setOf(dev.sharedledger.data.PlanKind.SHOPPING_LIST, dev.sharedledger.data.PlanKind.SHOPPING_ITEM)
internal fun PendingChange.isShopping(): Boolean = kind == "planning" && payload()?.string("kind") in shoppingKinds
internal fun PendingChange.isShoppingItem(): Boolean = kind == "planning" &&
    payload()?.string("kind") == dev.sharedledger.data.PlanKind.SHOPPING_ITEM
internal fun PendingChange.deletesShopping(): Boolean = kind == "planning" && payload()?.let {
    it.string("kind") in shoppingKinds && it.string("deletedAt") != null
} == true

internal fun PendingChange.isGoalAllocation(): Boolean =
    kind == "planning" && payload()?.string("kind") == dev.sharedledger.data.PlanKind.ALLOCATION

internal fun PendingChange.dependencies(body: JsonObject): List<Pair<String, String>> = buildList {
    if (kind == "budget") return@buildList
    add("budget" to budgetId)
    if (kind == "planning") {
        val item = body.string("payload")?.let { runCatching { ledgerJson.parseToJsonElement(it) as? JsonObject }.getOrNull() }
        if (item != null) for ((dependency, field) in listOf(
            "account" to "accountId", "category" to "categoryId", "entry" to "entryId",
            "planning" to "goalId", "planning" to "paymentId", "planning" to "replaces", "planning" to "listId"
        )) {
            item.string(field)?.let { add(dependency to it) }
        }
        return@buildList
    }
    // A server-side deletion has no dependency on the locally edited relationships.
    if (deletesEntry(body) && (baseVersion > 0 || body.string("ruleId") == null)) return@buildList
    (body["paymentOccurrence"] as? JsonObject)?.string("paymentId")?.let { add("planning" to it) }
    for ((kind, field) in listOf("account" to "accountId", "account" to "destinationId",
        "category" to "categoryId", "rule" to "ruleId")) {
        body.string(field)?.let { add(kind to it) }
    }
}

internal fun PendingChange.pushPayload(body: JsonObject): JsonObject = when {
    deletesEntry(body) && (baseVersion > 0 || body.string("ruleId") == null) ->
        buildJsonObject { put("deletedAt", body.getValue("deletedAt")) }
    CATEGORY_BASE in body -> JsonObject(body - CATEGORY_BASE)
    SHOPPING_BASE in body -> JsonObject(body - SHOPPING_BASE)
    else -> body
}

/** Merge a reorder with independent product edits. The first accepted change wins when both sides change the same field. */
internal fun PendingChange.rebasedShoppingOrder(remote: JsonObject, version: Long, sent: JsonObject? = null): PendingChange? {
    if (!isShoppingItem() || remote.string("deletedAt") != null) return null
    val body = payload()?.takeUnless { it.string("deletedAt") != null } ?: return null
    val original = (sent?.string("payload") ?: body.string(SHOPPING_BASE))?.shoppingItem() ?: return null
    val local = body.string("payload")?.shoppingItem() ?: return null
    val latestPayload = remote.string("payload") ?: return null
    val latest = latestPayload.shoppingItem() ?: return null
    if (original.listId != latest.listId || original.listId != local.listId) return null
    if (sent == null && local.order == original.order && latest.order == original.order) return null
    fun <T> merge(base: T, wanted: T, server: T): T = if (server == base) wanted else server
    val merged = latest.copy(
        name = merge(original.name, local.name, latest.name),
        quantity = merge(original.quantity, local.quantity, latest.quantity),
        unit = merge(original.unit, local.unit, latest.unit),
        note = merge(original.note, local.note, latest.note),
        checked = merge(original.checked, local.checked, latest.checked),
        order = merge(original.order, local.order, latest.order)
    )
    val updated = JsonObject(remote + mapOf(
        "payload" to JsonPrimitive(if (merged == latest) latestPayload else ledgerJson.encodeToString(merged)),
        "updatedAt" to if (merged == latest) remote.getValue("updatedAt") else body.getValue("updatedAt"),
        SHOPPING_BASE to JsonPrimitive(latestPayload)
    ))
    return copy(body = updated.toString(), operationId = id(), baseVersion = version,
        remoteVersion = null, remoteBody = null, failure = null)
}

private fun String.shoppingItem(): ShoppingItem? = runCatching { ledgerJson.decodeFromString<ShoppingItem>(this) }.getOrNull()

internal enum class SyncFailure {
    PERMISSION, CONSTRAINT, INVALID, CONFLICT, REJECTED, CATEGORY_SERVER_UPGRADE;

    companion object {
        fun from(e: CloudError): SyncFailure = when {
            e.status == 403 || e.code == "42501" -> PERMISSION
            e.code?.startsWith("23") == true -> CONSTRAINT
            e.code?.startsWith("22") == true || e.status == 400 -> INVALID
            e.status == 409 -> CONFLICT
            else -> REJECTED
        }
    }
}

internal val CloudError.isTransient get() = when {
    status == 0 || status == 401 || status == 408 || status == 429 -> true
    code?.take(2) in setOf("22", "23", "42") -> false
    else -> status >= 500
}

internal fun PendingChange.failureTitle(): String =
    if (deletesEntry()) "Transaction deletion needs attention" else "Change needs attention"

internal fun PendingChange.failureMessage(): String = when (failure) {
    SyncFailure.CATEGORY_SERVER_UPGRADE.name -> "Install the multilingual categories migration on Supabase, then retry sync."
    SyncFailure.PERMISSION.name -> "This change is saved on this device. Ask the budget owner to restore editing access, then retry."
    else -> if (deletesEntry())
        "The transaction was deleted on this device. The server rejected the change. Update the Supabase migrations if needed, then retry sync."
    else "Your change is saved on this device. Review the saved record or resolve its dependencies, then retry sync."
}

internal fun CloudError.syncMessage(): String = when (status) {
    0, 408 -> "Couldn’t reach Supabase. Changes will sync when the connection returns."
    401 -> "Your session needs to be refreshed. Sign in again if sync doesn’t resume."
    403 -> "Supabase denied access. Check your account and budget permissions."
    429 -> "Supabase is limiting requests. Sync will retry."
    else -> "Supabase couldn’t complete synchronization. Your changes are saved on this device."
}

internal fun CloudError.constraintName(): String? =
    Regex("""constraint "([a-zA-Z0-9_]{1,63})"""").find(message.orEmpty())?.groupValues?.get(1)
