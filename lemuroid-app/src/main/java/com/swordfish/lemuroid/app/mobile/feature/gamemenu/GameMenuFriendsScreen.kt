/*
 *     Copyright (C) 2026  Cartridge (soujoaomoraes)
 *
 *     This program is free software: you can redistribute it and/or modify
 *     it under the terms of the GNU General Public License as published by
 *     the Free Software Foundation, either version 3 of the License, or
 *     (at your option) any later version.
 *
 *     This program is distributed in the hope that it will be useful,
 *     but WITHOUT ANY WARRANTY; without even the implied warranty of
 *     MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *     GNU General Public License for more details.
 *
 *     You should have received a copy of the GNU General Public License
 *     along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.swordfish.lemuroid.app.mobile.feature.gamemenu

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.swordfish.lemuroid.lib.game.Friend
import com.swordfish.lemuroid.lib.game.Invite
import com.swordfish.lemuroid.lib.game.InviteStatus

@Composable
fun GameMenuFriendsScreen() {
    val context = LocalContext.current
    val controller =
        remember {
            LinkCableFriendsController(
                store = SharedPreferencesFriendStore(context),
                userId = linkCableFriendUserId(context),
            )
        }
    val friends by controller.friends.collectAsState()
    val invites by controller.invites.collectAsState()
    val available by controller.available.collectAsState()
    var showAdd by remember { mutableStateOf(false) }
    var showPair by remember { mutableStateOf(false) }
    var inviteTo by rememberSaveable { mutableStateOf("") }

    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        if (!available) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth().padding(16.dp, 8.dp),
            ) {
                Text(
                    text =
                        "Serviço de amigos indisponível. Convites e lista de amigos estão " +
                            "suspensos; a conexão local continua disponível.",
                    modifier = Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
        Text(
            "Amigos e convites • sessão " + controller.myId.take(8),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            "A conexão local (Link Cable) é independente: funciona mesmo com este serviço indisponível.",
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall,
        )

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = { showPair = true }, modifier = Modifier.weight(1f)) { Text("Vincular (consentimento)") }
            Button(onClick = { showAdd = true }, modifier = Modifier.weight(1f)) { Text("Adicionar amigo") }
        }

        Text(
            "Amigos",
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            style = MaterialTheme.typography.titleSmall,
        )
        if (friends.isEmpty()) {
            Text(
                "Nenhum amigo.",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        friends.forEach { friend ->
            FriendRow(friend, onRemove = { controller.removeFriend(friend.id) })
        }

        Text(
            "Convites",
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            style = MaterialTheme.typography.titleSmall,
        )
        OutlinedTextField(
            value = inviteTo,
            onValueChange = { inviteTo = it },
            label = { Text("Convidar amigo (id)") },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            singleLine = true,
        )
        Button(
            onClick = {
                if (inviteTo.isNotBlank()) {
                    controller.sendInvite(inviteTo.trim())
                    inviteTo = ""
                }
            },
            modifier = Modifier.padding(horizontal = 16.dp),
        ) { Text("Enviar convite") }

        if (invites.isEmpty()) {
            Text(
                "Nenhum convite.",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        invites.forEach { invite ->
            InviteRow(
                invite = invite,
                me = controller.myId,
                onAccept = { controller.acceptInvite(invite.id) },
                onDecline = { controller.declineInvite(invite.id) },
                onCancel = { controller.cancelInvite(invite.id) },
            )
        }
    }

    if (showAdd) {
        NameIdDialog(
            title = "Adicionar amigo",
            onDismiss = { showAdd = false },
            onConfirm = { id, name ->
                controller.addFriend(id.trim(), name.trim())
                showAdd = false
            },
        )
    }
    if (showPair) {
        PairDialog(
            onDismiss = { showPair = false },
            onConfirm = { token, id, name ->
                controller.confirmPairing(token.trim(), id.trim(), name.trim())
                showPair = false
            },
        )
    }
}

@Composable
private fun FriendRow(
    friend: Friend,
    onRemove: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(friend.name)
            Text(friend.id, style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = onRemove) { Text("Remover") }
    }
}

@Composable
private fun InviteRow(
    invite: Invite,
    me: String,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onCancel: () -> Unit,
) {
    val isIncoming = invite.to == me
    val canRespond = invite.status == InviteStatus.PENDING && (isIncoming || me == invite.from)
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                if (isIncoming) "Convite de ${invite.from}" else "Convite para ${invite.to}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(invite.status.name, style = MaterialTheme.typography.bodySmall)
        }
        if (canRespond) {
            if (isIncoming) {
                TextButton(onClick = onAccept) { Text("Aceitar") }
                TextButton(onClick = onDecline) { Text("Recusar") }
            } else {
                TextButton(onClick = onCancel) { Text("Cancelar") }
            }
        }
    }
}

@Composable
private fun NameIdDialog(
    title: String,
    onDismiss: () -> Unit,
    onConfirm: (id: String, name: String) -> Unit,
) {
    var id by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = id, onValueChange = { id = it }, label = { Text("Id") }, singleLine = true)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nome") },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(id, name) }) { Text("OK") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        },
    )
}

@Composable
private fun PairDialog(
    onDismiss: () -> Unit,
    onConfirm: (token: String, id: String, name: String) -> Unit,
) {
    var token by rememberSaveable { mutableStateOf("") }
    var id by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Vincular com consentimento") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Ambos precisam registrar o mesmo token de consentimento.")
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text("Token") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = id,
                    onValueChange = { id = it },
                    label = { Text("Id do amigo") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nome") },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(token, id, name) }) { Text("Vincular") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        },
    )
}
