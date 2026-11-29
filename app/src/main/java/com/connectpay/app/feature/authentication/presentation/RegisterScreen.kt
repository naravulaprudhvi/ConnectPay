package com.connectpay.app.feature.authentication.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.connectpay.app.BuildConfig
import com.connectpay.app.core.common.MoneyFormatter
import com.connectpay.app.ui.components.ConnectPayTextField
import com.connectpay.app.ui.components.PrimaryButton

@Composable
fun RegisterScreen(
    viewModel: AuthViewModel,
    onRegistered: () -> Unit,
    onNavigateToLogin: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var username by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var confirmPassword by rememberSaveable { mutableStateOf("") }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) { viewModel.clearErrors() }

    AuthLayout(title = "Create your account", subtitle = "Register to chat and send demo money.") {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        ) {
            Text(
                text = "New accounts receive ${MoneyFormatter.format(BuildConfig.DEMO_STARTING_BALANCE_MINOR)} simulated demo starting balance.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(12.dp),
            )
        }
        ConnectPayTextField(
            value = username,
            onValueChange = { username = it; viewModel.clearErrors() },
            label = "Username",
            leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
            imeAction = ImeAction.Next,
            errorText = state.usernameError,
            enabled = !state.isLoading,
        )
        ConnectPayTextField(
            value = email,
            onValueChange = { email = it; viewModel.clearErrors() },
            label = "Email",
            leadingIcon = { Icon(Icons.Default.Email, contentDescription = null) },
            keyboardType = KeyboardType.Email,
            imeAction = ImeAction.Next,
            errorText = state.emailError,
            enabled = !state.isLoading,
        )
        ConnectPayTextField(
            value = password,
            onValueChange = { password = it; viewModel.clearErrors() },
            label = "Password (min 6 characters)",
            leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
            trailingIcon = {
                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                    Icon(
                        imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = if (passwordVisible) "Hide password" else "Show password",
                    )
                }
            },
            isPassword = !passwordVisible,
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Next,
            errorText = state.passwordError,
            enabled = !state.isLoading,
        )
        ConnectPayTextField(
            value = confirmPassword,
            onValueChange = { confirmPassword = it; viewModel.clearErrors() },
            label = "Confirm password",
            leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
            isPassword = !passwordVisible,
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Done,
            onImeAction = {
                viewModel.register(username, email, password, confirmPassword, onRegistered)
            },
            errorText = state.confirmPasswordError,
            enabled = !state.isLoading,
        )
        state.errorMessage?.let {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
            ) {
                Text(
                    text = it,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
        PrimaryButton(
            text = "Create account",
            loading = state.isLoading,
            onClick = { viewModel.register(username, email, password, confirmPassword, onRegistered) },
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
        ) {
            TextButton(onClick = onNavigateToLogin, enabled = !state.isLoading) {
                Text("Already have an account? Log in")
            }
        }
    }
}
