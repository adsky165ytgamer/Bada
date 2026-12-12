package dev.bluehouse.bada.hypershare.auth

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager

@Composable
fun AuthScreen(
    deviceName: String,
    onAuthSuccess: () -> Unit,
    onOpenNearbyQuickShare: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var activeMethod by remember { mutableStateOf<GoogleSignInMethod?>(null) }
    var isAttemptingAutoSignIn by remember { mutableStateOf(true) }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var isErrorFeedback by remember { mutableStateOf(false) }

    val primaryGlow = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    val tertiaryGlow = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.38f)

    LaunchedEffect(Unit) {
        AuthSessionManager.attemptAutoSignIn(
            context = context,
            credentialManager = credentialManager,
            onAuthSuccess = {
                isAttemptingAutoSignIn = false
                onAuthSuccess()
            },
            onUnauthenticated = {
                isAttemptingAutoSignIn = false
            },
            scope = scope,
        )
    }

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface)
                .drawBehind {
                    drawCircle(
                        brush =
                            Brush.radialGradient(
                                colors = listOf(primaryGlow, primaryGlow.copy(alpha = 0f)),
                                center = Offset(size.width * 0.15f, size.height * 0.12f),
                                radius = size.maxDimension * 0.55f,
                            ),
                    )
                    drawCircle(
                        brush =
                            Brush.radialGradient(
                                colors = listOf(tertiaryGlow, tertiaryGlow.copy(alpha = 0f)),
                                center = Offset(size.width * 0.88f, size.height * 0.78f),
                                radius = size.maxDimension * 0.50f,
                            ),
                    )
                }.windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 20.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier =
                Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Expressive asymmetric hero header
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(32.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                tonalElevation = 2.dp,
            ) {
                Row(
                    modifier = Modifier.padding(22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Surface(
                        modifier = Modifier.size(68.dp),
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.primary,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = "HyperShare emblem",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(36.dp),
                            )
                        }
                    }
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = "HyperShare",
                            style = MaterialTheme.typography.displaySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Text(
                            text = "Fast, bounded cloud sharing for text, links, and chunked files.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                        )
                    }
                }
            }

            // Expressive capability card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                colors =
                    CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    AuthFeatureRow(
                        icon = Icons.Rounded.Devices,
                        title = "Cached device identity",
                        subtitle = "Source device: $deviceName",
                    )
                    AuthFeatureRow(
                        icon = Icons.Rounded.CloudDone,
                        title = "Bounded ContentResolver streaming",
                        subtitle = "512 KB chunk windows keep RAM & buffers lean",
                    )
                    AuthFeatureRow(
                        icon = Icons.Rounded.QrCode2,
                        title = "Share URL, QR & Fork contacts",
                        subtitle = "One-tap copy, QR scan, and Name Card handoff",
                    )
                    AuthFeatureRow(
                        icon = Icons.Rounded.Security,
                        title = "Firebase Auth + Firestore scoped shares",
                        subtitle = "Strict owner permissions and auto-expiry",
                    )
                }
            }

            AnimatedVisibility(
                visible = feedbackMessage != null,
                enter = fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                feedbackMessage?.let { msg ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors =
                            CardDefaults.cardColors(
                                containerColor =
                                    if (isErrorFeedback) {
                                        MaterialTheme.colorScheme.errorContainer
                                    } else {
                                        MaterialTheme.colorScheme.tertiaryContainer
                                    },
                            ),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Info,
                                contentDescription = "Sign-in status",
                                tint =
                                    if (isErrorFeedback) {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    } else {
                                        MaterialTheme.colorScheme.onTertiaryContainer
                                    },
                            )
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodyMedium,
                                color =
                                    if (isErrorFeedback) {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    } else {
                                        MaterialTheme.colorScheme.onTertiaryContainer
                                    },
                            )
                        }
                    }
                }
            }

            // Expressive Google Sign-In options card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                colors =
                    CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Google Account Sign-In",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Use Google Web OAuth for reliable account selection across emulators and devices, or pick a Credential Manager flow.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    val isBusy = activeMethod != null || isAttemptingAutoSignIn

                    // New Primary Method: Firebase Federated Google OAuth (OAuthProvider)
                    Button(
                        onClick = {
                            feedbackMessage = null
                            isErrorFeedback = false
                            activeMethod = GoogleSignInMethod.FIREBASE_OAUTH
                            AuthSessionManager.signInWithGoogleOAuth(
                                context = context,
                                forceAccountChooser = true,
                                onAuthSuccess = {
                                    activeMethod = null
                                    onAuthSuccess()
                                },
                                onAuthError = { msg ->
                                    activeMethod = null
                                    isErrorFeedback = true
                                    feedbackMessage = msg
                                },
                                scope = scope,
                            )
                        },
                        enabled = !isBusy,
                        shape = CircleShape,
                        contentPadding = ButtonDefaults.ContentPadding,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .testTag("google_oauth_sign_in_button"),
                    ) {
                        if (isAttemptingAutoSignIn || activeMethod == GoogleSignInMethod.FIREBASE_OAUTH) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.5.dp,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text =
                                    if (isAttemptingAutoSignIn) {
                                        "Checking session…"
                                    } else {
                                        "Opening Google OAuth…"
                                    },
                                style = MaterialTheme.typography.titleMedium,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.OpenInBrowser,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "Continue with Google OAuth",
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // Required Credential Manager GetSignInWithGoogleOption button
                        FilledTonalButton(
                            onClick = {
                                feedbackMessage = null
                                isErrorFeedback = false
                                activeMethod = GoogleSignInMethod.CREDENTIAL_SIGN_IN_BUTTON
                                AuthSessionManager.onGoogleSignInClicked(
                                    context = context,
                                    credentialManager = credentialManager,
                                    onAuthSuccess = {
                                        activeMethod = null
                                        onAuthSuccess()
                                    },
                                    onAuthError = { msg ->
                                        activeMethod = null
                                        isErrorFeedback = true
                                        feedbackMessage = msg
                                    },
                                    scope = scope,
                                    onAuthCancelled = { diagnostic ->
                                        activeMethod = null
                                        isErrorFeedback = false
                                        feedbackMessage = diagnostic
                                    },
                                )
                            },
                            enabled = !isBusy,
                            shape = CircleShape,
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .height(50.dp)
                                    .testTag("google_sign_in_button"),
                        ) {
                            if (activeMethod == GoogleSignInMethod.CREDENTIAL_SIGN_IN_BUTTON) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Text(
                                    text = "Sign in with Google",
                                    maxLines = 1,
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }

                        // Credential Manager One-Tap Account Sheet (GetGoogleIdOption)
                        OutlinedButton(
                            onClick = {
                                feedbackMessage = null
                                isErrorFeedback = false
                                activeMethod = GoogleSignInMethod.CREDENTIAL_ONE_TAP
                                AuthSessionManager.signInWithGoogleOneTapSheet(
                                    context = context,
                                    credentialManager = credentialManager,
                                    onAuthSuccess = {
                                        activeMethod = null
                                        onAuthSuccess()
                                    },
                                    onAuthError = { msg ->
                                        activeMethod = null
                                        isErrorFeedback = true
                                        feedbackMessage = msg
                                    },
                                    scope = scope,
                                    onAuthCancelled = { diagnostic ->
                                        activeMethod = null
                                        isErrorFeedback = false
                                        feedbackMessage = diagnostic
                                    },
                                )
                            },
                            enabled = !isBusy,
                            shape = CircleShape,
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .height(50.dp)
                                    .testTag("google_one_tap_button"),
                        ) {
                            if (activeMethod == GoogleSignInMethod.CREDENTIAL_ONE_TAP) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.AccountCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "One-Tap Sheet",
                                    maxLines = 1,
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = onOpenNearbyQuickShare,
                shape = CircleShape,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("open_nearby_quick_share_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.WifiTethering,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text("Open offline Nearby Quick Share & Name Card")
            }
        }
    }
}

@Composable
private fun AuthFeatureRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Surface(
            modifier = Modifier.size(44.dp),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Column {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
