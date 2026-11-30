package com.connectpay.app.feature.authentication.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.connectpay.app.ui.components.ConnectPayTopBar

/** Shown when google-services.json is absent, so the app never crashes on missing Firebase config. */
@Composable
fun ConfigMissingScreen(onContinuePreview: () -> Unit) {
    Scaffold(topBar = { ConnectPayTopBar(title = "Firebase setup needed") }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("This build has no Firebase configuration.", style = MaterialTheme.typography.titleMedium)
                    Text("1. Create a Firebase project and add an Android app with package com.connectpay.app.")
                    Text("2. Download google-services.json and place it in the app/ folder.")
                    Text("3. Sync Gradle and run again.")
                    Text("See README.md and docs/CONFIGURATION.md for the full steps.")
                }
            }
            OutlinedButton(onClick = onContinuePreview, modifier = Modifier.fillMaxWidth()) {
                Text("Continue in UI preview mode (no backend)")
            }
        }
    }
}
