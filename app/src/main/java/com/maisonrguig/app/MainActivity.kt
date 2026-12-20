package com.maisonrguig.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import com.maisonrguig.app.ui.HomeScreen
import com.maisonrguig.app.ui.HomeViewModel

class MainActivity : ComponentActivity() {
    private val viewModel: HomeViewModel by viewModels { HomeViewModel.Factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as MaisonRguigApplication
        if (savedInstanceState == null && app.syncEngine.isConfigured) {
            app.syncScheduler.schedulePeriodicSync()
            app.syncScheduler.requestSync()
        }
        setContent {
            MaterialTheme {
                HomeScreen(viewModel)
            }
        }
    }
}
