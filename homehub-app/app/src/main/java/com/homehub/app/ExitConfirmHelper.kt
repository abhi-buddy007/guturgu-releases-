package com.homehub.app

import android.app.Activity
import androidx.appcompat.app.AlertDialog

/**
 * Shared OTT-style exit confirmation dialog for Back press on root screens.
 */
object ExitConfirmHelper {

    fun show(activity: Activity, onConfirmExit: () -> Unit = { activity.finish() }) {
        if (activity.isFinishing || activity.isDestroyed) return
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Exit Gutur Gu?")
            .setMessage("Are you sure you want to exit the app?")
            .setPositiveButton("Exit") { d, _ ->
                d.dismiss()
                onConfirmExit()
            }
            .setNegativeButton("Cancel") { d, _ ->
                d.dismiss()
            }
            .setCancelable(true)
            .create()

        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.requestFocus()
    }
}
