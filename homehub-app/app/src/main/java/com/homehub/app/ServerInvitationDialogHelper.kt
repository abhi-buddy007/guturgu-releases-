package com.homehub.app

import android.app.Activity
import android.app.Dialog
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.TextView

/**
 * Shared animated Server Invitation popup used by both MainActivity (Guest/Client)
 * and ClientActivity (PIN/QR screen).
 */
object ServerInvitationDialogHelper {

    fun show(
        activity: Activity,
        server: ServerInvitationWatcher.DiscoveredServer,
        onConnectWithPin: (pin: String, onSuccess: () -> Unit, onError: (String) -> Unit) -> Unit,
        onScanQr: () -> Unit,
        onDismissed: () -> Unit
    ): Dialog? {
        if (activity.isFinishing || activity.isDestroyed) return null

        val dialog = Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar)
        val view = LayoutInflater.from(activity).inflate(R.layout.dialog_server_invitation, null)
        dialog.setContentView(view)
        dialog.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            @Suppress("DEPRECATION")
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog.setCancelable(true)
        dialog.setOnCancelListener { onDismissed() }

        val backdrop = view.findViewById<View>(R.id.invitationRootBackdrop)
        val card = view.findViewById<View>(R.id.invitationCard)
        val ivEnvelope = view.findViewById<android.widget.ImageView>(R.id.ivInvitationEnvelope)
        val tvTitle = view.findViewById<TextView>(R.id.tvInvitationTitle)
        val tvSubtitle = view.findViewById<TextView>(R.id.tvInvitationSubtitle)
        val tvHostMeta = view.findViewById<TextView>(R.id.tvInvitationHostMeta)
        val etPin = view.findViewById<EditText>(R.id.etInvitationPin)
        val tvError = view.findViewById<TextView>(R.id.tvInvitationError)
        val btnConnectPin = view.findViewById<Button>(R.id.btnInvitationConnectPin)
        val btnScanQr = view.findViewById<Button>(R.id.btnInvitationScanQr)
        val btnClose = view.findViewById<TextView>(R.id.btnInvitationClose)

        val validAvatarRes = server.avatarId
            .takeIf { it in ProfileSetupActivity.AVATAR_RES_LIST.indices }
            ?.let { ProfileSetupActivity.AVATAR_RES_LIST[it] }
        if (validAvatarRes != null) {
            ivEnvelope?.setImageResource(validAvatarRes)
        } else {
            ivEnvelope?.setImageResource(R.drawable.ic_invitation_envelope)
        }
        val displayName = server.name.trim().ifBlank { "Gutur Gu Server" }
        tvTitle.text = "New Server Found"
        tvSubtitle.text = "$displayName is sharing files on this network.\nEnter PIN to connect or scan the Host QR code."
        tvHostMeta.visibility = View.GONE

        val submitPin = {
            val pin = etPin.text.toString().trim().uppercase()
            if (pin.length != 4) {
                tvError.text = "Please enter the 4-character PIN shown on Host phone."
                tvError.visibility = View.VISIBLE
            } else {
                tvError.visibility = View.GONE
                btnConnectPin.isEnabled = false
                btnConnectPin.text = "Connecting..."
                val imm = activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                imm?.hideSoftInputFromWindow(etPin.windowToken, 0)
                onConnectWithPin(
                    pin,
                    {
                        if (!activity.isFinishing && !activity.isDestroyed && dialog.isShowing) {
                            dialog.dismiss()
                        }
                    },
                    { errMsg ->
                        btnConnectPin.isEnabled = true
                        btnConnectPin.text = "Connect"
                        tvError.text = errMsg
                        tvError.visibility = View.VISIBLE
                    }
                )
            }
        }

        btnConnectPin.setOnClickListener { submitPin() }
        etPin.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                submitPin()
                true
            } else {
                false
            }
        }

        btnScanQr.setOnClickListener {
            ServerInvitationWatcher.clearActivePrompt()
            dialog.dismiss()
            onScanQr()
        }

        btnClose.setOnClickListener {
            onDismissed()
            dialog.dismiss()
        }
        backdrop.setOnClickListener {
            onDismissed()
            dialog.dismiss()
        }
        card.setOnClickListener { /* consume click */ }

        dialog.show()

        backdrop.alpha = 0f
        backdrop.animate().alpha(1f).setDuration(220L).start()
        val slidePx = 140f * activity.resources.displayMetrics.density
        card.translationY = slidePx
        card.alpha = 0f
        card.animate()
            .translationY(0f)
            .alpha(1f)
            .setDuration(360L)
            .setInterpolator(OvershootInterpolator(0.85f))
            .start()

        return dialog
    }
}
