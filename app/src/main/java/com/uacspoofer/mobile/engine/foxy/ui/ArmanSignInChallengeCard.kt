package com.uacspoofer.mobile.engine.foxy.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import com.uacspoofer.mobile.ui.i18n.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.uacspoofer.mobile.engine.foxy.arman.ArmanSignInMessages
import com.uacspoofer.mobile.engine.foxy.arman.ArmanSignInStep
import com.uacspoofer.mobile.engine.foxy.arman.ArmanSignInUiState

@Composable
fun ArmanSignInChallengeCard(
    state: ArmanSignInUiState,
    onSubmitCode: (String) -> Unit,
    onConfirmEmailLink: () -> Unit,
    onCancel: () -> Unit,
    onRetryStart: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    CompositionLocalProvider(LocalLayoutDirection provides com.uacspoofer.mobile.ui.i18n.I18n.dir) {
        Card(
            modifier = modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            ),
            shape = RoundedCornerShape(12.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            ) {
                when (state) {
                    is ArmanSignInUiState.Idle -> Unit
                    is ArmanSignInUiState.Working -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                            Text(
                                text = state.message.ifBlank { ArmanSignInMessages.instructionFor(ArmanSignInStep.WORKING) },
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = onCancel) {
                                Text("انصراف")
                            }
                        }
                    }
                    is ArmanSignInUiState.AwaitingInput -> {
                        var inputValue by remember(state.signInId, state.step, state.captchaDataUrl) {
                            mutableStateOf("")
                        }

                        Text(
                            text = challengeTitle(state.step),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = state.message.ifBlank { ArmanSignInMessages.instructionFor(state.step) },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        if (state.error.isNotBlank()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.errorContainer)
                                    .padding(10.dp),
                            ) {
                                Text(
                                    text = state.error,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                            }
                        }

                        if (state.step == ArmanSignInStep.NEED_CAPTCHA) {
                            Spacer(modifier = Modifier.height(12.dp))
                            val imageBitmap = remember(state.captchaDataUrl) {
                                state.captchaImageBytes?.let { bytes ->
                                    runCatching {
                                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                                    }.getOrNull()
                                }
                            }
                            if (imageBitmap != null) {
                                Image(
                                    bitmap = imageBitmap,
                                    contentDescription = "تصویر امنیتی",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(96.dp)
                                        .clip(RoundedCornerShape(8.dp)),
                                )
                            } else {
                                Text(
                                    text = "تصویر امنیتی قابل نمایش نیست.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        if (state.step == ArmanSignInStep.NEED_EMAIL_LINK) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text(
                                    text = "در انتظار تایید لینک از ایمیل...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            ) {
                                OutlinedButton(onClick = onCancel) {
                                    Text("انصراف")
                                }
                                Button(onClick = onConfirmEmailLink) {
                                    Text("تایید کردم")
                                }
                            }
                        } else {
                            val keyboardType = when (state.step) {
                                ArmanSignInStep.NEED_EMAIL_CODE,
                                ArmanSignInStep.NEED_TOTP -> KeyboardType.Number
                                else -> KeyboardType.Text
                            }
                            OutlinedTextField(
                                value = inputValue,
                                onValueChange = { inputValue = it },
                                singleLine = true,
                                label = { Text(challengeInputLabel(state.step)) },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = keyboardType,
                                    imeAction = ImeAction.Done,
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = { onSubmitCode(inputValue) },
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            ) {
                                OutlinedButton(onClick = onCancel) {
                                    Text("انصراف")
                                }
                                Button(onClick = { onSubmitCode(inputValue) }) {
                                    Text("ارسال")
                                }
                            }
                        }
                    }
                    is ArmanSignInUiState.Done -> {
                        Text(
                            text = ArmanSignInMessages.instructionFor(ArmanSignInStep.DONE),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    is ArmanSignInUiState.Failed -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.errorContainer)
                                .padding(10.dp),
                        ) {
                            Text(
                                text = state.error.ifBlank { ArmanSignInMessages.instructionFor(ArmanSignInStep.FAILED) },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                        if (onRetryStart != null) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                Button(onClick = onRetryStart) {
                                    Text("تلاش دوباره")
                                }
                            }
                        }
                    }
                    is ArmanSignInUiState.Cancelled -> {
                        Text(
                            text = ArmanSignInMessages.instructionFor(ArmanSignInStep.CANCELLED),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

private fun challengeTitle(step: ArmanSignInStep): String = when (step) {
    ArmanSignInStep.NEED_EMAIL_CODE -> "کد تایید ایمیل"
    ArmanSignInStep.NEED_TOTP -> "کد دو مرحله‌ای"
    ArmanSignInStep.NEED_UNBLOCK_CODE -> "کد رفع مسدودیت"
    ArmanSignInStep.NEED_CAPTCHA -> "تایید امنیتی (CAPTCHA)"
    ArmanSignInStep.NEED_EMAIL_LINK -> "تایید با لینک ایمیل"
    else -> "احراز هویت"
}

private fun challengeInputLabel(step: ArmanSignInStep): String = when (step) {
    ArmanSignInStep.NEED_EMAIL_CODE -> "کد ایمیل"
    ArmanSignInStep.NEED_TOTP -> "کد ۶ رقمی"
    ArmanSignInStep.NEED_UNBLOCK_CODE -> "کد رفع مسدودیت"
    ArmanSignInStep.NEED_CAPTCHA -> "متن تصویر"
    else -> "کد"
}
