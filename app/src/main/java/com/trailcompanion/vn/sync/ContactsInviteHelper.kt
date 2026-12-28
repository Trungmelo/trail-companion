package com.trailcompanion.vn.sync

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import com.trailcompanion.vn.core.model.ContactBuddy
import java.util.UUID

/**
 * Hỗ trợ kết nối bạn bè từ Danh bạ điện thoại (Yêu cầu 2):
 * - Đọc Tên & Số điện thoại từ Contact Picker của Android.
 * - Gửi lời mời kèm Mã phòng chạy chung qua SMS hoặc Zalo / Chia sẻ nhanh.
 */
object ContactsInviteHelper {

    fun extractContactBuddy(context: Context, contactUri: Uri): ContactBuddy? {
        val resolver = context.contentResolver
        var contactId: String? = null
        var displayName = "Bạn đồng hành"
        var hasPhone = 0

        resolver.query(
            contactUri,
            arrayOf(
                ContactsContract.Contacts._ID,
                ContactsContract.Contacts.DISPLAY_NAME,
                ContactsContract.Contacts.HAS_PHONE_NUMBER
            ),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idIdx = cursor.getColumnIndex(ContactsContract.Contacts._ID)
                val nameIdx = cursor.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME)
                val phoneFlagIdx = cursor.getColumnIndex(ContactsContract.Contacts.HAS_PHONE_NUMBER)
                if (idIdx >= 0) contactId = cursor.getString(idIdx)
                if (nameIdx >= 0) displayName = cursor.getString(nameIdx) ?: displayName
                if (phoneFlagIdx >= 0) hasPhone = cursor.getInt(phoneFlagIdx)
            }
        }

        var phoneNumber = ""
        if (contactId != null && hasPhone > 0) {
            resolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
                arrayOf(contactId),
                null
            )?.use { pCursor ->
                if (pCursor.moveToFirst()) {
                    val numIdx = pCursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    if (numIdx >= 0) {
                        phoneNumber = pCursor.getString(numIdx)?.trim().orEmpty()
                    }
                }
            }
        }

        if (contactId == null && phoneNumber.isBlank()) return null

        return ContactBuddy(
            id = contactId ?: UUID.randomUUID().toString(),
            name = displayName,
            phoneNumber = phoneNumber
        )
    }

    fun buildRoomInviteText(roomCode: String, roomPin: String): String {
        val pinPart = if (roomPin.isNotBlank()) " (Mã PIN: $roomPin)" else ""
        val deepLink = "trailcompanion://join?room=$roomCode"
        return "Mời bạn vào chạy chung cung đường trên TrailCompanion VN!\n" +
            "• Mã phòng: $roomCode$pinPart\n" +
            "• Bấm mở nhanh: $deepLink"
    }

    fun sendSmsInviteToBuddy(context: Context, phoneNumber: String, roomCode: String, roomPin: String) {
        val message = buildRoomInviteText(roomCode, roomPin)
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("smsto:${Uri.encode(phoneNumber)}")
            putExtra("sms_body", message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun shareRoomInviteSheet(context: Context, roomCode: String, roomPin: String) {
        val message = buildRoomInviteText(roomCode, roomPin)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Mã phòng chạy chung TrailCompanion VN: $roomCode")
            putExtra(Intent.EXTRA_TEXT, message)
        }
        val chooser = Intent.createChooser(sendIntent, "Gửi mã phòng qua Zalo / Tin nhắn").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(chooser) }
    }
}
