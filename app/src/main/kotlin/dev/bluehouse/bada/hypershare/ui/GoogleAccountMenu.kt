package dev.bluehouse.bada.hypershare.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.ManageAccounts
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.firebase.auth.FirebaseUser
import dev.bluehouse.bada.R
import dev.bluehouse.bada.hypershare.auth.AuthSessionManager
import dev.bluehouse.bada.hypershare.auth.EdgeVerificationResult

@Composable
fun GoogleAccountTopBarButton(
    user: FirebaseUser,
    deviceName: String,
    edgeVerification: EdgeVerificationResult,
    isRefreshingSession: Boolean,
    onSwitchGoogleAccount: () -> Unit,
    onRefreshSession: () -> Unit,
    onRenameDevice: (String) -> Unit,
    onSignOut: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var sheetOpen by remember { mutableStateOf(false) }
    var renameDialogOpen by remember { mutableStateOf(false) }

    val displayName =
        user.displayName?.takeIf { it.isNotBlank() }
            ?: user.email?.substringBefore("@")?.takeIf { it.isNotBlank() }
            ?: "Google Account"
    val email = user.email?.takeIf { it.isNotBlank() } ?: "UID ${user.uid.take(8)}…"
    val initials =
        displayName
            .split(" ")
            .filter { it.isNotBlank() }
            .take(2)
            .joinToString("") { it.first().uppercaseChar().toString() }
            .ifBlank { "G" }

    Box {
        Surface(
            onClick = { menuExpanded = true },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            tonalElevation = 2.dp,
            modifier =
                Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("google_account_menu_button"),
        ) {
            Row(
                modifier = Modifier.padding(start = 6.dp, end = 10.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    modifier = Modifier.size(30.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = initials,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Rounded.ExpandMore,
                    contentDescription = "Open Google account menu",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = email,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            DropdownMenuItem(
                text = { Text("Account & Firebase status") },
                leadingIcon = { Icon(Icons.Rounded.ManageAccounts, contentDescription = null) },
                onClick = {
                    menuExpanded = false
                    sheetOpen = true
                },
                modifier = Modifier.testTag("menu_manage_google_account"),
            )
            DropdownMenuItem(
                text = { Text("Switch Google account") },
                leadingIcon = { Icon(Icons.Rounded.SwapHoriz, contentDescription = null) },
                onClick = {
                    menuExpanded = false
                    onSwitchGoogleAccount()
                },
                modifier = Modifier.testTag("menu_switch_google_account"),
            )
            DropdownMenuItem(
                text = { Text("Refresh auth & edge session") },
                leadingIcon = { Icon(Icons.Rounded.Refresh, contentDescription = null) },
                onClick = {
                    menuExpanded = false
                    onRefreshSession()
                },
                modifier = Modifier.testTag("menu_refresh_session"),
            )
            DropdownMenuItem(
                text = { Text("Edit device identity") },
                leadingIcon = { Icon(Icons.Rounded.Devices, contentDescription = null) },
                onClick = {
                    menuExpanded = false
                    renameDialogOpen = true
                },
                modifier = Modifier.testTag("menu_edit_device"),
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            DropdownMenuItem(
                text = {
                    Text(
                        text = "Sign out",
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                leadingIcon = {
                    Icon(
                        Icons.AutoMirrored.Rounded.Logout,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                },
                onClick = {
                    menuExpanded = false
                    onSignOut()
                },
                modifier = Modifier.testTag("sign_out_button"),
            )
        }
    }

    if (sheetOpen) {
        GoogleAccountManagementSheet(
            user = user,
            displayName = displayName,
            email = email,
            initials = initials,
            deviceName = deviceName,
            edgeVerification = edgeVerification,
            isRefreshingSession = isRefreshingSession,
            onDismiss = { sheetOpen = false },
            onSwitchGoogleAccount = {
                sheetOpen = false
                onSwitchGoogleAccount()
            },
            onRefreshSession = onRefreshSession,
            onEditDeviceName = {
                sheetOpen = false
                renameDialogOpen = true
            },
            onSignOut = {
                sheetOpen = false
                onSignOut()
            },
        )
    }

    if (renameDialogOpen) {
        RenameDeviceDialog(
            currentName = deviceName,
            onDismiss = { renameDialogOpen = false },
            onConfirm = { updated ->
                onRenameDevice(updated)
                renameDialogOpen = false
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoogleAccountManagementSheet(
    user: FirebaseUser,
    displayName: String,
    email: String,
    initials: String,
    deviceName: String,
    edgeVerification: EdgeVerificationResult,
    isRefreshingSession: Boolean,
    onDismiss: () -> Unit,
    onSwitchGoogleAccount: () -> Unit,
    onRefreshSession: () -> Unit,
    onEditDeviceName: () -> Unit,
    onSignOut: () -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val dbId = remember(context) { context.getString(R.string.firestore_database_id) }
    val projectId = remember(context) { context.getString(R.string.project_id) }
    val signingInfo = remember(context) { AuthSessionManager.readAppSigningInfo(context) }
    val providers =
        remember(user) {
            user.providerData
                .map { it.providerId }
                .filter { it != "firebase" }
                .ifEmpty { listOf("google.com") }
                .joinToString(", ")
        }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Expressive Profile Header Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                colors =
                    CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                    ),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Surface(
                        modifier = Modifier.size(56.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = initials,
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = displayName,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (user.isEmailVerified) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = "Verified Google email",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                        Text(
                            text = email,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "Provider: $providers • UID ${user.uid.take(10)}…",
                            style =
                                MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                ),
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f),
                        )
                    }
                }
            }

            // Account & Firebase Connection Details Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors =
                    CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
            ) {
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    ListItem(
                        headlineContent = { Text(deviceName) },
                        supportingContent = { Text(edgeVerification.message) },
                        overlineContent = { Text("CACHED DEVICE & EDGE IDENTITY") },
                        leadingContent = {
                            Icon(
                                imageVector = Icons.Rounded.VerifiedUser,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                            )
                        },
                        trailingContent = {
                            IconButton(onClick = onEditDeviceName) {
                                Icon(Icons.Rounded.Edit, contentDescription = "Rename device")
                            }
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    ListItem(
                        headlineContent = { Text("Project $projectId") },
                        supportingContent = {
                            Text(
                                text = "Firestore DB: $dbId\nAPK SHA-1: ${signingInfo.sha1?.take(20) ?: "unknown"}…",
                                style =
                                    MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = JetBrainsMonoFontFamily,
                                    ),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        overlineContent = { Text("FIREBASE CONNECTION") },
                        leadingContent = {
                            Icon(
                                imageVector = Icons.Rounded.CloudDone,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                }
            }

            // Account Management Actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilledTonalButton(
                    onClick = onSwitchGoogleAccount,
                    shape = CircleShape,
                    modifier =
                        Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("sheet_switch_account_button"),
                ) {
                    Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Switch Account", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onRefreshSession,
                    enabled = !isRefreshingSession,
                    shape = CircleShape,
                    modifier =
                        Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("sheet_refresh_session_button"),
                ) {
                    if (isRefreshingSession) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Refresh Token", maxLines = 1)
                }
            }

            OutlinedButton(
                onClick = {
                    val launched =
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("https://myaccount.google.com")),
                            )
                        }.isSuccess
                    if (!launched) {
                        Toast.makeText(context, "No browser found to open Google Account", Toast.LENGTH_SHORT).show()
                    }
                },
                shape = CircleShape,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("manage_google_account_external_button"),
            ) {
                Icon(Icons.Rounded.AccountCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Manage your Google Account")
                Spacer(Modifier.width(6.dp))
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
            }

            Button(
                onClick = onSignOut,
                shape = CircleShape,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("sheet_sign_out_button"),
            ) {
                Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Sign out of HyperShare")
            }
        }
    }
}
