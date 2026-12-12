package dev.bluehouse.bada.hypershare.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.ContactPhone
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.NearbyError
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Share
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
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import dev.bluehouse.bada.R
import dev.bluehouse.bada.hypershare.auth.AuthScreen
import dev.bluehouse.bada.hypershare.auth.AuthSessionManager
import dev.bluehouse.bada.hypershare.auth.CloudflareEdgeVerifier
import dev.bluehouse.bada.hypershare.auth.DeviceIdentityProvider
import dev.bluehouse.bada.hypershare.data.db.ShareMetadataRepository
import dev.bluehouse.bada.hypershare.data.db.SharePayloadType
import dev.bluehouse.bada.hypershare.data.db.ShareRecord
import dev.bluehouse.bada.hypershare.share.OptionalContactPicker
import dev.bluehouse.bada.hypershare.transfer.ChunkDownloadManager
import dev.bluehouse.bada.hypershare.transfer.ChunkStorageFactory
import dev.bluehouse.bada.hypershare.transfer.ChunkedTransferEngine
import dev.bluehouse.bada.send.SendActivityInApp

enum class HyperShareTab(val label: String) {
    SEND("Send"),
    RECEIVE("Receive"),
    ACTIVITY("Activity & Contacts"),
}

@Composable
fun HyperShareRoot(
    initialReceiveLinkOrCode: String?,
    onConsumedInitialReceive: () -> Unit,
    onOpenNearbyQuickShare: () -> Unit,
) {
    val context = LocalContext.current
    val identityProvider = remember(context) { DeviceIdentityProvider(context) }
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val listener =
            FirebaseAuth.AuthStateListener { auth ->
                currentUser = auth.currentUser
            }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    HyperShareTheme {
        val user = currentUser
        if (user == null) {
            AuthScreen(
                deviceName = remember { identityProvider.getDeviceName() },
                onAuthSuccess = { currentUser = Firebase.auth.currentUser },
                onOpenNearbyQuickShare = onOpenNearbyQuickShare,
            )
        } else {
            val uid = user.uid
            key(uid) {
                val vm: HyperShareViewModel =
                    viewModel(
                        key = uid,
                        factory =
                            viewModelFactory {
                                initializer {
                                    val app =
                                        checkNotNull(this[APPLICATION_KEY]) as Application
                                    val dbId = app.getString(R.string.firestore_database_id)
                                    val db = FirebaseFirestore.getInstance(dbId)
                                    val repo = ShareMetadataRepository(db)
                                    val identity = DeviceIdentityProvider(app)
                                    val verifier = CloudflareEdgeVerifier()
                                    val storage = ChunkStorageFactory.create(app)
                                    val engine = ChunkedTransferEngine(app, repo, storage)
                                    val downloader = ChunkDownloadManager(app, repo, storage)
                                    HyperShareViewModel(
                                        currentUserId = uid,
                                        appContext = app,
                                        repository = repo,
                                        deviceIdentityProvider = identity,
                                        edgeVerifier = verifier,
                                        transferEngine = engine,
                                        downloadManager = downloader,
                                    )
                                }
                            },
                    )
                HyperShareMainScreen(
                    viewModel = vm,
                    initialReceiveLinkOrCode = initialReceiveLinkOrCode,
                    onConsumedInitialReceive = onConsumedInitialReceive,
                    onOpenNearbyQuickShare = onOpenNearbyQuickShare,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HyperShareMainScreen(
    viewModel: HyperShareViewModel,
    initialReceiveLinkOrCode: String?,
    onConsumedInitialReceive: () -> Unit,
    onOpenNearbyQuickShare: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var selectedTab by rememberSaveable { mutableStateOf(HyperShareTab.SEND) }
    var receiveInput by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(initialReceiveLinkOrCode) {
        val incoming = initialReceiveLinkOrCode?.trim()
        if (!incoming.isNullOrBlank()) {
            receiveInput = incoming
            selectedTab = HyperShareTab.RECEIVE
            viewModel.lookupShareForReceive(incoming)
            onConsumedInitialReceive()
        }
    }

    val deviceName by viewModel.deviceName.collectAsStateWithLifecycle()
    val edgeVerification by viewModel.edgeVerification.collectAsStateWithLifecycle()
    val activeShare by viewModel.activeShare.collectAsStateWithLifecycle()
    val sendError by viewModel.sendError.collectAsStateWithLifecycle()
    val isSendingTextOrLink by viewModel.isSendingTextOrLink.collectAsStateWithLifecycle()
    val selectedContact by viewModel.selectedContact.collectAsStateWithLifecycle()
    val nameCardSummary by viewModel.nameCardSummary.collectAsStateWithLifecycle()
    val uploadProgress by viewModel.uploadProgress.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val receiveState by viewModel.receiveState.collectAsStateWithLifecycle()
    val sharesState by viewModel.mySharesState.collectAsStateWithLifecycle()

    val pickContactLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { uri: Uri? ->
            if (uri != null) viewModel.selectContactFromUri(uri)
        }
    val pickFileLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) viewModel.sendFileUri(uri)
        }
    val pickMediaLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
            if (uri != null) viewModel.sendFileUri(uri)
        }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 700.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("HyperShare", fontWeight = FontWeight.Bold)
                            Text(
                                text = deviceName,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = onOpenNearbyQuickShare,
                            modifier = Modifier.testTag("toolbar_nearby_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WifiTethering,
                                contentDescription = "Open Nearby Quick Share",
                            )
                        }
                        IconButton(
                            onClick = {
                                AuthSessionManager.signOut(
                                    credentialManager = credentialManager,
                                    scope = scope,
                                    onBeforeAuthSignOut = { viewModel.prepareSignOutCleanup() },
                                )
                            },
                            modifier = Modifier.testTag("sign_out_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Logout,
                                contentDescription = "Sign out",
                            )
                        }
                    },
                )
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar {
                        HyperShareTab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = selectedTab == tab,
                                onClick = { selectedTab = tab },
                                icon = { TabIcon(tab) },
                                label = { Text(tab.label) },
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                if (useRail) {
                    NavigationRail {
                        HyperShareTab.entries.forEach { tab ->
                            NavigationRailItem(
                                selected = selectedTab == tab,
                                onClick = { selectedTab = tab },
                                icon = { TabIcon(tab) },
                                label = { Text(tab.label) },
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.weight(1f).fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Column(
                        modifier = Modifier.widthIn(max = 680.dp).fillMaxSize().padding(horizontal = 16.dp),
                    ) {
                        when (selectedTab) {
                            HyperShareTab.SEND ->
                                SendTabContent(
                                    deviceName = deviceName,
                                    edgeVerification = edgeVerification,
                                    onRenameDevice = viewModel::updateDeviceName,
                                    uploadProgress = uploadProgress,
                                    sendError = sendError,
                                    isSendingTextOrLink = isSendingTextOrLink,
                                    activeShare = activeShare,
                                    selectedContact = selectedContact,
                                    onSendTextOrLink = viewModel::sendTextOrLink,
                                    onPickFile = { pickFileLauncher.launch(arrayOf("*/*")) },
                                    onPickMedia = {
                                        pickMediaLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo),
                                        )
                                    },
                                    onCancelUpload = viewModel::cancelActiveUpload,
                                    onPickContact = { pickContactLauncher.launch(null) },
                                    onClearContact = viewModel::clearSelectedContact,
                                    onOpenNameCard = {
                                        OptionalContactPicker.openNameCardSetup(context)
                                        viewModel.refreshNameCardSummary()
                                    },
                                    onDismissActiveShare = viewModel::clearActiveShare,
                                    onOpenNearbySend = {
                                        context.startActivity(Intent(context, SendActivityInApp::class.java))
                                    },
                                )

                            HyperShareTab.RECEIVE ->
                                ReceiveTabContent(
                                    input = receiveInput,
                                    onInputChange = { receiveInput = it },
                                    onVerify = { viewModel.lookupShareForReceive(receiveInput) },
                                    receiveState = receiveState,
                                    downloadProgress = downloadProgress,
                                    onDownloadFile = viewModel::downloadVerifiedFile,
                                )

                            HyperShareTab.ACTIVITY ->
                                ActivityContactsTabContent(
                                    sharesState = sharesState,
                                    nameCardSummary = nameCardSummary,
                                    onSelectShare = { share ->
                                        viewModel.selectActiveShare(share)
                                        selectedTab = HyperShareTab.SEND
                                    },
                                    onExpireOrDelete = viewModel::expireOrDeleteShare,
                                    onPickContact = { pickContactLauncher.launch(null) },
                                    onOpenNameCard = {
                                        OptionalContactPicker.openNameCardSetup(context)
                                        viewModel.refreshNameCardSummary()
                                    },
                                    onOpenNearbyQuickShare = onOpenNearbyQuickShare,
                                )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TabIcon(tab: HyperShareTab) {
    val icon =
        when (tab) {
            HyperShareTab.SEND -> Icons.AutoMirrored.Rounded.Send
            HyperShareTab.RECEIVE -> Icons.Rounded.Download
            HyperShareTab.ACTIVITY -> Icons.Rounded.History
        }
    Icon(imageVector = icon, contentDescription = tab.label)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SendTabContent(
    deviceName: String,
    edgeVerification: dev.bluehouse.bada.hypershare.auth.EdgeVerificationResult,
    onRenameDevice: (String) -> Unit,
    uploadProgress: dev.bluehouse.bada.hypershare.transfer.TransferProgress,
    sendError: String?,
    isSendingTextOrLink: Boolean,
    activeShare: ShareRecord?,
    selectedContact: dev.bluehouse.bada.hypershare.share.SelectedForkContact?,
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
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Chunked Cloud File Share",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Streams via ContentResolver in bounded 512 KB chunks (max 2 in flight) with per-chunk retry.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = onPickFile,
                        enabled = !uploadProgress.isActive,
                        modifier = Modifier.fillMaxWidth().height(52.dp).testTag("pick_file_button"),
                    ) {
                        Icon(Icons.Rounded.AttachFile, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Pick File to Share")
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FilledTonalButton(
                            onClick = onPickMedia,
                            enabled = !uploadProgress.isActive,
                            modifier = Modifier.weight(1f).testTag("pick_media_button"),
                        ) {
                            Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Photo / Video")
                        }
                        OutlinedButton(
                            onClick = onOpenNearbySend,
                            modifier = Modifier.weight(1f).testTag("nearby_send_button"),
                        ) {
                            Icon(Icons.Rounded.WifiTethering, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Nearby Peer")
                        }
                    }
                }
            }
        } else {
            val isLink = payloadMode == SharePayloadType.LINK
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = if (isLink) "Share a Link" else "Share Text Snippet",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    OutlinedTextField(
                        value = textOrLinkInput,
                        onValueChange = { textOrLinkInput = it },
                        label = { Text(if (isLink) "Paste URL (https://...)" else "Enter note or snippet") },
                        minLines = if (isLink) 1 else 3,
                        maxLines = if (isLink) 2 else 6,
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
                        modifier = Modifier.fillMaxWidth().height(52.dp).testTag("send_text_link_button"),
                    ) {
                        if (isSendingTextOrLink) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Text("Create Link & QR Code")
                        }
                    }
                }
            }
        }

        sendError?.let { err ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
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
private fun ReceiveTabContent(
    input: String,
    onInputChange: (String) -> Unit,
    onVerify: () -> Unit,
    receiveState: ReceiveUiState,
    downloadProgress: dev.bluehouse.bada.hypershare.transfer.TransferProgress,
    onDownloadFile: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Receive via Link or Code",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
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
                    modifier = Modifier.fillMaxWidth().testTag("receive_code_input"),
                )
                Button(
                    onClick = onVerify,
                    enabled = receiveState !is ReceiveUiState.CheckingMetadata,
                    modifier = Modifier.fillMaxWidth().height(52.dp).testTag("fetch_receive_button"),
                ) {
                    if (receiveState is ReceiveUiState.CheckingMetadata) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Text("Verify & Inspect Share")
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
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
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
private fun ActivityContactsTabContent(
    sharesState: UiState<List<ShareRecord>>,
    nameCardSummary: String?,
    onSelectShare: (ShareRecord) -> Unit,
    onExpireOrDelete: (ShareRecord) -> Unit,
    onPickContact: () -> Unit,
    onOpenNameCard: () -> Unit,
    onOpenNearbyQuickShare: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Open-Source Fork Contacts & Nearby",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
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
                            modifier = Modifier.weight(1f).testTag("open_name_card_button"),
                        ) {
                            Icon(Icons.Rounded.ContactPhone, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Name Card")
                        }
                        OutlinedButton(
                            onClick = onPickContact,
                            modifier = Modifier.weight(1f).testTag("pick_contact_tab_button"),
                        ) {
                            Text("Contacts")
                        }
                    }
                    OutlinedButton(
                        onClick = onOpenNearbyQuickShare,
                        modifier = Modifier.fillMaxWidth().testTag("open_nearby_settings_button"),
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
                fontWeight = FontWeight.Bold,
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
                        Text(
                            text = "No shares yet. Send text, a link, or a file to generate your first QR and share link.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    items(sharesState.data, key = { it.shareId }) { share ->
                        Card(
                            onClick = { onSelectShare(share) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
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
                                        fontWeight = FontWeight.SemiBold,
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
