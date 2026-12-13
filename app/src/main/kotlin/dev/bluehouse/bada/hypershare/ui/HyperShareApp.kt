package dev.bluehouse.bada.hypershare.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import dev.bluehouse.bada.R
import dev.bluehouse.bada.hypershare.auth.AuthScreen
import dev.bluehouse.bada.hypershare.auth.AuthSessionManager
import dev.bluehouse.bada.hypershare.auth.CloudflareEdgeVerifier
import dev.bluehouse.bada.hypershare.auth.DeviceIdentityProvider
import dev.bluehouse.bada.hypershare.data.db.ShareMetadataRepository
import dev.bluehouse.bada.hypershare.share.OptionalContactPicker
import dev.bluehouse.bada.hypershare.transfer.ChunkDownloadManager
import dev.bluehouse.bada.hypershare.transfer.ChunkStorageFactory
import dev.bluehouse.bada.hypershare.transfer.ChunkedTransferEngine
import dev.bluehouse.bada.send.SendActivityInApp

enum class HyperShareTab(val label: String) {
    SEND("Send"),
    RECEIVE("Receive"),
    ACTIVITY("Activity & Account"),
}

@Composable
fun HyperShareRoot(
    initialReceiveLinkOrCode: String?,
    onConsumedInitialReceive: () -> Unit,
    onOpenNearbyQuickShare: () -> Unit,
) {
    val context = LocalContext.current
    val identityProvider = remember(context) { DeviceIdentityProvider(context) }
    val firebaseReady = remember(context) { AuthSessionManager.ensureFirebaseInitialized(context) }
    var currentUser by remember {
        mutableStateOf(if (firebaseReady) Firebase.auth.currentUser else null)
    }

    DisposableEffect(firebaseReady) {
        if (!firebaseReady) {
            return@DisposableEffect onDispose { }
        }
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
                                        (this[APPLICATION_KEY] as? Application)
                                            ?: (context.applicationContext as Application)
                                    val db = firestoreForAuthenticatedSession(app)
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
                    user = user,
                    viewModel = vm,
                    initialReceiveLinkOrCode = initialReceiveLinkOrCode,
                    onConsumedInitialReceive = onConsumedInitialReceive,
                    onOpenNearbyQuickShare = onOpenNearbyQuickShare,
                    onAccountUpdated = { currentUser = Firebase.auth.currentUser },
                )
            }
        }
    }
}

private fun firestoreForAuthenticatedSession(app: Application): FirebaseFirestore =
    FirebaseFirestore.getInstance(app.getString(R.string.firestore_database_id))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HyperShareMainScreen(
    user: FirebaseUser,
    viewModel: HyperShareViewModel,
    initialReceiveLinkOrCode: String?,
    onConsumedInitialReceive: () -> Unit,
    onOpenNearbyQuickShare: () -> Unit,
    onAccountUpdated: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val snackbarHostState = remember { SnackbarHostState() }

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
    val isRefreshingSession by viewModel.isRefreshingSession.collectAsStateWithLifecycle()
    val sessionFeedback by viewModel.sessionFeedback.collectAsStateWithLifecycle()
    val uploadProgress by viewModel.uploadProgress.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val receiveState by viewModel.receiveState.collectAsStateWithLifecycle()
    val sharesState by viewModel.mySharesState.collectAsStateWithLifecycle()

    LaunchedEffect(sessionFeedback) {
        val msg = sessionFeedback ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearSessionFeedback()
    }

    val switchAccountAction: () -> Unit = {
        AuthSessionManager.switchGoogleAccount(
            context = context,
            credentialManager = credentialManager,
            scope = scope,
            onSwitched = {
                onAccountUpdated()
                Toast.makeText(context, "Google account updated", Toast.LENGTH_SHORT).show()
            },
            onError = { err ->
                Toast.makeText(context, err, Toast.LENGTH_LONG).show()
            },
        )
    }

    val signOutAction: () -> Unit = {
        AuthSessionManager.signOut(
            credentialManager = credentialManager,
            scope = scope,
            onBeforeAuthSignOut = { viewModel.prepareSignOutCleanup() },
        )
    }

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
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                CenterAlignedTopAppBar(
                    navigationIcon = {
                        IconButton(
                            onClick = onOpenNearbyQuickShare,
                            modifier = Modifier.testTag("toolbar_nearby_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WifiTethering,
                                contentDescription = "Open Nearby Quick Share",
                            )
                        }
                    },
                    title = {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "HyperShare",
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Text(
                                text = deviceName,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        GoogleAccountTopBarButton(
                            user = user,
                            deviceName = deviceName,
                            edgeVerification = edgeVerification,
                            isRefreshingSession = isRefreshingSession,
                            onSwitchGoogleAccount = switchAccountAction,
                            onRefreshSession = viewModel::refreshAuthAndEdgeSession,
                            onRenameDevice = viewModel::updateDeviceName,
                            onSignOut = signOutAction,
                        )
                        Spacer(Modifier.width(8.dp))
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
                        AnimatedContent(
                            targetState = selectedTab,
                            transitionSpec = {
                                fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) togetherWith
                                    fadeOut(spring(stiffness = Spring.StiffnessMedium))
                            },
                            label = "hypershare_tab_transition",
                        ) { tab ->
                            when (tab) {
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
                                        user = user,
                                        deviceName = deviceName,
                                        isRefreshingSession = isRefreshingSession,
                                        sharesState = sharesState,
                                        nameCardSummary = nameCardSummary,
                                        onSwitchGoogleAccount = switchAccountAction,
                                        onRefreshSession = viewModel::refreshAuthAndEdgeSession,
                                        onSignOut = signOutAction,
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
