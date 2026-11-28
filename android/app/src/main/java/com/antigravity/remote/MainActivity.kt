package com.antigravity.remote

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.antigravity.remote.ui.navigation.AntigravityRoot
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private val deepLinkUri = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        deepLinkUri.value = intent?.dataString
        val app = application as AntigravityApp
        setContent {
            val currentUri by deepLinkUri.collectAsState()
            AntigravityRoot(
                container = app.container,
                initialPairingUri = currentUri,
                onDeepLinkConsumed = { deepLinkUri.value = null }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.dataString?.let { uri ->
            deepLinkUri.value = uri
        }
    }
}
