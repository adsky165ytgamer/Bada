package dev.bluehouse.bada.hypershare

import android.content.Intent
import android.os.Looper
import com.google.firebase.firestore.FirebaseFirestore
import dev.bluehouse.bada.BadaApplication
import dev.bluehouse.bada.MainActivity
import dev.bluehouse.bada.R
import dev.bluehouse.bada.hypershare.auth.EdgeVerificationMode
import dev.bluehouse.bada.hypershare.auth.EdgeVerificationResult
import dev.bluehouse.bada.hypershare.data.db.ShareMetadataRepository
import dev.bluehouse.bada.hypershare.data.db.SharePayloadType
import dev.bluehouse.bada.hypershare.data.db.ShareRecord
import dev.bluehouse.bada.hypershare.data.db.ShareStatus
import dev.bluehouse.bada.hypershare.transfer.ChunkDownloadManager
import dev.bluehouse.bada.hypershare.transfer.ChunkStorageFactory
import dev.bluehouse.bada.hypershare.transfer.ChunkedTransferEngine
import dev.bluehouse.bada.hypershare.auth.CloudflareEdgeVerifier
import dev.bluehouse.bada.hypershare.auth.DeviceIdentityProvider
import dev.bluehouse.bada.hypershare.ui.HyperShareViewModel
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = BadaApplication::class)
class MainActivityLaunchTest {
    @Test
    @Config(qualifiers = "night")
    fun `MainActivity launches cleanly in dark mode`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        assertNotNull(controller.get())
    }

    @Test
    fun `MainActivity launches cleanly with BadaApplication`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val activity = controller.get()
        assertNotNull(activity)
    }

    @Test
    fun `MainActivity handles deep link launch cleanly`() {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            data = android.net.Uri.parse("https://hypershare.app/s/hs_test123456")
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java, intent).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val activity = controller.get()
        assertNotNull(activity)
    }

    @Test
    fun `Firestore instance and HyperShareViewModel initialize without missing classes`() {
        val app = RuntimeEnvironment.getApplication()
        val db = FirebaseFirestore.getInstance(app.getString(R.string.firestore_database_id))
        val repo = ShareMetadataRepository(db)
        val storage = ChunkStorageFactory.create(app)
        val vm = HyperShareViewModel(
            currentUserId = "test_uid_123",
            appContext = app,
            repository = repo,
            deviceIdentityProvider = DeviceIdentityProvider(app),
            edgeVerifier = CloudflareEdgeVerifier(),
            transferEngine = ChunkedTransferEngine(app, repo, storage),
            downloadManager = ChunkDownloadManager(app, repo, storage),
        )
        assertNotNull(vm)
        val query = db.collection(ShareMetadataRepository.COLLECTION_SHARES).whereEqualTo("ownerId", "test_uid_123")
        assertNotNull(query)
        val record = ShareRecord(
            shareId = "hs_1234",
            ownerId = "test_uid_123",
            deviceName = "Test",
            payloadType = SharePayloadType.TEXT.name,
            status = ShareStatus.READY.name,
        )
        assertNotNull(record)
        assertNotNull(EdgeVerificationResult(true, EdgeVerificationMode.LOCAL_FALLBACK, "h", "ok"))
    }
}
