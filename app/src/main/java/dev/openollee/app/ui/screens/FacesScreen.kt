package dev.openollee.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.openollee.app.protocol.OlleeTargets
import dev.openollee.app.ui.MainViewModel

@Composable
fun FacesScreen(vm: MainViewModel) {
    val watch by vm.watchState.collectAsState()
    var workingTable by remember(watch.facesTable) { mutableStateOf(watch.facesTable) }
    val hasChanges = workingTable != watch.facesTable
    val ordered = workingTable.orderedEntries

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text("Watch Faces (0x36/0x37)", style = MaterialTheme.typography.titleLarge)
                Text(
                    "${ordered.count { it.enabled }} enabled • ${ordered.count { it.starred }} favorite glance",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(
                onClick = { vm.ble.sendTargetRead(OlleeTargets.GET_FACES) },
                enabled = vm.ble.isConnected(),
            ) {
                Icon(Icons.Default.Refresh, null)
                Spacer(Modifier.width(4.dp))
                Text("Read")
            }
        }

        Spacer(Modifier.height(8.dp))

        Button(
            onClick = { vm.pushFaces(workingTable) },
            enabled = vm.ble.isConnected(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (hasChanges) "Push Updated Faces to Watch" else "Sync Faces Table to Watch")
        }

        Spacer(Modifier.height(8.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(ordered, key = { _, item -> item.id }) { index, entry ->
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (entry.enabled) {
                            MaterialTheme.colorScheme.surfaceVariant
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            IconButton(
                                onClick = {
                                    if (index > 0) {
                                        val ids = ordered.map { it.id }.toMutableList()
                                        val tmp = ids[index - 1]
                                        ids[index - 1] = ids[index]
                                        ids[index] = tmp
                                        workingTable = workingTable.withOrderedIds(ids)
                                    }
                                },
                                enabled = index > 0,
                            ) {
                                Icon(Icons.Default.ArrowUpward, contentDescription = "Move Up")
                            }
                            Text("#${entry.slot}", style = MaterialTheme.typography.labelMedium)
                            IconButton(
                                onClick = {
                                    if (index < ordered.lastIndex) {
                                        val ids = ordered.map { it.id }.toMutableList()
                                        val tmp = ids[index + 1]
                                        ids[index + 1] = ids[index]
                                        ids[index] = tmp
                                        workingTable = workingTable.withOrderedIds(ids)
                                    }
                                },
                                enabled = index < ordered.lastIndex,
                            ) {
                                Icon(Icons.Default.ArrowDownward, contentDescription = "Move Down")
                            }
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 8.dp),
                        ) {
                            Text(entry.label, fontWeight = FontWeight.SemiBold)
                            Text(
                                entry.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                "${entry.category.label} • ID 0x%02X".format(entry.id),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }

                        IconButton(
                            onClick = {
                                workingTable = workingTable.withFaceStarred(entry.id, !entry.starred)
                            },
                        ) {
                            Icon(
                                imageVector = if (entry.starred) Icons.Filled.Star else Icons.Outlined.StarBorder,
                                contentDescription = "Favorite Glance",
                                tint = if (entry.starred) {
                                    MaterialTheme.colorScheme.tertiary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }

                        Switch(
                            checked = entry.enabled,
                            onCheckedChange = { checked ->
                                workingTable = workingTable.withFaceEnabled(entry.id, checked)
                            },
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}
