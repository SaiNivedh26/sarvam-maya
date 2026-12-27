package com.sarvammaya.app

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import kotlin.concurrent.thread

class NewVersion(val code: Int, val name: String, val notes: String, val size: Long, val sha256: String)

/** Finds a newer build in Maya's store, and installs it once the owner says yes. */
object Update {
    private var checkedAt = 0L
    private var found: NewVersion? = null
    private var offered = 0
    private var busy = false

    /** Looks at most every ten minutes, unless [now]. */
    fun check(activity: Activity, now: Boolean = false, done: (NewVersion?) -> Unit) {
        if (!Cloud.ready(activity) || (!now && System.currentTimeMillis() - checkedAt < 600_000)) return done(found)
        checkedAt = System.currentTimeMillis()
        Cloud.ask(activity, Cloud.request(activity, "/app/latest")) { result ->
            result.onSuccess {
                found = NewVersion(it.getInt("code"), it.getString("name"), it.getString("notes"), it.getLong("size"), it.getString("sha256"))
                    .takeIf { v -> v.code > BuildConfig.VERSION_CODE }
            }
            done(found)
        }
    }

    /** Asks once each time the app starts. After that it waits on the home screen. */
    fun offerOnce(activity: Activity, update: NewVersion) {
        if (offered == update.code || Calls.all().isNotEmpty()) return
        offered = update.code
        offer(activity, update)
    }

    fun offer(activity: Activity, update: NewVersion) {
        if (busy) return toast(activity, "Already downloading.")
        AlertDialog.Builder(activity).setTitle("Maya ${update.name} is ready")
            .setMessage("${update.notes}\n\n${"%.1f".format(update.size / 1e6)} MB. Your people, notes and voice stay as they are. Maya closes when it’s done, so open her again.")
            .setNegativeButton("Later", null)
            .setPositiveButton("Update") { _, _ -> start(activity, update) }.show()
    }

    private fun start(activity: Activity, update: NewVersion) {
        if (!activity.packageManager.canRequestPackageInstalls()) {
            toast(activity, "Allow Maya to install updates, then tap Update again.")
            activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")))
            return
        }
        busy = true
        toast(activity, "Downloading Maya ${update.name}…")
        val app = activity.applicationContext
        thread {
            val file = File(app.cacheDir, "update.apk")
            val result = runCatching {
                download(app, update, file)
                check(Calls.all().isEmpty()) { "Finish the call, then update." }
                install(app, file)
            }
            file.delete()
            busy = false
            activity.runOnUiThread { result.onFailure { toast(app, it.message ?: "The update didn’t download.") } }
        }
    }

    /** To a file, and only kept if it is exactly the build that was published. */
    private fun download(app: Context, update: NewVersion, file: File) {
        val digest = MessageDigest.getInstance("SHA-256")
        Server.http.newCall(Cloud.request(app, "/app/${update.code}").build()).execute().use { res ->
            check(res.isSuccessful) { "The update didn’t download." }
            file.outputStream().use { out ->
                val chunk = ByteArray(65536)
                val input = res.body!!.byteStream()
                while (true) {
                    val read = input.read(chunk)
                    if (read < 0) break
                    digest.update(chunk, 0, read)
                    out.write(chunk, 0, read)
                }
            }
        }
        check(digest.digest().joinToString("") { "%02x".format(it) } == update.sha256) { "The update was damaged on the way. Try again." }
    }

    /** Android itself refuses a build that isn't signed with the same key as this one. */
    private fun install(app: Context, file: File) {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED) // the owner has just said yes
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("maya", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val told = PendingIntent.getBroadcast(app, id, Intent(app, UpdateReceiver::class.java), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            session.commit(told.intentSender)
        }
    }

    fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
}

/** Android's answer to an install: it may still want the owner's own confirmation. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val ask = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Update.toast(context, "Maya is updated. Open her again.")
            PackageInstaller.STATUS_FAILURE_ABORTED -> {}
            else -> Update.toast(context, "Android didn’t install the update ($status).")
        }
    }
}
