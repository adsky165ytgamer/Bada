package dev.bluehouse.bada.hypershare.share

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import dev.bluehouse.bada.namecard.NameCardProfileStore
import dev.bluehouse.bada.namecard.NameCardSetupActivity

data class SelectedForkContact(
    val displayName: String,
    val phoneNumber: String? = null,
    val email: String? = null,
    val sourceLabel: String = "Picked contact",
)

/**
 * Integrates the open-source Bada fork's contact capabilities (My Name Card + Nearby Quick Share)
 * alongside a zero-permission system Contact Picker (ActivityResultContracts.PickContact).
 */
object OptionalContactPicker {
    fun loadMyNameCardSummary(context: Context): String? {
        val card = runCatching { NameCardProfileStore.from(context).load() }.getOrNull() ?: return null
        val parts =
            listOfNotNull(
                card.displayName?.takeIf { it.isNotBlank() },
                card.phoneNumber?.takeIf { it.isNotBlank() },
                card.email?.takeIf { it.isNotBlank() },
            )
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    fun resolvePickedContact(
        context: Context,
        contactUri: Uri,
    ): SelectedForkContact? {
        val resolver = context.contentResolver
        var contactId: String? = null
        var displayName: String? = null

        runCatching {
            resolver.query(
                contactUri,
                arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idIdx = cursor.getColumnIndex(ContactsContract.Contacts._ID)
                    val nameIdx = cursor.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME)
                    if (idIdx >= 0) contactId = cursor.getString(idIdx)
                    if (nameIdx >= 0) displayName = cursor.getString(nameIdx)
                }
            }
        }

        val name = displayName?.takeIf { it.isNotBlank() } ?: "Selected Contact"
        var phone: String? = null
        var email: String? = null

        if (!contactId.isNullOrBlank()) {
            runCatching {
                resolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                    "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
                    arrayOf(contactId),
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                        if (idx >= 0) phone = cursor.getString(idx)
                    }
                }
            }
            runCatching {
                resolver.query(
                    ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Email.ADDRESS),
                    "${ContactsContract.CommonDataKinds.Email.CONTACT_ID} = ?",
                    arrayOf(contactId),
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Email.ADDRESS)
                        if (idx >= 0) email = cursor.getString(idx)
                    }
                }
            }
        }

        return SelectedForkContact(
            displayName = name,
            phoneNumber = phone?.takeIf { it.isNotBlank() },
            email = email?.takeIf { it.isNotBlank() },
        )
    }

    fun openNameCardSetup(context: Context) {
        context.startActivity(Intent(context, NameCardSetupActivity::class.java))
    }

    fun launchSmsToContact(
        context: Context,
        phoneNumber: String,
        shareUrl: String,
        title: String,
    ) {
        val intent =
            Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(phoneNumber)}")).apply {
                putExtra("sms_body", "HyperShare ($title): $shareUrl")
            }
        context.startActivity(intent)
    }
}
