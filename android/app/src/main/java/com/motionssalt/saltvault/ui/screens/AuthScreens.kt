package com.motionssalt.saltvault.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.motionssalt.saltvault.R
import com.motionssalt.saltvault.core.telegram.TgAuthState
import com.motionssalt.saltvault.ui.components.ErrorBanner
import com.motionssalt.saltvault.ui.components.VaultCard
import com.motionssalt.saltvault.ui.theme.SaltSpacing

@Composable
fun AdminSignInScreen(
    defaultWorkerUrl: String,
    busy: Boolean,
    error: String?,
    onSignIn: (workerUrl: String, password: String) -> Unit,
) {
    var workerUrl by remember { mutableStateOf(defaultWorkerUrl) }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .systemBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = SaltSpacing.lg, vertical = SaltSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(68.dp)
                .clip(RoundedCornerShape(20.dp)),
        ) {
            Image(
                painter = painterResource(R.drawable.ic_launcher_background),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
            )
            Image(
                painter = painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = "SaltVault",
                modifier = Modifier.fillMaxSize(),
            )
        }
        Spacer(Modifier.height(SaltSpacing.md))
        Text("SaltVault", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(SaltSpacing.xxs))
        Text(
            "Private Telegram MTProto storage vault",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(SaltSpacing.lg))

        VaultCard {
            Column(modifier = Modifier.padding(SaltSpacing.md), verticalArrangement = Arrangement.spacedBy(SaltSpacing.sm)) {
                Text("Control plane sign in", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = workerUrl,
                    onValueChange = { workerUrl = it },
                    label = { Text("Worker URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Admin password") },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    leadingIcon = { Icon(Icons.Rounded.Lock, contentDescription = null) },
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (showPassword) "Hide password" else "Show password",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!error.isNullOrBlank()) {
                    ErrorBanner(error)
                }
                Spacer(Modifier.height(SaltSpacing.xxs))
                Button(
                    onClick = { onSignIn(workerUrl.trim(), password) },
                    enabled = !busy && workerUrl.isNotBlank() && password.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    if (busy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    else Text("Sign in")
                }
            }
        }
        Spacer(Modifier.height(SaltSpacing.md))
        Text(
            "Session tokens and Telegram keys are encrypted with Android Keystore. Zero secrets are stored inside the APK.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun TelegramAuthDialogContent(
    authState: TgAuthState,
    authError: String?,
    onStart: () -> Unit,
    onSubmitPhone: (String) -> Unit,
    onSubmitCode: (String) -> Unit,
    onSubmitPassword: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var phone by remember { mutableStateOf("+234") }
    var code by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(SaltSpacing.sm)) {
        when (authState) {
            TgAuthState.NOT_STARTED, TgAuthState.LOGGED_OUT, TgAuthState.ERROR -> {
                Text(
                    "Sign in this app as its own Telegram session slot (TDLib). It transfers directly with Telegram without using Worker slots.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!authError.isNullOrBlank()) ErrorBanner(authError)
                Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) { Text("Connect Telegram") }
            }
            TgAuthState.INITIALIZING -> {
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = SaltSpacing.md), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp))
                    Spacer(Modifier.height(SaltSpacing.xs))
                    Text("Initializing MTProto session...", style = MaterialTheme.typography.bodySmall)
                }
            }
            TgAuthState.WAIT_PHONE -> {
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("Phone number (international)") },
                    placeholder = { Text("+2348012345678") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!authError.isNullOrBlank()) ErrorBanner(authError)
                Button(onClick = { onSubmitPhone(phone) }, enabled = phone.length >= 8, modifier = Modifier.fillMaxWidth()) {
                    Text("Send verification code")
                }
            }
            TgAuthState.WAIT_CODE -> {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text("Telegram login code") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!authError.isNullOrBlank()) ErrorBanner(authError)
                Button(onClick = { onSubmitCode(code) }, enabled = code.length >= 4, modifier = Modifier.fillMaxWidth()) {
                    Text("Verify code")
                }
            }
            TgAuthState.WAIT_PASSWORD -> {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("2FA cloud password") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!authError.isNullOrBlank()) ErrorBanner(authError)
                Button(onClick = { onSubmitPassword(password) }, enabled = password.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                    Text("Unlock account")
                }
            }
            TgAuthState.READY -> {
                Text("Telegram session connected.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Done") }
            }
        }
    }
}
