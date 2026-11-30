package dev.sharedledger.domain

import dev.sharedledger.data.Entry
import java.util.Locale

internal fun noteSuggestions(entries: List<Entry>, budget: String, category: String, type: EntryType): List<String> {
    data class Use(var latest: Entry, var count: Int)
    val usage = mutableMapOf<String, Use>()
    val chronology = compareBy(Entry::date, Entry::createdAt, Entry::id)
    for (entry in entries) {
        if (entry.budgetId != budget || entry.categoryId != category || entry.type != type || entry.deletedAt != null) continue
        val normalized = entry.note.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) continue
        val use = usage.getOrPut(normalized) { Use(entry, 0) }
        use.count++
        if (chronology.compare(entry, use.latest) > 0) use.latest = entry
    }
    return usage.values.sortedWith(compareByDescending<Use> { it.count }
        .thenComparator { left, right -> chronology.compare(right.latest, left.latest) })
        .take(3).map { it.latest.note.trim() }
}
