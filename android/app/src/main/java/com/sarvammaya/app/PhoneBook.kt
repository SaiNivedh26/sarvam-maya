package com.sarvammaya.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.PhoneLookup
import android.telecom.TelecomManager

private const val MOST_CALLS = 1000

data class PhoneContact(val name: String, val number: String)

data class PastCall(val name: String, val number: String, val type: Int, val at: Long, val seconds: Long) {
    val kind: String
        get() = when (type) {
            CallLog.Calls.OUTGOING_TYPE -> "Outgoing"
            CallLog.Calls.MISSED_TYPE -> "Missed"
            CallLog.Calls.REJECTED_TYPE -> "Declined"
            else -> "Incoming"
        }
}

/** The phone's own contacts and call history. Read when shown, never copied or sent anywhere. */
object PhoneBook {
    val PERMISSIONS = arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.READ_CALL_LOG)

    private val names = mutableMapOf<String, String>()

    fun allowed(context: Context, permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** The name in the phone's contacts, if there is one. */
    fun nameOf(context: Context, number: String): String? {
        if (number.none { it.isDigit() } || !allowed(context, Manifest.permission.READ_CONTACTS)) return null
        return names.getOrPut(number) {
            val uri = Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            context.contentResolver.query(uri, arrayOf(PhoneLookup.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }.orEmpty()
        }.ifEmpty { null }
    }

    /** One entry for each number, in name order. Call off the main thread. */
    fun contacts(context: Context): List<PhoneContact> {
        if (!allowed(context, Manifest.permission.READ_CONTACTS)) return emptyList()
        val found = mutableListOf<PhoneContact>()
        context.contentResolver.query(
            Phone.CONTENT_URI, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, Phone.DISPLAY_NAME + " COLLATE NOCASE",
        )?.use {
            while (it.moveToNext()) found += PhoneContact(it.getString(0).orEmpty(), it.getString(1).orEmpty())
        }
        return found.distinctBy { personKey(it.number) ?: it.number }
    }

    /** Newest first. Call off the main thread. */
    fun calls(context: Context): List<PastCall> {
        if (!allowed(context, Manifest.permission.READ_CALL_LOG)) return emptyList()
        val found = mutableListOf<PastCall>()
        val columns = arrayOf(
            CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION,
        )
        context.contentResolver.query(CallLog.Calls.CONTENT_URI, columns, null, null, CallLog.Calls.DATE + " DESC")?.use {
            while (found.size < MOST_CALLS && it.moveToNext()) {
                found += PastCall(it.getString(0).orEmpty(), it.getString(1).orEmpty(), it.getInt(2), it.getLong(3), it.getLong(4))
            }
        }
        return found
    }
}

/** Rings a number. The first time, this only asks for permission and the owner taps again. */
fun Activity.call(number: String) {
    if (!PhoneBook.allowed(this, Manifest.permission.CALL_PHONE)) {
        requestPermissions(arrayOf(Manifest.permission.CALL_PHONE), 1)
        return
    }
    getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", number, null), null)
}
