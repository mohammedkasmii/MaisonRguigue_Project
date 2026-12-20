package com.maisonrguig.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.maisonrguig.app.domain.PinHashes
import com.maisonrguig.app.domain.BAKERY_TIME_ZONE
import com.maisonrguig.app.domain.StaffMember
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** First start with a backend: the admin signs the tablet in with the tablet's own account. */
@Composable
internal fun TabletSignIn(
    isSaving: Boolean,
    feedback: FormFeedback?,
    existingCode: String?,
    onSubmit: (String, String) -> Unit,
) {
    var email by rememberSaveable { mutableStateOf("") }
    // Not saved across recreation on purpose: the password should not outlive the screen.
    var password by remember { mutableStateOf("") }
    Column(
        modifier = Modifier.padding(32.dp).widthIn(max = 560.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Connecter cette tablette", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Saisissez le compte de la tablette fourni par l'administrateur. Le serveur attribue le code tablette " +
                "(ex. A) qui préfixe les numéros de commande. Une connexion internet est nécessaire cette fois-ci.",
        )
        if (existingCode != null) {
            Text(
                "Cette tablette utilise déjà le code $existingCode : connectez-la avec le compte de la tablette " +
                    "$existingCode. Ses enregistrements restent sur la tablette.",
                color = MaterialTheme.colorScheme.primary,
            )
        }
        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("Identifiant de la tablette (e-mail)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Mot de passe de la tablette") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        FeedbackText(feedback)
        Button(onClick = { onSubmit(email, password) }, enabled = !isSaving && email.isNotBlank() && password.isNotEmpty()) {
            Text(if (isSaving) "Connexion…" else "Connecter la tablette")
        }
    }
}

/** Shared tablet: each person chooses their name and enters their PIN. Works offline. */
@Composable
internal fun StaffPicker(
    tabletCode: String,
    candidates: List<StaffMember>,
    isChecking: Boolean,
    feedback: FormFeedback?,
    banner: SyncBanner,
    isSyncing: Boolean,
    onUnlock: (String, String) -> Unit,
    onSyncNow: () -> Unit,
) {
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var pin by remember { mutableStateOf("") }
    val selected = candidates.firstOrNull { it.id == selectedId }
    Column(
        modifier = Modifier.padding(32.dp).widthIn(max = 640.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Maison Rguig · Tablette $tabletCode", style = MaterialTheme.typography.headlineSmall)
        SyncBannerView(banner = banner, isSyncing = isSyncing, onSyncNow = onSyncNow)
        Text("Qui utilise la tablette ?", style = MaterialTheme.typography.titleMedium)
        if (candidates.isEmpty()) {
            Text(
                "Aucune personne ne peut encore se connecter sur cette tablette. Vérifiez la connexion puis " +
                    "touchez « Synchroniser » pour télécharger la liste du personnel.",
            )
        }
        candidates.forEach { person ->
            val isSelected = person.id == selectedId
            OutlinedButton(
                onClick = {
                    selectedId = person.id
                    pin = ""
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text((if (isSelected) "✓ " else "") + "${person.displayName} · ${person.rolesLabel}")
            }
        }
        if (selected != null) {
            OutlinedTextField(
                value = pin,
                onValueChange = { value -> pin = value.filter(Char::isDigit).take(PinHashes.MAX_LENGTH) },
                label = { Text("Code PIN de ${selected.displayName}") },
                supportingText = { Text("${PinHashes.MIN_LENGTH} à ${PinHashes.MAX_LENGTH} chiffres") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth(),
            )
            FeedbackText(feedback)
            Button(onClick = { onUnlock(selected.id, pin) }, enabled = !isChecking && PinHashes.isWellFormedPin(pin)) {
                Text(if (isChecking) "Vérification…" else "Ouvrir ma session")
            }
        }
    }
}

@Composable
internal fun StaffBar(tabletCode: String, staff: StaffMember, onSwitch: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Maison Rguig · Tablette $tabletCode", style = MaterialTheme.typography.headlineSmall)
        Text("Connecté : ${staff.displayName} (${staff.rolesLabel})", style = MaterialTheme.typography.titleSmall)
        TextButton(onClick = onSwitch) { Text("Changer de personne") }
    }
}

/** Tells staff plainly whether other tablets have their records yet. */
@Composable
internal fun SyncBannerView(banner: SyncBanner, isSyncing: Boolean, onSyncNow: () -> Unit) {
    val warning = !banner.configured || banner.problem != null || banner.rejected > 0
    Surface(
        color = if (warning) Color(0xFFFFF3E0) else Color(0xFFE8F5E9),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (!banner.configured) {
                    Text("Serveur non configuré : les enregistrements restent sur cette tablette et ne sont pas partagés.")
                } else {
                    SyncDetails(banner)
                }
            }
            if (banner.configured) {
                OutlinedButton(onClick = onSyncNow, enabled = !isSyncing) {
                    Text(if (isSyncing) "Synchronisation…" else "Synchroniser")
                }
            }
        }
    }
}

@Composable
private fun SyncDetails(banner: SyncBanner) {
    Text(
        when {
            banner.pending == 0 -> "Tous les enregistrements de cette tablette sont envoyés."
            banner.pending == 1 -> "1 enregistrement attend l'envoi : les autres tablettes ne l'ont pas encore."
            else -> "${banner.pending} enregistrements attendent l'envoi : les autres tablettes ne les ont pas encore."
        },
    )
    if (banner.rejected > 0) {
        Text(
            "${banner.rejected} refusé(s) par le serveur : voir « À vérifier » dans la liste.",
            color = MaterialTheme.colorScheme.error,
        )
    }
    banner.problem?.let { Text("Dernière tentative : $it", color = MaterialTheme.colorScheme.error) }
    Text(
        "Dernière synchronisation réussie : " + (banner.lastSuccessAtEpochMs?.let(::formatTime) ?: "jamais"),
        style = MaterialTheme.typography.bodySmall,
    )
}

private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM HH:mm")

private fun formatTime(epochMs: Long): String =
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.of(BAKERY_TIME_ZONE)).format(TIME_FORMAT)
