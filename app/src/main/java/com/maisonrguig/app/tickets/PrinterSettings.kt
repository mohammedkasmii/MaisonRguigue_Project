package com.maisonrguig.app.tickets

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class PrinterMode(val label: String) {
    SIMULATION("Simulation"),
    BLUETOOTH("Bluetooth réel"),
    PANNE("Simuler une panne"),
    PARTIEL("Simuler un échec partiel"),
}

enum class PaperWidth(val dots: Int, val label: String) { MM_58(384, "58 mm · 384 points"), MM_80(576, "80 mm · 576 points") }

data class PrinterSettings(
    val mode: PrinterMode = PrinterMode.SIMULATION,
    val address: String = "",
    val name: String = "",
    val paper: PaperWidth = PaperWidth.MM_80,
    val cut: Boolean = true,
)

/** Remembers the printer of this tablet. It is not part of a backup: another tablet has its own pairing. */
class PrinterSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("imprimante", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())
    val settings: StateFlow<PrinterSettings> = state

    private fun load(): PrinterSettings {
        val default = PrinterSettings()
        return PrinterSettings(
            mode = PrinterMode.entries.firstOrNull { it.name == prefs.getString("mode", null) } ?: default.mode,
            address = prefs.getString("adresse", null).orEmpty(),
            name = prefs.getString("nom", null).orEmpty(),
            paper = PaperWidth.entries.firstOrNull { it.name == prefs.getString("papier", null) } ?: default.paper,
            cut = prefs.getBoolean("decoupe", default.cut),
        )
    }

    fun save(settings: PrinterSettings) {
        prefs.edit()
            .putString("mode", settings.mode.name)
            .putString("adresse", settings.address)
            .putString("nom", settings.name)
            .putString("papier", settings.paper.name)
            .putBoolean("decoupe", settings.cut)
            .apply()
        state.value = settings
    }
}
