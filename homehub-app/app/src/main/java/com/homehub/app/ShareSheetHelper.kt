package com.homehub.app

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.widget.ImageButton
import androidx.core.widget.ImageViewCompat
import com.homehub.app.feature.quickshare.QuickShareActivity

enum class PendingShareAction { NONE, QUICK_SHARE }

object ShareSheetHelper {

    fun styleTransferFab(button: ImageButton?) {
        button ?: return
        val ctx = button.context
        val tv = TypedValue()
        val resolved = ctx.theme.resolveAttribute(R.attr.modePrimary, tv, true)
        val primary = if (resolved && tv.data != 0) tv.data else 0xFF6C5CE7.toInt()

        val solidBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(primary)
        }
        button.background = RippleDrawable(
            ColorStateList.valueOf(0x44FFFFFF),
            solidBg,
            null
        )
        ImageViewCompat.setImageTintList(button, ColorStateList.valueOf(Color.WHITE))
    }

    fun openQuickShare(
        activity: Activity,
        onNeedProfile: () -> Unit
    ) {
        if (!ProfileSetupActivity.hasProfile(activity)) {
            onNeedProfile()
        } else {
            activity.startActivity(Intent(activity, QuickShareActivity::class.java))
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(0, 0)
        }
    }
}
