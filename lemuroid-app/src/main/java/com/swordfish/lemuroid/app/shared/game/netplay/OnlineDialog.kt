package com.swordfish.lemuroid.app.shared.game.netplay

import android.app.AlertDialog
import android.content.Context
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.swordfish.lemuroid.lib.library.db.entity.Game

internal fun onlineDialog(
    context: Context,
    game: Game,
    done: () -> Unit,
) {
    val prefs = context.getSharedPreferences("relay", Context.MODE_PRIVATE)
    val form = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    fun field(
        label: String,
        initial: String,
    ) = EditText(context).apply {
        setSingleLine()
        hint = label
        setText(initial)
        isSaveEnabled = false
        form.addView(this)
    }
    val server =
        field("Relay Jolven ou domínio:porta", prefs.getString("host", null).orEmpty().ifBlank { Invite.DEFAULT_URL })
    val code = field("Código recebido para entrar", "")
    form.addView(
        TextView(context).apply {
            text =
                "Use um servidor e um jogador de confiança. Ambos recebem o estado e o save da partida. Ao criar, copie o convite e envie ao outro jogador. Expira em 3 minutos."
        },
    )
    val dialog =
        AlertDialog
            .Builder(context)
            .setTitle("Internet · 2 jogadores")
            .setView(form)
            .setNegativeButton("Cancelar", null)
            .setNeutralButton("Criar", null)
            .setPositiveButton("Entrar", null)
            .show()

    fun connect(owner: Boolean) {
        val address = server.text.toString().trim()
        val token =
            if (owner) {
                Invite.newCode()
            } else {
                code.text
                    .toString()
                    .trim()
                    .lowercase()
            }
        if (Invite.endpoint(address) == null) {
            server.error = "Informe o domínio e uma porta válida"
            return
        }
        if (!Invite.valid(token)) {
            code.error = "O convite tem 32 caracteres hexadecimais"
            return
        }
        prefs.edit().putString("host", address).apply()
        dialog.dismiss()
        CartridgeNetplay.online(game, address, token, owner)
        if (owner) {
            val label =
                TextView(context).apply {
                    text = token
                    setTextIsSelectable(true)
                    setPadding(36, 20, 36, 20)
                }
            AlertDialog
                .Builder(context)
                .setTitle("Convite · $address")
                .setView(label)
                .setPositiveButton("Copiar código") { _, _ ->
                    context
                        .getSystemService(android.content.ClipboardManager::class.java)
                        ?.setPrimaryClip(android.content.ClipData.newPlainText("Link Cable", token))
                }.setNegativeButton("Voltar ao jogo", null)
                .setOnDismissListener { done() }
                .show()
        } else {
            done()
        }
    }
    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { connect(true) }
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { connect(false) }
}
