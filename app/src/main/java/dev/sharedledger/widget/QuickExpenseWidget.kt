package dev.sharedledger.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.LocaleList
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.core.os.BundleCompat
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.sharedledger.R
import dev.sharedledger.data.*
import dev.sharedledger.domain.EntryType
import dev.sharedledger.domain.Role
import dev.sharedledger.domain.currencyCodes
import dev.sharedledger.domain.decimal
import dev.sharedledger.domain.money
import dev.sharedledger.domain.suggestedTemplateName
import dev.sharedledger.presentation.iconFor
import dev.sharedledger.presentation.translated
import dev.sharedledger.sync.CloudAuth
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
internal data class WidgetConfig(
    val budgetId: String,
    val accountId: String? = null,
    val showAmounts: Boolean = false,
    val favorites: Boolean = false,
    val defaultCurrency: String? = null
) {
    fun expenseCurrency(budgetCurrency: String, template: Template? = null, general: String? = null): String {
        val fallback = defaultCurrency?.takeIf { it in currencyCodes } ?: general?.takeIf { it in currencyCodes } ?: budgetCurrency
        return template?.currencyOr(fallback) ?: fallback
    }
}

@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
class QuickExpenseWidgets @Inject constructor(
    @ApplicationContext private val context: Context, private val repository: LedgerRepository, private val auth: CloudAuth,
    private val budgetPreferences: BudgetPreferences
) {
    private val store = context.getSharedPreferences("quick-expense-widgets", Context.MODE_PRIVATE)
    private val manager = AppWidgetManager.getInstance(context)
    private val provider = ComponentName(context, QuickExpenseWidget::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val rendering = Mutex()
    private val tables = arrayOf("budgets", "accounts", "categories", "planning_records", "template_usage")

    internal val budgets = repository.principal.flatMapLatest { user ->
        repository.dao.budgets(user).map { list -> list.filter { it.role != Role.VIEWER } }
    }

    fun start() {
        scope.launch {
            auth.restore()
            combine(repository.principal, repository.db.invalidationTracker.createFlow(*tables), budgetPreferences.changes) { _, _, _ -> Unit }
                .conflate().collect { refreshAll() }
        }
    }

    fun refresh() { scope.launch { refreshAll() } }

    private suspend fun refreshAll() {
        manager.getAppWidgetIds(provider).forEach { render(it) }
    }

    internal fun bound(id: Int) = manager.getAppWidgetInfo(id)?.provider == provider
    internal fun config(id: Int) = store.getString(id.toString(), null)?.let { raw ->
        runCatching { Json.decodeFromString<WidgetConfig>(raw) }.getOrNull()
    }

    internal suspend fun configure(id: Int, configuration: WidgetConfig): Boolean = withContext(Dispatchers.IO) {
        val budget = budgets.first().find { it.id == configuration.budgetId }
        if (!bound(id) || budget == null || configuration.defaultCurrency?.let { it !in currencyCodes } == true ||
            configuration.accountId != null &&
            repository.dao.accounts(budget.id).none { it.id == configuration.accountId && !it.archived && it.deletedAt == null }) {
            return@withContext false
        }
        store.edit().putString(id.toString(), Json.encodeToString(WidgetConfig.serializer(), configuration)).apply()
        render(id)
        true
    }

    internal fun forget(id: Int) { store.edit().remove(id.toString()).apply() }

    internal fun restore(old: IntArray, current: IntArray) {
        val previous = old.map(::config)
        val edit = store.edit()
        old.forEach { edit.remove(it.toString()) }
        current.zip(previous).forEach { (id, value) ->
            if (value != null) edit.putString(id.toString(), Json.encodeToString(WidgetConfig.serializer(), value))
        }
        edit.apply()
    }

    internal fun destination(config: WidgetConfig) = budgets.map { rows -> rows.find { it.id == config.budgetId } }
        .distinctUntilChanged().flatMapLatest { budget ->
            if (budget == null) flowOf(null) else repository.observe(budget.id).map { budget to it }
        }

    internal fun accounts(id: String) = repository.dao.accountsFlow(id).map { rows ->
        rows.filter { !it.archived && it.deletedAt == null }
    }

    internal fun update(ids: IntArray, done: () -> Unit) {
        scope.launch {
            try {
                auth.restore()
                ids.forEach { render(it) }
            } finally { done() }
        }
    }

    internal fun requestPin(): Boolean = manager.isRequestPinAppWidgetSupported && manager.requestPinAppWidget(provider, null, null)

    private suspend fun render(id: Int) = rendering.withLock {
        if (!bound(id)) return@withLock
        val local = localizedContext()
        val options = manager.getAppWidgetOptions(id)
        val config = config(id)
        val user = repository.principal.value
        val budget = config?.let { repository.dao.budget(it.budgetId) }
            ?.takeIf { it.deletedAt == null && it.role != Role.VIEWER && (it.principal == null || it.principal == user) }
        val templates = if (budget != null) {
            val ledger = Ledger(
                accounts = repository.dao.accounts(budget.id).filter { it.deletedAt == null },
                categories = repository.dao.categories(budget.id).filter { it.deletedAt == null },
                plans = repository.dao.planning(budget.id)
            )
            val recent = repository.dao.templateUsage(budget.id, templatePrincipal(user)).first()
            quickTemplates(ledger.eligibleTemplates(budget, EntryType.EXPENSE), recent, config.favorites)
                .map { (record, template) ->
                    val category = ledger.categories.find { it.id == template.categoryId }
                    val name = template.name.ifBlank {
                        suggestedTemplateName(template.note, category?.displayName(CategoryLanguage.resolve(local.resources.configuration.locales[0].toLanguageTag())), translated(local, "Transaction template"))
                    }
                    val amount = template.amount?.takeIf { config.showAmounts }
                        ?.let { money(it.decimal(), config.expenseCurrency(budget.currency, template, budgetPreferences.get(user, budget.id).expense.currency), local.resources.configuration.locales[0]) }
                    WidgetTemplate(record.id, name, amount, categoryIcon(local, category?.icon ?: "more"))
                }
        } else emptyList()

        fun layout(width: Float, height: Float) = widgetLayout(local, id, config != null, budget?.name, templates, width, height)
        val sizes = if (Build.VERSION.SDK_INT >= 31) {
            BundleCompat.getParcelableArrayList(options, AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)
                .orEmpty().filter { it.width > 0 && it.height > 0 }.distinct().take(16)
        } else emptyList()
        val views = if (Build.VERSION.SDK_INT >= 31 && sizes.isNotEmpty()) {
            RemoteViews(sizes.associateWith { layout(it.width, it.height) })
        } else {
            val minWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 124).toFloat()
            val maxWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, minWidth.toInt()).toFloat()
            val minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 133).toFloat()
            val maxHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, minHeight.toInt()).toFloat()
            RemoteViews(layout(maxWidth, minHeight), layout(minWidth, maxHeight))
        }
        // A sign-out can happen while Room is being read. Never send a stale private rendering to the launcher.
        if (repository.principal.value == user) manager.updateAppWidget(id, views)
    }

    private data class WidgetTemplate(val id: String, val name: String, val amount: String?, val icon: Bitmap)

    private fun widgetLayout(local: Context, id: Int, configured: Boolean, budgetName: String?, templates: List<WidgetTemplate>,
                             width: Float, height: Float): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.quick_expense_widget)
        val active = budgetName != null
        views.setViewVisibility(R.id.widget_actions, if (active) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_settings, if (active) View.GONE else View.VISIBLE)
        views.setTextViewText(R.id.widget_settings, local.getString(R.string.quick_widget_configure))
        views.setOnClickPendingIntent(R.id.widget_settings, action(id, CONFIGURE))
        val placeholder = if (configured) R.string.quick_widget_unavailable else R.string.quick_widget_choose
        views.setTextViewText(R.id.widget_budget, budgetName ?: local.getString(placeholder))
        views.removeAllViews(R.id.widget_templates)
        if (active) {
            val metrics = local.resources.displayMetrics
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            fun widthDp(text: String, sp: Float, bold: Boolean = false): Float {
                paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, metrics)
                paint.typeface = if (bold) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
                return paint.measureText(text) / metrics.density
            }
            val create = local.getString(R.string.quick_widget_new)
            val all = local.getString(R.string.quick_widget_all)
            val cell = (width - 20) / 2
            val compact = maxOf(widthDp(create, 12f, true), widthDp(all, 12f)) + 2 > cell
            fun actionLabel(view: Int, label: String, symbol: String) {
                views.setContentDescription(view, label)
                views.setTextViewText(view, if (compact) symbol else label)
                views.setTextViewTextSize(view, TypedValue.COMPLEX_UNIT_SP, if (compact) 18f else 12f)
            }
            actionLabel(R.id.widget_new, create, "+")
            actionLabel(R.id.widget_all, all, "☷")
            views.setOnClickPendingIntent(R.id.widget_new, action(id, NEW))
            views.setOnClickPendingIntent(R.id.widget_all, action(id, ALL))
            val scale = local.resources.configuration.fontScale.coerceAtLeast(1f)
            val headerHeight = 63 + 31 * scale
            val rowHeight = maxOf(48f, 20 * scale)
            val count = ((height - headerHeight) / rowHeight).toInt().coerceIn(0, 3)
            for (template in templates.take(count)) {
                val row = RemoteViews(context.packageName, R.layout.quick_expense_widget_template)
                row.setTextViewText(R.id.widget_template_name, template.name)
                row.setImageViewBitmap(R.id.widget_template_icon, template.icon)
                val amount = template.amount?.takeIf { width >= 220 * scale && widthDp(it, 11f) + 46 + 64 * scale <= width }
                row.setViewVisibility(R.id.widget_template_amount, if (amount == null) View.GONE else View.VISIBLE)
                row.setTextViewText(R.id.widget_template_amount, amount.orEmpty())
                row.setOnClickPendingIntent(R.id.widget_template, action(id, TEMPLATE, template.id))
                views.addView(R.id.widget_templates, row)
            }
        }
        return views
    }

    private fun localizedContext(): Context {
        val languages = AppCompatDelegate.getApplicationLocales().toLanguageTags()
        if (languages.isEmpty()) return context
        return context.createConfigurationContext(Configuration(context.resources.configuration).apply {
            setLocales(LocaleList.forLanguageTags(languages))
        })
    }

    private fun action(id: Int, mode: String, template: String? = null): PendingIntent {
        val activity = if (mode == CONFIGURE) ConfigureQuickExpenseWidget::class.java else QuickExpenseActivity::class.java
        val uri = Uri.Builder().scheme("sharedledger-widget").authority(mode).appendPath(id.toString())
            .apply { template?.let(::appendPath) }.build()
        val intent = Intent(context, activity).setData(uri).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (mode != CONFIGURE) intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        return PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    internal companion object {
        const val NEW = "new"
        const val ALL = "all"
        const val TEMPLATE = "template"
        const val CONFIGURE = "configure"
    }
}

/** Material category icons are Compose vectors. RemoteViews needs native bitmap content. */
private fun categoryIcon(context: Context, key: String): Bitmap {
    val icon = iconFor(key)
    val size = (20 * context.resources.displayMetrics.density).toInt().coerceAtLeast(20)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.scale(size / icon.viewportWidth, size / icon.viewportHeight)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.quick_widget_label) }
    fun draw(group: VectorGroup) {
        canvas.save()
        canvas.translate(group.translationX + group.pivotX, group.translationY + group.pivotY)
        canvas.rotate(group.rotation)
        canvas.scale(group.scaleX, group.scaleY)
        canvas.translate(-group.pivotX, -group.pivotY)
        group.forEach { node ->
            when (node) {
                is VectorGroup -> draw(node)
                is VectorPath -> {
                    val path = PathParser().addPathNodes(node.pathData).toPath().asAndroidPath()
                    path.fillType = if (node.pathFillType == androidx.compose.ui.graphics.PathFillType.EvenOdd)
                        android.graphics.Path.FillType.EVEN_ODD else android.graphics.Path.FillType.WINDING
                    canvas.drawPath(path, paint)
                }
            }
        }
        canvas.restore()
    }
    draw(icon.root)
    return bitmap
}

@AndroidEntryPoint
class QuickExpenseWidget : AppWidgetProvider() {
    @Inject lateinit var widgets: QuickExpenseWidgets

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED || intent.action == Intent.ACTION_LOCALE_CHANGED) {
            val manager = AppWidgetManager.getInstance(context)
            update(manager.getAppWidgetIds(ComponentName(context, QuickExpenseWidget::class.java)))
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = update(ids)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: android.os.Bundle) =
        update(intArrayOf(id))

    override fun onDeleted(context: Context, ids: IntArray) { ids.forEach(widgets::forget) }

    override fun onRestored(context: Context, old: IntArray, current: IntArray) { widgets.restore(old, current) }

    private fun update(ids: IntArray) {
        val pending = goAsync()
        widgets.update(ids) { pending.finish() }
    }
}
