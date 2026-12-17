package ch.hslu.blebooking.mobile.ui.screens.forgotpassword

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.hslu.blebooking.mobile.R
import ch.hslu.blebooking.mobile.ui.components.AppTopBar
import ch.hslu.blebooking.mobile.ui.components.Message
import ch.hslu.blebooking.mobile.ui.components.MessageType

@Composable
fun ForgotPasswordScreen(
    onBack: () -> Unit,
    viewModel: ForgotPasswordViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var email by rememberSaveable { mutableStateOf("") }
    val focusManager = LocalFocusManager.current
    val sending = state == ForgotPasswordUiState.Sending
    val submit = {
        if (!sending && email.isNotBlank()) {
            focusManager.clearFocus()
            viewModel.requestReset(email)
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .safeDrawingPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp, vertical = 32.dp)
                .widthIn(max = 460.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            AppTopBar(title = stringResource(R.string.login_brand), onBack = onBack)
            if (state == ForgotPasswordUiState.Sent) {
                Message(
                    text = stringResource(R.string.forgot_password_check_email),
                    description = stringResource(R.string.forgot_password_confirmation),
                    type = MessageType.Success,
                )
                Button(onClick = onBack, modifier = Modifier.fillMaxWidth().height(60.dp)) {
                    Text(stringResource(R.string.forgot_password_back_to_sign_in))
                }
            } else {
                Text(
                    stringResource(R.string.login_forgot),
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    stringResource(R.string.forgot_password_description),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text(stringResource(R.string.login_email)) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !sending,
                    singleLine = true,
                    isError = (state as? ForgotPasswordUiState.Failed)?.message == R.string.forgot_password_invalid_email,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    shape = MaterialTheme.shapes.medium,
                )
                (state as? ForgotPasswordUiState.Failed)?.let { failure ->
                    Message(text = stringResource(failure.message), type = MessageType.Error)
                }
                Button(
                    onClick = submit,
                    enabled = !sending && email.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(60.dp),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    val label = if (sending) R.string.forgot_password_sending else R.string.forgot_password_send
                    Text(stringResource(label))
                }
            }
        }
    }
}
