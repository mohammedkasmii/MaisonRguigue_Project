package com.maisonrguig.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maisonrguig.app.R
import com.maisonrguig.app.orders.Order
import com.maisonrguig.app.orders.OrderStatus
import com.maisonrguig.app.orders.customerName
import com.maisonrguig.app.orders.formatDay
import com.maisonrguig.app.orders.formatPrice
import com.maisonrguig.app.orders.isOverdue
import com.maisonrguig.app.orders.pickupDate
import com.maisonrguig.app.orders.typeLabel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** True when two columns fit: a tablet in landscape. */
val LocalWide = compositionLocalOf { false }

private val CardShape = RoundedCornerShape(18.dp)
private val ButtonShape = RoundedCornerShape(12.dp)
private val ContentWidth = 1100.dp

// ---- Loading ----

class Loaded<T>(val ready: Boolean, val value: T?, val failed: Boolean, val retry: () -> Unit)

/** Follows a query. A database error shows a message and « Réessayer » instead of closing the app. */
@Composable
fun <T> load(vararg keys: Any?, query: () -> Flow<T>): Loaded<T> {
    var attempt by remember { mutableIntStateOf(0) }
    val retry = { attempt++; Unit }
    val flow =
        remember(*keys, attempt) {
            query().map { Loaded(ready = true, value = it, failed = false, retry = retry) }
                .catch { emit(Loaded(ready = false, value = null, failed = true, retry = retry)) }
        }
    val state by flow.collectAsStateWithLifecycle(Loaded<T>(ready = false, value = null, failed = false, retry = retry))
    return state
}

@Composable
fun LoadStatus(loaded: Loaded<*>) {
    if (loaded.failed) {
        AppCard {
            ErrorText("Les données n’ont pas pu être lues.")
            SecondaryButton("Réessayer", onClick = loaded.retry)
        }
    } else if (!loaded.ready) {
        Text("Chargement…", color = Colors.Muted)
    }
}

// ---- Page layouts ----

/** A page made of a list, which may be long. */
@Composable
fun ListPage(title: String, content: LazyListScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = ContentWidth).fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "titre") { PageTitle(title) }
            content()
        }
    }
}

/** A form: every field stays alive while scrolling and [actions] stay visible above the keyboard. */
@Composable
fun FormPage(title: String, actions: @Composable RowScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier.widthIn(max = ContentWidth).fillMaxWidth().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                PageTitle(title)
                content()
            }
        }
        ActionBar(actions)
    }
}

@Composable
fun ActionBar(actions: @Composable RowScope.() -> Unit) {
    Surface(color = Color.White, border = BorderStroke(1.dp, Colors.Line)) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(
                modifier = Modifier.widthIn(max = ContentWidth).fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
        }
    }
}

/** Side by side in landscape, one under the other in portrait. */
@Composable
fun TwoPanes(first: @Composable ColumnScope.() -> Unit, second: @Composable ColumnScope.() -> Unit) {
    if (LocalWide.current) {
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp), content = first)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp), content = second)
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            first()
            second()
        }
    }
}

// ---- Text ----

@Composable
fun PageTitle(text: String) {
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium, color = Colors.Ink)
}

@Composable
fun SectionTitle(text: String) {
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, color = Colors.Ink)
}

@Composable
fun MutedText(text: String) {
    Text(text, color = Colors.Muted, style = MaterialTheme.typography.bodyMedium)
}

@Composable
fun ErrorText(text: String) {
    Text(text, color = Colors.Danger, fontWeight = FontWeight.SemiBold)
}

/** A label and its value, on one line. */
@Composable
fun Fact(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(0.4f), color = Colors.Muted)
        Text(value, Modifier.weight(0.6f), fontWeight = FontWeight.SemiBold)
    }
}

// ---- Containers and buttons ----

@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    color: Color = Color.White,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = CardShape,
        color = color,
        border = BorderStroke(1.dp, Colors.Line),
    ) {
        Column(
            modifier = (if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick, modifier.heightIn(min = 52.dp), enabled = enabled, shape = ButtonShape) { Text(text) }
}

@Composable
fun SecondaryButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val color = if (danger) Colors.Danger else Colors.Brown
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 52.dp),
        enabled = enabled,
        shape = ButtonShape,
        border = BorderStroke(1.dp, if (enabled) color else Colors.Line),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = color),
    ) { Text(text) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ButtonRow(content: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
fun Choice(text: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) PrimaryButton("✓ $text", onClick = onClick) else SecondaryButton(text, onClick = onClick)
}

// ---- Fields ----

enum class FieldKind { TEXT, NAME, PHONE, PRICE, LONG }

@Composable
fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    kind: FieldKind = FieldKind.TEXT,
    placeholder: String = "",
    error: String? = null,
    enabled: Boolean = true,
    last: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier.fillMaxWidth().semantics { if (error != null) error(error) },
        enabled = enabled,
        label = { Text(label) },
        placeholder = if (placeholder.isEmpty()) null else ({ Text(placeholder) }),
        isError = error != null,
        supportingText = error?.let { { Text(it, fontWeight = FontWeight.SemiBold) } },
        singleLine = kind != FieldKind.LONG,
        minLines = if (kind == FieldKind.LONG) 4 else 1,
        shape = ButtonShape,
        keyboardOptions =
            KeyboardOptions(
                capitalization =
                    when (kind) {
                        FieldKind.NAME -> KeyboardCapitalization.Words
                        FieldKind.LONG -> KeyboardCapitalization.Sentences
                        else -> KeyboardCapitalization.None
                    },
                keyboardType =
                    when (kind) {
                        FieldKind.PHONE -> KeyboardType.Phone
                        FieldKind.PRICE -> KeyboardType.Decimal
                        else -> KeyboardType.Text
                    },
                imeAction =
                    when {
                        kind == FieldKind.LONG -> ImeAction.Default
                        last -> ImeAction.Done
                        else -> ImeAction.Next
                    },
            ),
    )
}

@Composable
fun SearchField(value: String, onChange: (String) -> Unit, placeholder: String) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text("Rechercher") },
        placeholder = { Text(placeholder) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        trailingIcon = { if (value.isNotEmpty()) TextButton({ onChange("") }) { Text("Effacer") } },
        singleLine = true,
        shape = ButtonShape,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
    )
}

/** The whole field opens the calendar, so a date is always valid. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateField(
    label: String,
    date: LocalDate,
    onChange: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
    min: LocalDate? = null,
    max: LocalDate? = null,
    error: String? = null,
    enabled: Boolean = true,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        MutedText(label)
        SecondaryButton(
            text = if (enabled) "${formatDay(date)} • Choisir" else formatDay(date),
            enabled = enabled,
            danger = error != null,
            onClick = { open = true },
        )
        if (error != null) ErrorText(error)
    }
    if (open) {
        val state =
            rememberDatePickerState(
                initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
                selectableDates =
                    object : SelectableDates {
                        override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                            val day = utcTimeMillis.toDay()
                            return (min == null || day >= min) && (max == null || day <= max)
                        }

                        override fun isSelectableYear(year: Int): Boolean =
                            (min == null || year >= min.year) && (max == null || year <= max.year)
                    },
            )
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(
                    enabled = state.selectedDateMillis != null,
                    onClick = {
                        state.selectedDateMillis?.let { onChange(it.toDay()) }
                        open = false
                    },
                ) { Text("Valider la date") }
            },
            dismissButton = { TextButton({ open = false }) { Text("Fermer") } },
        ) { DatePicker(state) }
    }
}

private fun Long.toDay(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()

// ---- Dialogs ----

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirm: String,
    danger: Boolean = false,
    dismiss: String = "Retour",
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm()
                    onDismiss()
                },
                modifier = Modifier.heightIn(min = 52.dp),
                shape = ButtonShape,
                colors = ButtonDefaults.buttonColors(containerColor = if (danger) Colors.Danger else Colors.Brown),
            ) { Text(confirm) }
        },
        dismissButton = { SecondaryButton(dismiss, onClick = onDismiss) },
    )
}

/** Asks before « Retour » loses what was typed. */
@Composable
fun ConfirmLeaving(unsaved: Boolean, onLeave: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = unsaved) { asking = true }
    if (asking) {
        ConfirmDialog(
            title = "Brouillon non enregistré",
            text = "Quitter cet écran et perdre les modifications ?",
            confirm = "Quitter",
            danger = true,
            dismiss = "Continuer la saisie",
            onDismiss = { asking = false },
            onConfirm = onLeave,
        )
    }
}

// ---- Orders ----

@Composable
fun StatusBadge(order: Order, today: LocalDate) {
    val late = order.isOverdue(today)
    val (text, color) =
        when {
            late -> "En retard" to Colors.Late
            order.statut == OrderStatus.RECUPEREE -> order.statut.label to Colors.Green
            order.statut == OrderStatus.ANNULEE -> order.statut.label to Colors.Danger
            else -> order.statut.label to Colors.Brown
        }
    Text(
        text,
        modifier = Modifier.background(color.copy(alpha = 0.12f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 5.dp),
        color = color,
        fontWeight = FontWeight.Bold,
        style = MaterialTheme.typography.bodyMedium,
    )
}

/** One order in a list: tap to open it. [collectable] adds the « Récupérée » action. */
@Composable
fun OrderRow(viewModel: AppViewModel, order: Order, today: LocalDate, collectable: Boolean = false) {
    AppCard(onClick = { viewModel.go(Route.OrderPage(order.id)) }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("n°${order.id} · ${order.customerName}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            StatusBadge(order, today)
        }
        MutedText("${order.typeLabel} · Récupération le ${formatDay(order.pickupDate)} · ${order.telephone}")
        Text(order.contenu, maxLines = 3)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(formatPrice(order.prixCentimes), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (collectable && order.statut == OrderStatus.EN_ATTENTE) CollectButton(viewModel, order)
        }
    }
}

/** The only way an order becomes « Récupérée »: a member of staff taps, then confirms. */
@Composable
fun CollectButton(viewModel: AppViewModel, order: Order, primary: Boolean = false) {
    var asking by rememberSaveable(order.id) { mutableStateOf(false) }
    if (primary) {
        PrimaryButton("Marquer récupérée") { asking = true }
    } else {
        SecondaryButton("Marquer récupérée") { asking = true }
    }
    if (asking) {
        ConfirmDialog(
            title = "Commande n°${order.id} récupérée ?",
            text = "Confirmez que la commande de ${order.customerName} a été remise.",
            confirm = "Oui, récupérée",
            onDismiss = { asking = false },
            onConfirm = { viewModel.run { viewModel.repository.markCollected(order.id) } },
        )
    }
}
