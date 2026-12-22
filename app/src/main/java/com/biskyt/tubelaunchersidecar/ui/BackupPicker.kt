package com.biskyt.tubelaunchersidecar.ui

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.DocumentsContract
import com.biskyt.tubelaunchersidecar.BackupFiles

/**
 * Opens a way to choose the backup file with [launch]; false if the TV has none. As in MyTVLauncher: some TVs have
 * stand-ins in place of the file picker, which only say that they cannot do it. So the installed file managers are
 * offered, unless the TV has Android's own picker.
 */
fun pickBackup(context: Context, launch: (Intent) -> Unit): Boolean {
    fun handlers(intent: Intent) =
        context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY).map { it.activityInfo }
    val open = Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
        .putExtra(DocumentsContract.EXTRA_INITIAL_URI, BackupFiles.pickerStart)
    val picker = handlers(open).firstOrNull { it.packageName.endsWith(".documentsui") }
    val get = Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
    val (standIns, managers) = handlers(get).partition { "stub" in it.packageName.lowercase() }
    val tries = listOfNotNull(
        picker?.let { Intent(open).setPackage(it.packageName) },
        Intent.createChooser(get, "Choose the backup")
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, standIns.map { ComponentName(it.packageName, it.name) }.toTypedArray())
            .takeIf { managers.isNotEmpty() }
    )
    return tries.any {
        try {
            launch(it)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }
}
