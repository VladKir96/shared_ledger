package dev.sharedledger.presentation

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.sharedledger.data.ShoppingRow
import dev.sharedledger.data.placeShoppingItem
import kotlin.math.roundToInt

internal data class ShoppingDrop(val id: String, val target: String, val after: Boolean, val checked: Boolean)

internal class ShoppingDrag(private val list: LazyListState) {
    var dragged: ShoppingRow? by mutableStateOf(null)
        private set
    var drop: ShoppingDrop? by mutableStateOf(null)
        private set
    private var pointer by mutableFloatStateOf(0f)
    private var grip = 0f
    private var height = 0

    val top get() = (pointer - grip).roundToInt()

    private fun itemAt(y: Float) = list.layoutInfo.let { layout ->
        layout.visibleItemsInfo.find {
            val start = it.offset - layout.viewportStartOffset
            y >= start && y < start + it.size
        }
    }

    fun isProduct(y: Float, rows: List<ShoppingRow>): Boolean {
        val key = itemAt(y)?.key ?: return false
        return rows.any { it.first.id == key }
    }

    fun start(y: Float, rows: List<ShoppingRow>): Boolean {
        val hit = itemAt(y) ?: return false
        val row = rows.find { it.first.id == hit.key } ?: return false
        pointer = y
        grip = y - (hit.offset - list.layoutInfo.viewportStartOffset)
        height = hit.size
        dragged = row
        drop = null
        return true
    }

    fun order(rows: List<ShoppingRow>): List<ShoppingRow> = drop?.let {
        rows.placeShoppingItem(it.id, it.target, it.after)
    } ?: rows

    fun track(y: Float, rows: List<ShoppingRow>) {
        pointer = y
        updateTarget(rows)
    }

    fun updateTarget(rows: List<ShoppingRow>) {
        val (record, item) = dragged ?: return
        val ordered = order(rows)
        if (ordered.none { it.first.id == record.id && it.second.checked == item.checked }) {
            stop()
            return
        }
        val layout = list.layoutInfo
        val center = pointer - grip + height / 2f + layout.viewportStartOffset
        val indexes = ordered.mapIndexedNotNull { index, row ->
            (row.first.id to index).takeIf { row.second.checked == item.checked }
        }.toMap()
        val from = indexes.getValue(record.id)
        val visible = layout.visibleItemsInfo
        val up = visible.firstOrNull { row ->
            val index = indexes[row.key]
            index != null && index < from && center < row.offset + row.size / 2f
        }
        val down = visible.lastOrNull { row ->
            val index = indexes[row.key]
            index != null && index > from && center > row.offset + row.size / 2f
        }
        val target = (up ?: down)?.key as? String ?: return
        drop = ShoppingDrop(record.id, target, after = up == null, checked = item.checked)
    }

    fun speed(edge: Float, maximum: Float): Float {
        val height = list.layoutInfo.viewportSize.height
        return when {
            pointer < edge -> -maximum * ((edge - pointer) / edge).coerceAtMost(1f)
            pointer > height - edge -> maximum * ((pointer - height + edge) / edge).coerceAtMost(1f)
            else -> 0f
        }
    }

    fun stop(): ShoppingDrop? {
        val result = drop
        dragged = null
        drop = null
        return result
    }
}
