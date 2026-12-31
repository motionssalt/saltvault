package com.motionssalt.saltvault.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.motionssalt.saltvault.SaltVaultApp

/**
 * Reused from EverBrowse DownloadActionReceiver.kt (vjumbo264/forgebuild).
 * Pause, resume, cancel and pause-all actions on transfer notifications.
 */
class TransferActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val coord = (context.applicationContext as SaltVaultApp).transfers
        if (intent.action == ACTION_PAUSE_ALL) {
            coord.pauseAll()
            return
        }
        val id = intent.getStringExtra(EXTRA_TRANSFER_ID) ?: return
        when (intent.action) {
            ACTION_PAUSE -> coord.pause(id)
            ACTION_RESUME -> coord.resume(id)
            ACTION_CANCEL -> coord.cancel(id)
        }
    }

    companion object {
        const val ACTION_PAUSE = "com.motionssalt.saltvault.ACTION_PAUSE"
        const val ACTION_RESUME = "com.motionssalt.saltvault.ACTION_RESUME"
        const val ACTION_CANCEL = "com.motionssalt.saltvault.ACTION_CANCEL"
        const val ACTION_PAUSE_ALL = "com.motionssalt.saltvault.ACTION_PAUSE_ALL"
        const val EXTRA_TRANSFER_ID = "transfer_id"
    }
}
