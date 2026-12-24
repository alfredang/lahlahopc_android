package com.tertiaryinfotech.plannerapp.ui.workforce

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tertiaryinfotech.plannerapp.workforce.model.KIND_AGENT
import com.tertiaryinfotech.plannerapp.workforce.model.KIND_HUMAN
import com.tertiaryinfotech.plannerapp.workforce.model.Member
import com.tertiaryinfotech.plannerapp.workforce.model.Org
import com.tertiaryinfotech.plannerapp.workforce.model.Team
import com.tertiaryinfotech.plannerapp.workforce.provider.Provider

fun modelLine(member: Member): String =
    "${Provider.of(member.model.provider)?.label ?: member.model.provider} · ${member.model.model.ifBlank { "no model" }}"

/** Team: agents then humans, with add, edit, duplicate, delete and the enabled switch. */
@Composable
fun TeamSection(vm: WorkforceViewModel, team: Team, open: (Page) -> Unit) {
    var deleting by remember { mutableStateOf<Member?>(null) }
    val coordinator = Org.coordinator(team)
    val agents = team.members.filter { it.isAgent }
    val humans = team.members.filter { it.isHuman }

    deleting?.let { m ->
        val reports = Org.reports(team, m.id).size
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${m.name.ifBlank { "this member" }}?") },
            text = {
                Text(
                    (if (reports > 0) "Their $reports direct ${if (reports == 1) "report moves" else "reports move"} up to their manager. " else "") +
                        "Cards assigned to them become unassigned.",
                )
            },
            confirmButton = { TextButton(onClick = { vm.deleteMember(m.id); deleting = null }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }

    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalButton(onClick = { open(Page.MemberEdit(null, KIND_AGENT)) }) { Text("Add agent") }
                OutlinedButton(onClick = { open(Page.MemberEdit(null, KIND_HUMAN)) }) { Text("Add person") }
            }
        }
        if (agents.isNotEmpty()) item { GroupLabel("Agents", Modifier.padding(start = 4.dp, top = 8.dp)) }
        items(agents, key = { it.id }) { m ->
            MemberRow(vm, m, m.id == coordinator?.id, { open(Page.MemberEdit(m.id, m.kind)) }, { deleting = m })
        }
        if (humans.isNotEmpty()) item { GroupLabel("People", Modifier.padding(start = 4.dp, top = 8.dp)) }
        items(humans, key = { it.id }) { m ->
            MemberRow(vm, m, false, { open(Page.MemberEdit(m.id, m.kind)) }, { deleting = m })
        }
    }
}

@Composable
private fun MemberRow(vm: WorkforceViewModel, m: Member, coordinator: Boolean, onEdit: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onEdit),
    ) {
        Row(Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.alpha(if (m.enabled) 1f else 0.45f)) { MemberAvatar(m) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f).alpha(if (m.enabled) 1f else 0.45f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(m.name.ifBlank { "Unnamed" }, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (coordinator) Pill("Coordinator", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                }
                if (m.role.isNotBlank()) Text(m.role, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (m.isAgent) modelLine(m) else m.contact.ifBlank { "Person" },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(checked = m.enabled, onCheckedChange = { vm.setMemberEnabled(m.id, it) })
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More for ${m.name}") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Edit") }, onClick = { menu = false; onEdit() })
                    DropdownMenuItem(text = { Text("Duplicate") }, onClick = { menu = false; vm.duplicateMember(m.id) })
                    DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

// ---- org chart ----------------------------------------------------------------------------------

private class Node(val member: Member, val depth: Int, var x: Float = 0f, val children: MutableList<Node> = ArrayList())

private const val NODE_W = 148f
private const val NODE_H = 126f
private const val GAP_X = 12f
private const val GAP_Y = 40f

/** Places a subtree: leaves take the next free slot, a parent sits centred over its children. */
private fun place(node: Node, next: FloatArray) {
    if (node.children.isEmpty()) {
        node.x = next[0]
        next[0] += NODE_W + GAP_X
    } else {
        node.children.forEach { place(it, next) }
        node.x = (node.children.first().x + node.children.last().x) / 2f
    }
}

private fun build(team: Team, member: Member, depth: Int, seen: MutableSet<String>, all: MutableList<Node>): Node {
    val node = Node(member, depth)
    all += node
    seen += member.id
    for (child in Org.reports(team, member.id)) if (child.id !in seen) node.children += build(team, child, depth + 1, seen, all)
    return node
}

/** Org chart: the tree by manager with the roots at the top. Tap a node to edit it. */
@Composable
fun OrgChartSection(team: Team, onEdit: (String) -> Unit) {
    val all = ArrayList<Node>()
    val seen = HashSet<String>()
    val roots = Org.roots(team).map { build(team, it, 0, seen, all) }
    val next = floatArrayOf(0f)
    roots.forEach { place(it, next) }
    val width = (next[0] - GAP_X).coerceAtLeast(NODE_W)
    val depth = (all.maxOfOrNull { it.depth } ?: 0) + 1
    val height = depth * NODE_H + (depth - 1) * GAP_Y
    val line = MaterialTheme.colorScheme.outline

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(
            "Tap a member to edit them. \"Reports to\" in the editor moves them in the chart.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp),
        )
        Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(20.dp), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.size(width.dp, height.dp)) {
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = 2.dp.toPx()
                    for (node in all) {
                        if (node.children.isEmpty()) continue
                        val px = (node.x + NODE_W / 2).dp.toPx()
                        val bottom = (node.depth * (NODE_H + GAP_Y) + NODE_H).dp.toPx()
                        val mid = bottom + (GAP_Y / 2).dp.toPx()
                        val top = bottom + GAP_Y.dp.toPx()
                        drawLine(line, Offset(px, bottom), Offset(px, mid), stroke, StrokeCap.Round)
                        val first = (node.children.first().x + NODE_W / 2).dp.toPx()
                        val last = (node.children.last().x + NODE_W / 2).dp.toPx()
                        drawLine(line, Offset(first, mid), Offset(last, mid), stroke, StrokeCap.Round)
                        for (child in node.children) {
                            val cx = (child.x + NODE_W / 2).dp.toPx()
                            drawLine(line, Offset(cx, mid), Offset(cx, top), stroke, StrokeCap.Round)
                        }
                    }
                }
                for (node in all) {
                    val m = node.member
                    val shape = RoundedCornerShape(14.dp)
                    Column(
                        Modifier.offset(node.x.dp, (node.depth * (NODE_H + GAP_Y)).dp).size(NODE_W.dp, NODE_H.dp)
                            .alpha(if (m.enabled) 1f else 0.45f)
                            .clip(shape)
                            .background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                            .clickable { onEdit(m.id) }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MemberAvatar(m, 26)
                            Text(m.name.ifBlank { "Unnamed" }, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(m.role.ifBlank { " " }, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(4.dp))
                        Pill(if (m.isAgent) "Agent" else "Human")
                        if (m.isAgent) {
                            Text(
                                m.model.model.ifBlank { "no model" }, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
