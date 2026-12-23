package com.homehub.app

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import com.homehub.app.core.ui.BaseActivity

/**
 * Server Hub screen allowing the user to switch into Host Mode (Create Server)
 * or Client Mode (Connect to Server) without touching any streaming/server logic.
 */
class ServerSelectionActivity : BaseActivity() {

    companion object {
        const val EXTRA_SELECTED_MODE = "extra_selected_mode"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ModeManager.applyModeTheme(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_server_selection)

        findViewById<ImageButton>(R.id.btnServerHubBack).setOnClickListener {
            finish()
        }

        val selectHost = View.OnClickListener {
            returnSelectedMode(AppMode.HOST)
        }
        val selectClient = View.OnClickListener {
            returnSelectedMode(AppMode.CLIENT)
        }

        findViewById<View>(R.id.cardCreateServer).setOnClickListener(selectHost)
        findViewById<View>(R.id.btnCreateServer).setOnClickListener(selectHost)
        findViewById<View>(R.id.cardConnectServer).setOnClickListener(selectClient)
        findViewById<View>(R.id.btnConnectServer).setOnClickListener(selectClient)
    }

    private fun returnSelectedMode(mode: AppMode) {
        setResult(RESULT_OK, Intent().putExtra(EXTRA_SELECTED_MODE, mode.key))
        finish()
    }
}
