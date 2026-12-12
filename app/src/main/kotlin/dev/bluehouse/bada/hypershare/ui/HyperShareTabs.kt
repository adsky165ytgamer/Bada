package dev.bluehouse.bada.hypershare.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.ContactPhone
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.NearbyError
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.firebase.auth.FirebaseUser
import dev.bluehouse.bada.hypershare.auth.EdgeVerificationResult
import dev.bluehouse.bada.hypershare.data.db.SharePayloadType
import dev.bluehouse.bada.hypershare.data.db.ShareRecord
import dev.bluehouse.bada.hypershare.share.SelectedForkContact
import dev.bluehouse.bada.hypershare.transfer.TransferProgress

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SendTabContent(
    deviceName: String,
    edgeVerification: EdgeVerificationResult,
    onRenameDevice: (String) -> Unit,
    uploadProgress: TransferProgress,
    sendError: String?,
    isSendingTextOrLink: Boolean,
    activeShare: ShareRecord?,
    selectedContact: SelectedForkContact?,
    onSendTextOrLink: (SharePayloadType, String) -> Unit,
    onPickFile: () -> Unit,
    onPickMedia: () -> Unit,
    onCancelUpload: () -> Unit,
    onPickContact: () -> Unit,
    onClearContact: () -> Unit,
    onOpenNameCard: () -> Unit,
    onDismissActiveShare: () -> Unit,
    onOpenNearbySend: () -> Unit,
) {
    var payloadMode by rememberSaveable { mutableStateOf(SharePayloadType.FILE) }
    var textOrLinkInput by rememberSaveable { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        DeviceIdentityBanner(
            deviceName = deviceName,
            edgeResult = edgeVerification,
            onRenameDevice = onRenameDevice,
        )

        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SharePayloadType.entries.forEachIndexed { index, type ->
                SegmentedButton(
                    selected = payloadMode == type,
                    onClick = { payloadMode = type },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = SharePayloadType.entries.size),
                    modifier = Modifier.testTag("payload_mode_${type.name.lowercase()}"),
                ) {
                    Text(
                        when (type) {
                            SharePayloadType.TEXT -> "Text"
                            SharePayloadType.LINK -> "Link"
                            SharePayloadType.FILE -> "File"
                        },
                    )
                }
            }
        }

        if (payloadMode == SharePayloadType.FILE) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Chunked Cloud File Share",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = "Streams via ContentResolver in bounded 512 KB chunks (max 2 in flight) with per-chunk retry.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = onPickFile,
                        enabled = !uploadProgress.isActive,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth().height(54.dp).testTag("pick_file_button"),
                    ) {
                        Icon(Icons.Rounded.AttachFile, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Pick File to Share", style = MaterialTheme.typography.titleMedium)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FilledTonalButton(
                            onClick = onPickMedia,
                            enabled = !uploadProgress.isActive,
                            shape = CircleShape,
                            modifier = Modifier.weight(1f).height(48.dp).testTag("pick_media_button"),
                        ) {
                            Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Photo / Video", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onOpenNearbySend,
                            shape = CircleShape,
                            modifier = Modifier.weight(1f).height(48.dp).testTag("nearby_send_button"),
                        ) {
                            Icon(Icons.Rounded.WifiTethering, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Nearby Peer", maxLines = 1)
                        }
                    }
                }
            }
        } else {
            val isLink = payloadMode == SharePayloadType.LINK
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = if (isLink) "Share a Link" else "Share Text Snippet",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    OutlinedTextField(
                        value = textOrLinkInput,
                        onValueChange = { textOrLinkInput = it },
                        label = { Text(if (isLink) "Paste URL (https://...)" else "Enter note or snippet") },
                        minLines = if (isLink) 1 else 3,
                        maxLines = if (isLink) 2 else 6,
                        shape = RoundedCornerShape(20.dp),
                        leadingIcon = {
                            Icon(
                                imageVector = if (isLink) Icons.Rounded.Link else Icons.Rounded.Share,
                                contentDescription = null,
                            )
                        },
                        modifier = Modifier.fillMaxWidth().testTag("text_link_input"),
                    )
                    Button(
                        onClick = { onSendTextOrLink(payloadMode, textOrLinkInput) },
                        enabled = !isSendingTextOrLink,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth().height(54.dp).testTag("send_text_link_button"),
                    ) {
                        if (isSendingTextOrLink) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Text("Create Link & QR Code", style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }
        }

        sendError?.let { err ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
            ) {
                Text(
                    text = err,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(14.dp),
                )
            }
        }

        if (uploadProgress.isActive) {
            TransferProgressCard(
                title = "Uploading Chunks",
                progress = uploadProgress,
                onCancel = onCancelUpload,
            )
        }

        activeShare?.let { share ->
            ShareLinkQrCard(
                record = share,
                selectedContact = selectedContact,
                onPickContact = onPickContact,
                onClearContact = onClearContact,
                onOpenNameCard = onOpenNameCard,
                onDismiss = onDismissActiveShare,
            )
        }
    }
}

@Composable
fun ReceiveTabContent(
    input: String,
    onInputChange: (String) -> Unit,
    onVerify: () -> Unit,
    receiveState: ReceiveUiState,
    downloadProgress: TransferProgress,
    onDownloadFile: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Receive via Link or Code",
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = "HyperShare checks metadata, availability, and expiry first before streaming any chunks.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = onInputChange,
                    label = { Text("Share URL or code (hs_...)") },
                    singleLine = true,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth().testTag("receive_code_input"),
                )
                Button(
                    onClick = onVerify,
                    enabled = receiveState !is ReceiveUiState.CheckingMetadata,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth().height(54.dp).testTag("fetch_receive_button"),
                ) {
                    if (receiveState is ReceiveUiState.CheckingMetadata) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Text("Verify & Inspect Share", style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }

        if (downloadProgress.isActive) {
            TransferProgressCard(
                title = "Streaming Chunks to Downloads",
                progress = downloadProgress,
            )
        }

        when (receiveState) {
            ReceiveUiState.Idle -> Unit
            ReceiveUiState.CheckingMetadata -> Unit
            is ReceiveUiState.Unavailable -> {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.NearbyError,
                            contentDescription = "Share unavailable",
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Text(
                            text = receiveState.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }
            is ReceiveUiState.Ready ->
                VerifiedReceiveCard(
                    state = receiveState,
                    onDownloadFile = onDownloadFile,
                )
        }
    }
}

@Composable
fun ActivityContactsTabContent(
    user: FirebaseUser,
    deviceName: String,
    isRefreshingSession: Boolean,
    sharesState: UiState<List<ShareRecord>>,
    nameCardSummary: String?,
    onSwitchGoogleAccount: () -> Unit,
    onRefreshSession: () -> Unit,
    onSignOut: () -> Unit,
    onSelectShare: (ShareRecord) -> Unit,
    onExpireOrDelete: (ShareRecord) -> Unit,
    onPickContact: () -> Unit,
    onOpenNameCard: () -> Unit,
    onOpenNearbyQuickShare: () -> Unit,
) {
    val displayName =
        user.displayName?.takeIf { it.isNotBlank() }
            ?: user.email?.substringBefore("@")?.takeIf { it.isNotBlank() }
            ?: "Google Account"
    val email = user.email?.takeIf { it.isNotBlank() } ?: "UID ${user.uid.take(8)}…"

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth().testTag("google_account_section_card"),
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Surface(
                            modifier = Modifier.size(46.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = displayName.firstOrNull()?.uppercaseChar()?.toString() ?: "G",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = displayName,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "$email • $deviceName",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            onClick = onSwitchGoogleAccount,
                            shape = CircleShape,
                            modifier = Modifier.weight(1f).height(46.dp).testTag("account_card_switch_button"),
                        ) {
                            Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Switch", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onRefreshSession,
                            enabled = !isRefreshingSession,
                            shape = CircleShape,
                            modifier = Modifier.weight(1f).height(46.dp).testTag("account_card_refresh_button"),
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Sync", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onSignOut,
                            shape = CircleShape,
                            modifier = Modifier.weight(1f).height(46.dp).testTag("account_card_sign_out_button"),
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Out", maxLines = 1)
                        }
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Open-Source Fork Contacts & Nearby",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = nameCardSummary ?: "Set up your Name Card or pick a contact for quick link handoff.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FilledTonalButton(
                            onClick = onOpenNameCard,
                            shape = CircleShape,
                            modifier = Modifier.weight(1f).height(48.dp).testTag("open_name_card_button"),
                        ) {
                            Icon(Icons.Rounded.ContactPhone, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Name Card")
                        }
                        OutlinedButton(
                            onClick = onPickContact,
                            shape = CircleShape,
                            modifier = Modifier.weight(1f).height(48.dp).testTag("pick_contact_tab_button"),
                        ) {
                            Text("Contacts")
                        }
                    }
                    OutlinedButton(
                        onClick = onOpenNearbyQuickShare,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("open_nearby_settings_button"),
                    ) {
                        Icon(Icons.Rounded.WifiTethering, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Open Nearby Quick Share & Settings")
                    }
                }
            }
        }

        item {
            Text(
                text = "Your Cloud Shares",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        when (sharesState) {
            UiState.Loading -> {
                item {
                    CircularProgressIndicator(modifier = Modifier.padding(16.dp))
                }
            }
            is UiState.Error -> {
                item {
                    Text(
                        text = sharesState.message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            is UiState.Success -> {
                if (sharesState.data.isEmpty()) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(24.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        ) {
                            Text(
                                text = "No shares yet. Send text, a link, or a file to generate your first QR and share link.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(18.dp),
                            )
                        }
                    }
                } else {
                    items(sharesState.data, key = { it.shareId }) { share ->
                        Card(
                            onClick = { onSelectShare(share) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(22.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.QrCode2,
                                    contentDescription = "Open share QR",
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = share.fileName.ifBlank { share.payloadType },
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${share.status} • ${share.payloadType} • ${formatBytes(share.totalBytes)} • ${share.deviceName}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                IconButton(onClick = { onExpireOrDelete(share) }) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = "Expire or delete share",
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
