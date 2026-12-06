package dev.sharedledger.presentation

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.sharedledger.data.*
import dev.sharedledger.domain.*
import dev.sharedledger.sync.Invitation
import dev.sharedledger.sync.failureMessage
import dev.sharedledger.sync.failureTitle
import dev.sharedledger.sync.isGoalAllocation
import dev.sharedledger.sync.isShopping
import dev.sharedledger.sync.string
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
fun CloudSettings(state: LedgerState, vm: LedgerViewModel, onBudgetJoined: () -> Unit) {
    val session by vm.auth.session.collectAsState()
    val busy by vm.busy.collectAsState()
    val joining by vm.joiningInvitation.collectAsState()
    val status by vm.sync.status.collectAsState()
    val changes by vm.repository.dao.pendingFlow().collectAsState(initial = emptyList())
    val principal = session?.userId
    val scopedChanges = changes.filter { principal != null && it.principal == principal }
    val failures = scopedChanges.filter { it.failure != null && !it.isGoalAllocation() }
    val conflicts = scopedChanges.filter { it.remoteVersion != null && it.failure == null && !it.isGoalAllocation() }
    val lastSync by remember(principal) {
        principal?.let(vm.repository.dao::lastSyncFlow) ?: flowOf(null)
    }.collectAsState(initial = null)
    val budget = state.budget
    val context = LocalContext.current
    var signingUp by rememberSaveable { mutableStateOf(false) }
    var emailNotice by rememberSaveable { mutableStateOf<String?>(null) }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var joinCode by remember { mutableStateOf("") }
    var joinError by remember { mutableStateOf<String?>(null) }
    var inviteRole by rememberSaveable { mutableStateOf(Role.EDITOR) }
    var token by remember(budget?.id, session?.userId) { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var promoting by remember { mutableStateOf(false) }
    var switching by remember { mutableStateOf(false) }
    var revoking by remember { mutableStateOf<Member?>(null) }
    var conflict by remember { mutableStateOf<PendingChange?>(null) }
    var invitations by remember(budget?.id) { mutableStateOf(emptyList<Invitation>()) }
    val ownerShared = budget != null && budget.principal == session?.userId && budget.type == BudgetType.SHARED && budget.role == Role.OWNER
    LaunchedEffect(budget?.id, ownerShared, status.lastSync, token) {
        if (ownerShared) {
            try { invitations = withContext(Dispatchers.IO) { vm.sync.invitations(budget!!.id) } }
            catch (_: dev.sharedledger.sync.CloudError) { }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!vm.sync.configured) {
            item { Panel(Modifier.fillMaxWidth()) {
                EmptyMessage(tr("Local mode"), tr("To enable cloud sync, configure a Supabase URL and publishable key when building the app."), Icons.Outlined.CloudOff)
            } }
        } else if (session == null) {
            item {
                Panel {
                    Text(tr(if (signingUp) "Create an account" else "Sign in"), style = MaterialTheme.typography.titleLarge)
                    emailNotice?.let { Text(tr(it), color = MaterialTheme.colorScheme.primary) }
                    if (signingUp) Field(tr("Display name"), name, { name = it })
                    Field(tr("Email"), email, { email = it; emailNotice = null })
                    OutlinedTextField(password, { password = it }, label = { Text(tr("Password")) }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                    Button({
                        val createName = name.takeIf { signingUp }
                        var signedIn = false
                        vm.execute(finished = {
                            password = ""
                            if (createName != null && !signedIn) {
                                signingUp = false
                                emailNotice = "Confirmation email requested. Open the newest link on this device."
                            }
                        }) {
                            signedIn = vm.auth.signIn(email, password, createName)
                            if (signedIn) vm.sync.synchronize()
                        }
                    }, enabled = !busy && email.isNotBlank() && password.isNotBlank() && (!signingUp || name.isNotBlank()), modifier = Modifier.fillMaxWidth()) {
                        Text(tr(if (signingUp) "Create account" else "Sign in"))
                    }
                    TextButton({ signingUp = !signingUp; emailNotice = null }, enabled = !busy) {
                        Text(tr(if (signingUp) "Use existing account" else "Create account"))
                    }
                    if (!signingUp) {
                        TextButton({
                            vm.execute(finished = {
                                emailNotice = "If the account exists and is unconfirmed, open the newest email on this device."
                            }) { vm.auth.resendConfirmation(email) }
                        }, enabled = !busy && email.isNotBlank()) { Text(tr("Resend confirmation email")) }
                        TextButton({
                            vm.execute(finished = {
                                emailNotice = "Password reset requested. Open the email on this device."
                            }) { vm.auth.requestRecovery(email) }
                        }, enabled = !busy && email.isNotBlank()) { Text(tr("Reset password")) }
                    }
                }
            }
        } else {
            item {
                Panel(Modifier.fillMaxWidth()) {
                    Text(session?.email.orEmpty(), style = MaterialTheme.typography.titleMedium)
                    Text(if (status.text == "Up to date" && scopedChanges.isNotEmpty()) "Changes pending" else status.text)
                    Text("${scopedChanges.size} pending · ${failures.size} failed · ${conflicts.size} conflicts")
                    Text(lastSync?.let { "Last successful sync · ${DateFormat.getDateTimeInstance().format(Date(it))}" }
                        ?: "Last successful sync hasn’t been recorded")
                    Row {
                        TextButton({ vm.execute { vm.sync.synchronize(retryFailed = true) } }, enabled = !status.running) {
                            Text(if (failures.isEmpty()) tr("Sync now") else "Retry sync")
                        }
                        TextButton({ switching = true }) { Text(tr("Sign out")) }
                        TextButton({ deleting = true }) { Text(tr("Delete account")) }
                    }
                }
            }
            if (budget != null && budget.principal == null) item {
                Panel(Modifier.fillMaxWidth()) {
                    Text(budget.name, style = MaterialTheme.typography.titleMedium)
                    Text("Sync this personal budget to your signed-in devices.")
                    Button({ promoting = true }) { Text(tr("Enable sync for this budget")) }
                }
            }
            item {
                Panel(Modifier.fillMaxWidth()) {
                    Text(tr("Join a shared budget"), style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(joinCode, { joinCode = it; joinError = null }, label = { Text(tr("Invitation code or link")) },
                        modifier = Modifier.fillMaxWidth(), maxLines = 3, enabled = !joining, isError = joinError != null,
                        supportingText = joinError?.let { message -> { Text(tr(message)) } })
                    Button({
                        joinError = null
                        vm.acceptInvitation(joinCode, { joinError = it }) { downloaded ->
                            joinCode = ""
                            if (downloaded) onBudgetJoined()
                        }
                    }, enabled = !busy && joinCode.isNotBlank()) {
                        JoinButtonLabel(joining)
                    }
                }
            }
            if (budget != null && budget.principal != null) item {
                Panel(Modifier.fillMaxWidth()) {
                    Text("${budget.name} members", style = MaterialTheme.typography.titleMedium)
                    state.ledger.members.filter { it.active }.forEach { member ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(member.name, Modifier.weight(1f))
                            if (ownerShared && member.role != Role.OWNER) {
                                Select("Role", member.role, listOf(Role.EDITOR, Role.VIEWER), { it.label() }, Modifier.width(108.dp)) {
                                    vm.execute("Role updated") { vm.sync.memberAccess(budget.id, member.userId, it.name) }
                                }
                                IconButton({ revoking = member }) { Icon(Icons.Outlined.PersonRemove, "Revoke ${member.name}'s access") }
                            } else Text(member.role.label())
                        }
                    }
                    if (ownerShared) {
                        Select("Invite as", inviteRole, listOf(Role.EDITOR, Role.VIEWER), { it.label() }, Modifier.fillMaxWidth()) { inviteRole = it }
                        Button({
                            var generated: String? = null
                            vm.execute(finished = { token = generated }) {
                                generated = vm.sync.invite(budget.id, inviteRole)
                            }
                        }, enabled = !busy) { Text(tr("Generate invitation")) }
                        invitations.forEach { invitation ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${invitation.role.label()} · ${invitation.expires.take(10)}" +
                                    when { invitation.revoked -> " · Revoked"; invitation.used > 0 -> " · Used"; else -> "" }, Modifier.weight(1f))
                                if (!invitation.revoked && invitation.used == 0) TextButton({
                                    vm.execute {
                                        vm.sync.revokeInvitation(budget.id, invitation.id)
                                        invitations = vm.sync.invitations(budget.id)
                                    }
                                }) { Text(tr("Revoke")) }
                            }
                        }
                    }
                }
            }
            if (failures.isNotEmpty()) item { Text("Failed changes", style = MaterialTheme.typography.titleLarge) }
            items(failures, key = { "failed-${it.kind}-${it.recordId}" }) { change ->
                Panel(Modifier.fillMaxWidth()) {
                    Text(change.failureTitle(), style = MaterialTheme.typography.titleMedium)
                    Text(state.budgets.find { it.id == change.budgetId }?.name ?: "Budget unavailable")
                    Text(change.failureMessage())
                }
            }
            if (conflicts.isNotEmpty()) item { Text(tr("Conflicts"), style = MaterialTheme.typography.titleLarge) }
            items(conflicts, key = { "${it.kind}-${it.recordId}" }) { change ->
                Panel(Modifier.fillMaxWidth()) {
                    Text("${state.budgets.find { it.id == change.budgetId }?.name} · ${change.kind.replaceFirstChar { it.titlecase() }}")
                    if (change.kind == "adjustment")
                        Text(tr("Open Accounts to review the adjustment against the latest balance."))
                    TextButton({ conflict = change }) { Text(tr("Compare changes")) }
                }
            }
        }
    }
    token?.let { code ->
        AlertDialog(onDismissRequest = { token = null }, title = { Text(tr("Invitation ready")) }, text = {
            Text("This one-use code expires in 24 hours. $code")
        }, confirmButton = {
            TextButton({
                val share = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, "Join my SharedLedger budget\nsharedledger://invite/$code")
                context.startActivity(Intent.createChooser(share, "Share invitation"))
                token = null
            }) { Text(tr("Share")) }
        }, dismissButton = {
            Row {
                TextButton({
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("SharedLedger invitation", code))
                    vm.notice("Invitation code copied")
                }) { Text(tr("Copy code")) }
                TextButton({ token = null }) { Text(tr("Close")) }
            }
        })
    }
    if (switching) Confirm("Sign out?", "Synced budgets will be hidden until you sign in again.", { switching = false }, "Sign out") {
        switching = false
        vm.execute { vm.auth.signOut() }
    }
    if (deleting) Confirm("Delete your account?", "This deletes your cloud account, every budget you own in the cloud, and those budgets' shared history.",
        { deleting = false }, "Delete account") {
        deleting = false
        vm.execute("Account deleted") { vm.auth.deleteAccount() }
    }
    if (promoting && budget != null) Confirm("Sync ${budget.name}?", "This uploads this budget and its financial records to your Supabase account.",
        { promoting = false }, "Enable sync") {
        promoting = false
        vm.execute { vm.repository.promote(budget.id); vm.sync.synchronize() }
    }
    revoking?.let { member ->
        Confirm("Revoke ${member.name}'s access?", "Their recorded transactions will remain in the budget.", { revoking = null }, "Revoke access") {
            revoking = null
            vm.execute { vm.sync.memberAccess(member.budgetId, member.userId, "REVOKE") }
        }
    }
    conflict?.let { change ->
        val role = state.budgets.find { it.id == change.budgetId }?.role
        AlertDialog(onDismissRequest = { conflict = null }, title = { Text("Choose which version to keep") },
            text = {
                Column(Modifier.heightIn(max = 350.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("Your version"), style = MaterialTheme.typography.titleMedium)
                    Text(changeSummary(change.body))
                    Text(tr("Server version"), style = MaterialTheme.typography.titleMedium)
                    Text(change.remoteBody?.let(::changeSummary) ?: "Unavailable")
                }
            }, confirmButton = {
                TextButton({ vm.execute("Conflict resolved", { conflict = null }) { vm.sync.resolve(change, false) } },
                    enabled = change.remoteBody != null || change.kind == "adjustment" || change.isShopping()) { Text(tr("Use server version")) }
            }, dismissButton = {
                if (change.kind != "adjustment" && (role == Role.OWNER || role == Role.EDITOR && (change.kind in listOf("entry", "rule") || change.isShopping())))
                    TextButton({ vm.execute("Change queued", { conflict = null }) { vm.sync.resolve(change, true); vm.sync.synchronize() } }) { Text(tr("Keep mine")) }
            })
    }
}

private fun changeSummary(body: String): String {
    val objectBody = ledgerJson.parseToJsonElement(body) as kotlinx.serialization.json.JsonObject
    if (objectBody.string("kind") in setOf(PlanKind.SHOPPING_LIST, PlanKind.SHOPPING_ITEM)) {
        val value = objectBody.string("payload")?.let { ledgerJson.parseToJsonElement(it) as? kotlinx.serialization.json.JsonObject }
        return listOf("name", "quantity", "unit", "note", "checked", "archived", "order")
            .mapNotNull { key -> value?.string(key)?.takeIf(String::isNotBlank)?.let { "$key · $it" } }.joinToString("\n")
    }
    return listOf("name", "type", "date", "currency", "amount", "note", "opening", "frequency", "start", "active", "archived",
        "accountId", "categoryId", "payer", "deletedAt").mapNotNull { key ->
        objectBody.string(key)?.takeIf { it.isNotBlank() }?.let { value ->
            if (key == "deletedAt") "Deleted" else "$key · $value"
        }
    }.joinToString("\n").take(1400)
}

@Composable
fun IncomingInvitation(uri: android.net.Uri?, vm: LedgerViewModel, clear: () -> Unit, openCloud: () -> Unit, onBudgetJoined: () -> Unit) {
    if (uri?.scheme != "sharedledger" || uri.host != "invite") return
    val session by vm.auth.session.collectAsState()
    val busy by vm.busy.collectAsState()
    val joining by vm.joiningInvitation.collectAsState()
    var error by remember(uri) { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = { if (!joining) clear() }, title = { Text(tr("Join a shared budget?")) },
        text = {
            val message = error
            Text(tr(message ?: if (session == null) "Please sign in before accepting an invitation."
                else "The invitation will add this budget to your account."),
                color = if (message != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        },
        confirmButton = {
            TextButton({
                if (session == null) { clear(); openCloud() }
                else {
                    error = null
                    vm.acceptInvitation(uri.toString(), { error = it }) { downloaded ->
                        clear()
                        if (downloaded) onBudgetJoined() else openCloud()
                    }
                }
            }, enabled = !busy) {
                if (session == null) Text(tr("Sign in")) else JoinButtonLabel(joining)
            }
        }, dismissButton = { TextButton(clear, enabled = !joining) { Text(tr("Cancel")) } })
}

@Composable
private fun JoinButtonLabel(joining: Boolean) {
    if (joining) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(8.dp))
    }
    Text(tr(if (joining) "Validating invitation…" else "Join budget"))
}
