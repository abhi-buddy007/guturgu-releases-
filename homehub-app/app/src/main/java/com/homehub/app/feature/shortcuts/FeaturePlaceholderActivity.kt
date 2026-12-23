package com.homehub.app.feature.shortcuts

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.DrawableRes
import com.homehub.app.R
import com.homehub.app.core.ui.BaseActivity

/**
 * Safe placeholder screen for upcoming shortcut features (e.g., Music).
 */
class FeaturePlaceholderActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_feature_placeholder)

        val title = intent.getStringExtra(EXTRA_TITLE) ?: "Feature"
        val subtitle = intent.getStringExtra(EXTRA_SUBTITLE)
            ?: "This utility is planned for an upcoming update."
        val iconRes = intent.getIntExtra(EXTRA_ICON_RES, R.drawable.ic_audio)

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<TextView>(R.id.tvPlaceholderTitle).text = title
        findViewById<TextView>(R.id.tvPlaceholderHeading).text = "$title — Coming Soon"
        findViewById<TextView>(R.id.tvPlaceholderSubtitle).text = subtitle
        findViewById<ImageView>(R.id.ivPlaceholderIcon).setImageResource(iconRes)
    }

    companion object {
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_SUBTITLE = "extra_subtitle"
        private const val EXTRA_ICON_RES = "extra_icon_res"

        fun createIntent(
            context: Context,
            title: String,
            @DrawableRes iconRes: Int,
            subtitle: String? = null
        ): Intent = Intent(context, FeaturePlaceholderActivity::class.java).apply {
            putExtra(EXTRA_TITLE, title)
            putExtra(EXTRA_ICON_RES, iconRes)
            if (subtitle != null) putExtra(EXTRA_SUBTITLE, subtitle)
        }
    }
}
