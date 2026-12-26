package com.maisonrguig.app

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.maisonrguig.app.ui.AppViewModel
import com.maisonrguig.app.ui.MaisonApp
import com.maisonrguig.app.ui.MaisonTheme
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val viewModel: AppViewModel by viewModels { AppViewModel.Factory }

    /** The calendar and Android's own labels are in French whatever the tablet's language. */
    override fun attachBaseContext(newBase: Context) {
        val french = Configuration(newBase.resources.configuration).apply { setLocale(Locale.FRANCE) }
        super.attachBaseContext(newBase.createConfigurationContext(french))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val bars = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        super.onCreate(savedInstanceState)
        setContent {
            MaisonTheme {
                MaisonApp(viewModel)
            }
        }
    }
}
