package dev.sharedledger.sync

import dev.sharedledger.data.Category
import dev.sharedledger.data.CategoryLanguage
import dev.sharedledger.data.PendingChange
import dev.sharedledger.data.ledgerJson
import dev.sharedledger.domain.id
import kotlinx.serialization.json.*

internal const val CATEGORY_BASE = "_categoryBase"

internal fun Category.withLegacyNames(previous: Category?): Category = copy(
    defaultCategoryKey = defaultCategoryKey ?: previous?.defaultCategoryKey,
    originalLanguage = originalLanguage ?: previous?.originalLanguage,
    localizedNames = localizedNames ?: previous?.localizedNames,
    localizedDescriptions = localizedDescriptions ?: previous?.localizedDescriptions
)

private fun Category.syncFields() = listOf(name, type, icon, color, order, archived, deletedAt, defaultCategoryKey, originalLanguage)

internal data class CategoryRebase(val category: Category, val pending: PendingChange?)

internal fun PendingChange.rebaseCategory(remote: JsonObject, version: Long, sent: JsonObject? = null): CategoryRebase? {
    if (kind != "category" || version <= 0) return null
    val body = payload() ?: return null
    val local = ledgerJson.decodeFromJsonElement<Category>(body)
    val server = ledgerJson.decodeFromJsonElement<Category>(remote)
    if (server.id != local.id || server.budgetId != local.budgetId || server.type != local.type) return null

    // Two devices can restore the same default independently using the same ID.
    if (baseVersion == 0L && sent == null && local.defaultCategoryKey != null &&
        local.defaultCategoryKey == server.defaultCategoryKey && local.localizedNames.isNullOrEmpty() &&
        local.localizedDescriptions.isNullOrEmpty() &&
        local.deletedAt == null && !local.archived && local.originalLanguage == null) {
        return CategoryRebase(server, null)
    }

    val base = (sent ?: body[CATEGORY_BASE] as? JsonObject)?.let { ledgerJson.decodeFromJsonElement<Category>(it) } ?: return null
    val latest = server.withLegacyNames(base)
    if (latest.deletedAt != null || local.deletedAt != null) return null
    val localChangedMetadata = local.syncFields() != base.syncFields()
    val serverChangedMetadata = latest.syncFields() != base.syncFields()
    if (localChangedMetadata && serverChangedMetadata && local.syncFields() != latest.syncFields()) return null
    fun merge(baseText: Map<String, String>?, localText: Map<String, String>?, serverText: Map<String, String>?): Map<String, String>? {
        val merged = mutableMapOf<String, String>()
        for (language in CategoryLanguage.entries) {
            val tag = language.tag
            val before = baseText?.get(tag)
            val mine = localText?.get(tag)
            val theirs = serverText?.get(tag)
            if (sent == null && mine != before && theirs != before && mine != theirs) return null
            val value = if (mine != before) mine else theirs
            if (value != null) merged[tag] = value
        }
        return merged
    }

    val names = merge(base.localizedNames, local.localizedNames, latest.localizedNames) ?: return null
    val descriptions = merge(base.localizedDescriptions, local.localizedDescriptions, latest.localizedDescriptions) ?: return null
    val candidate = if (localChangedMetadata) local else latest
    val merged = candidate.copy(localizedNames = names, localizedDescriptions = descriptions.takeIf {
        it.isNotEmpty() || local.localizedDescriptions != null || latest.localizedDescriptions != null
    }, createdAt = latest.createdAt, updatedAt = latest.updatedAt)
    if (merged.syncFields() == latest.syncFields() && names == latest.localizedNames.orEmpty() &&
        descriptions == latest.localizedDescriptions.orEmpty()) {
        return CategoryRebase(latest, null)
    }
    val rebasedBody = JsonObject(ledgerJson.encodeToJsonElement(merged).jsonObject +
        (CATEGORY_BASE to ledgerJson.encodeToJsonElement(latest)))
    return CategoryRebase(merged, copy(body = rebasedBody.toString(), operationId = id(), baseVersion = version,
        remoteVersion = null, remoteBody = null, failure = null, imported = false))
}

internal fun PendingChange.hasCategoryLocaleData(): Boolean = kind == "category" && payload()?.let {
    it.string("defaultCategoryKey") != null || it.string("originalLanguage") != null ||
        (it["localizedNames"] as? JsonObject)?.isNotEmpty() == true
} == true

internal fun PendingChange.needsCategorySchema(remote: JsonObject?): Boolean =
    (hasCategoryLocaleData() && remote?.containsKey("localizedNames") != true) ||
        (kind == "category" && payload()?.get("localizedDescriptions") is JsonObject &&
            remote?.containsKey("localizedDescriptions") != true)
