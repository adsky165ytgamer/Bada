package dev.bluehouse.bada.hypershare.ui

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import dev.bluehouse.bada.hypershare.auth.CloudflareEdgeVerifier
import dev.bluehouse.bada.hypershare.auth.DeviceIdentityProvider
import dev.bluehouse.bada.hypershare.auth.EdgeVerificationMode
import dev.bluehouse.bada.hypershare.auth.EdgeVerificationResult
import dev.bluehouse.bada.hypershare.data.db.ShareMetadataRepository
import dev.bluehouse.bada.hypershare.data.db.SharePayloadType
import dev.bluehouse.bada.hypershare.data.db.ShareRecord
import dev.bluehouse.bada.hypershare.data.db.ShareStatus
import dev.bluehouse.bada.hypershare.share.OptionalContactPicker
import dev.bluehouse.bada.hypershare.share.SelectedForkContact
import dev.bluehouse.bada.hypershare.share.ShareLinkGenerator
import dev.bluehouse.bada.hypershare.transfer.ChunkDownloadManager
import dev.bluehouse.bada.hypershare.transfer.ChunkedTransferEngine
import dev.bluehouse.bada.hypershare.transfer.ReceiveDownloadOutcome
import dev.bluehouse.bada.hypershare.transfer.ReceiveVerificationResult
import dev.bluehouse.bada.hypershare.transfer.TransferProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Date

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>

    data class Success<T>(val data: T) : UiState<T>

    data class Error(val message: String) : UiState<Nothing>
}

sealed interface ReceiveUiState {
    data object Idle : ReceiveUiState

    data object CheckingMetadata : ReceiveUiState

    data class Unavailable(val message: String) : ReceiveUiState

    data class Ready(
        val record: ShareRecord,
        val downloadOutcome: ReceiveDownloadOutcome? = null,
        val downloadError: String? = null,
    ) : ReceiveUiState
}

class HyperShareViewModel(
    private val currentUserId: String,
    private val appContext: Context,
    private val repository: ShareMetadataRepository,
    private val deviceIdentityProvider: DeviceIdentityProvider,
    private val edgeVerifier: CloudflareEdgeVerifier,
    private val transferEngine: ChunkedTransferEngine,
    private val downloadManager: ChunkDownloadManager,
) : ViewModel() {
    private val _deviceName = MutableStateFlow(deviceIdentityProvider.getDeviceName())
    val deviceName: StateFlow<String> = _deviceName.asStateFlow()

    private val _edgeVerification =
        MutableStateFlow(
            EdgeVerificationResult(
                verified = false,
                mode = EdgeVerificationMode.LOCAL_FALLBACK,
                sessionHint = "",
                message = "Verifying session…",
            ),
        )
    val edgeVerification: StateFlow<EdgeVerificationResult> = _edgeVerification.asStateFlow()

    private val _activeShare = MutableStateFlow<ShareRecord?>(null)
    val activeShare: StateFlow<ShareRecord?> = _activeShare.asStateFlow()

    private val _sendError = MutableStateFlow<String?>(null)
    val sendError: StateFlow<String?> = _sendError.asStateFlow()

    private val _isSendingTextOrLink = MutableStateFlow(false)
    val isSendingTextOrLink: StateFlow<Boolean> = _isSendingTextOrLink.asStateFlow()

    private val _selectedContact = MutableStateFlow<SelectedForkContact?>(null)
    val selectedContact: StateFlow<SelectedForkContact?> = _selectedContact.asStateFlow()

    private val _nameCardSummary = MutableStateFlow(OptionalContactPicker.loadMyNameCardSummary(appContext))
    val nameCardSummary: StateFlow<String?> = _nameCardSummary.asStateFlow()

    private val _isRefreshingSession = MutableStateFlow(false)
    val isRefreshingSession: StateFlow<Boolean> = _isRefreshingSession.asStateFlow()

    private val _sessionFeedback = MutableStateFlow<String?>(null)
    val sessionFeedback: StateFlow<String?> = _sessionFeedback.asStateFlow()

    private val _receiveState = MutableStateFlow<ReceiveUiState>(ReceiveUiState.Idle)
    val receiveState: StateFlow<ReceiveUiState> = _receiveState.asStateFlow()

    val uploadProgress: StateFlow<TransferProgress> = transferEngine.uploadProgress
    val downloadProgress: StateFlow<TransferProgress> = downloadManager.downloadProgress

    private var activeTransferJob: Job? = null

    val mySharesState: StateFlow<UiState<List<ShareRecord>>> =
        repository
            .observeMyShares(currentUserId)
            .map<List<ShareRecord>, UiState<List<ShareRecord>>> { shares ->
                UiState.Success(shares)
            }.catch { error ->
                val firestoreError =
                    generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing shares", rootError)
                emit(UiState.Error(rootError.localizedMessage ?: "Unable to load your shares"))
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading,
            )

    init {
        verifyAndPersistSession()
        viewModelScope.launch {
            mySharesState.collect { state ->
                if (state is UiState.Success) {
                    repository.expireStaleShares(state.data)
                    val activeIds =
                        state.data
                            .filter { !it.isExpiredNow() }
                            .map { it.shareId }
                            .toSet()
                    transferEngine.pruneExpiredBlobs(activeIds)
                }
            }
        }
    }

    private fun verifyAndPersistSession() {
        viewModelScope.launch {
            val user = Firebase.auth.currentUser ?: return@launch
            if (user.uid != currentUserId) return@launch
            val name = _deviceName.value
            val result = edgeVerifier.verifySession(user, name)
            _edgeVerification.value = result
            repository.upsertUserSession(currentUserId, name, result)
        }
    }

    fun refreshAuthAndEdgeSession() {
        if (_isRefreshingSession.value) return
        viewModelScope.launch {
            val user = Firebase.auth.currentUser ?: return@launch
            if (user.uid != currentUserId) return@launch
            _isRefreshingSession.value = true
            val tokenRefresh =
                dev.bluehouse.bada.hypershare.auth.AuthSessionManager.refreshUserProfileAndToken(user)
            val name = _deviceName.value
            val edgeResult = edgeVerifier.verifySession(user, name)
            _edgeVerification.value = edgeResult
            val dbSync = repository.upsertUserSession(currentUserId, name, edgeResult)
            _sessionFeedback.value =
                when {
                    tokenRefresh.isFailure ->
                        "Token refresh warning: ${tokenRefresh.exceptionOrNull()?.localizedMessage}"
                    dbSync.isFailure ->
                        "Firestore session sync warning: ${dbSync.exceptionOrNull()?.localizedMessage}"
                    else -> "Google session and Firestore profile refreshed"
                }
            _isRefreshingSession.value = false
        }
    }

    fun clearSessionFeedback() {
        _sessionFeedback.value = null
    }

    fun refreshNameCardSummary() {
        _nameCardSummary.value = OptionalContactPicker.loadMyNameCardSummary(appContext)
    }

    fun updateDeviceName(newName: String) {
        val updated = deviceIdentityProvider.updateDeviceName(newName)
        _deviceName.value = updated
        verifyAndPersistSession()
    }

    fun selectContactFromUri(uri: Uri) {
        val resolved = OptionalContactPicker.resolvePickedContact(appContext, uri)
        _selectedContact.value = resolved
    }

    fun clearSelectedContact() {
        _selectedContact.value = null
    }

    fun selectActiveShare(record: ShareRecord) {
        _activeShare.value = record
    }

    fun clearActiveShare() {
        _activeShare.value = null
    }

    fun clearSendError() {
        _sendError.value = null
    }

    fun sendTextOrLink(
        payloadType: SharePayloadType,
        rawText: String,
    ) {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) {
            _sendError.value = "Enter text or a URL before creating a HyperShare link."
            return
        }
        if (trimmed.length > ShareMetadataRepository.MAX_TEXT_PAYLOAD_LEN) {
            _sendError.value = "Text exceeds 32,768 character limit for inline metadata shares."
            return
        }
        val normalizedUrlText =
            if (payloadType == SharePayloadType.LINK && !trimmed.contains("://")) {
                "https://$trimmed"
            } else {
                trimmed
            }

        _sendError.value = null
        _isSendingTextOrLink.value = true
        viewModelScope.launch {
            val shareId = ShareLinkGenerator.newShareId()
            val shareUrl = ShareLinkGenerator.buildWebUrl(shareId)
            val expiresAt = Timestamp(Date(System.currentTimeMillis() + ShareMetadataRepository.DEFAULT_EXPIRY_MILLIS))
            val title =
                if (payloadType == SharePayloadType.LINK) {
                    Uri.parse(normalizedUrlText).host?.takeIf { it.isNotBlank() } ?: "Shared Link"
                } else {
                    normalizedUrlText.lineSequence().firstOrNull()?.take(48)?.ifBlank { "Shared Note" } ?: "Shared Note"
                }

            val record =
                ShareRecord(
                    shareId = shareId,
                    ownerId = currentUserId,
                    deviceName = _deviceName.value,
                    payloadType = payloadType.name,
                    fileName = title,
                    mimeType = if (payloadType == SharePayloadType.LINK) "text/uri-list" else "text/plain",
                    totalBytes = normalizedUrlText.toByteArray(Charsets.UTF_8).size.toLong(),
                    chunkSize = 0L,
                    totalChunks = 0L,
                    uploadedChunks = 0L,
                    status = ShareStatus.READY.name,
                    shareUrl = shareUrl,
                    expiresAt = expiresAt,
                    textPayload = normalizedUrlText,
                    edgeTokenHint = _edgeVerification.value.sessionHint.take(128).ifBlank { null },
                )

            val result = repository.createShare(record)
            _isSendingTextOrLink.value = false
            result
                .onSuccess { created -> _activeShare.value = created }
                .onFailure { err ->
                    _sendError.value = err.localizedMessage ?: "Failed to create share link."
                }
        }
    }

    fun sendFileUri(uri: Uri) {
        _sendError.value = null
        activeTransferJob?.cancel()
        activeTransferJob =
            viewModelScope.launch {
                val result =
                    transferEngine.uploadFileShare(
                        uri = uri,
                        ownerId = currentUserId,
                        deviceName = _deviceName.value,
                        edgeTokenHint = _edgeVerification.value.sessionHint.take(128).ifBlank { null },
                    )
                result
                    .onSuccess { created -> _activeShare.value = created }
                    .onFailure { err ->
                        _sendError.value = err.localizedMessage ?: "Chunked upload failed."
                    }
            }
    }

    fun cancelActiveUpload() {
        activeTransferJob?.cancel()
        activeTransferJob = null
    }

    fun lookupShareForReceive(rawLinkOrCode: String) {
        val shareId = ShareLinkGenerator.extractShareId(rawLinkOrCode)
        if (shareId == null) {
            _receiveState.value = ReceiveUiState.Unavailable("Enter a valid HyperShare link or share code.")
            return
        }
        _receiveState.value = ReceiveUiState.CheckingMetadata
        viewModelScope.launch {
            val result = downloadManager.fetchAndVerifyShare(shareId)
            result
                .onSuccess { verification ->
                    _receiveState.value =
                        when (verification) {
                            is ReceiveVerificationResult.Ready -> ReceiveUiState.Ready(verification.record)
                            is ReceiveVerificationResult.Unavailable -> ReceiveUiState.Unavailable(verification.reason)
                        }
                }.onFailure { err ->
                    _receiveState.value =
                        ReceiveUiState.Unavailable(err.localizedMessage ?: "Unable to verify share.")
                }
        }
    }

    fun downloadVerifiedFile() {
        val ready = _receiveState.value as? ReceiveUiState.Ready ?: return
        activeTransferJob?.cancel()
        activeTransferJob =
            viewModelScope.launch {
                val outcomeResult = downloadManager.downloadFileShare(ready.record)
                outcomeResult
                    .onSuccess { outcome ->
                        _receiveState.value = ready.copy(downloadOutcome = outcome, downloadError = null)
                    }.onFailure { err ->
                        _receiveState.value =
                            ready.copy(downloadError = err.localizedMessage ?: "Chunked download failed.")
                    }
            }
    }

    fun expireOrDeleteShare(record: ShareRecord) {
        viewModelScope.launch {
            transferEngine.cleanupStorageForShare(record.shareId)
            if (record.statusEnum() == ShareStatus.READY || record.statusEnum() == ShareStatus.UPLOADING) {
                repository.markShareStatus(record.shareId, ShareStatus.EXPIRED)
            } else {
                repository.deleteShare(record.shareId)
            }
            if (_activeShare.value?.shareId == record.shareId) {
                _activeShare.value = null
            }
        }
    }

    suspend fun prepareSignOutCleanup() {
        activeTransferJob?.cancel()
        activeTransferJob = null
        deviceIdentityProvider.clearSessionCache()
    }

    private companion object {
        const val TAG = "HyperShareVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
