package com.homehub.app.feature.changelog

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.homehub.app.R

/**
 * iOS-style frosted glass "What's New" dialog matching [com.homehub.app.IosDialogHelper].
 */
object WhatsNewDialog {

    fun show(
        activity: Activity,
        versionName: String,
        items: List<ChangelogItem>,
        onDismissed: () -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val rootView = LayoutInflater.from(activity).inflate(R.layout.dialog_whats_new, null)
        dialog.setContentView(rootView)
        dialog.setCancelable(true)

        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            attributes?.windowAnimations = R.style.DialogScaleAnimation
        }

        val card = rootView.findViewById<View>(R.id.whatsNewCard)
        val tvSubtitle = rootView.findViewById<TextView>(R.id.tvWhatsNewSubtitle)
        val container = rootView.findViewById<LinearLayout>(R.id.changelogItemsContainer)
        val btnContinue = rootView.findViewById<Button>(R.id.btnWhatsNewContinue)

        tvSubtitle.text = "Version $versionName"

        val inflater = LayoutInflater.from(activity)
        items.forEach { item ->
            val row = inflater.inflate(R.layout.item_changelog_row, container, false)
            row.findViewById<ImageView>(R.id.ivChangelogIcon).setImageResource(item.icon)
            row.findViewById<TextView>(R.id.tvChangelogTitle).text = item.title
            row.findViewById<TextView>(R.id.tvChangelogDesc).text = item.description
            container.addView(row)
        }

        var notified = false
        val markSeenOnce = {
            if (!notified) {
                notified = true
                onDismissed()
            }
        }

        btnContinue.setOnClickListener {
            markSeenOnce()
            dialog.dismiss()
        }
        dialog.setOnDismissListener { markSeenOnce() }

        // Smooth entrance animation using ViewPropertyAnimator
        card.alpha = 0f
        card.translationY = 36f * activity.resources.displayMetrics.density
        dialog.show()
        card.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(260L)
            .start()
    }
}
