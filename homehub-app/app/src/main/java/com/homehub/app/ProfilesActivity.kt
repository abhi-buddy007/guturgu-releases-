package com.homehub.app

import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.documentfile.provider.DocumentFile
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class ProfilesActivity : AppCompatActivity() {

    private lateinit var db: ProfileDatabase
    private lateinit var rvProfiles: RecyclerView
    private lateinit var tvEmpty: TextView
    private lateinit var tabHost: Button
    private lateinit var tabClient: Button
    private lateinit var btnCreate: Button

    private var showingHostTab = true
    private var pendingFolderCallback: ((FolderPermission) -> Unit)? = null

    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) { }
            val name = DocumentFile.fromTreeUri(this, uri)?.name ?: "Shared Folder"
            pendingFolderCallback?.invoke(FolderPermission(uri.toString(), name, true, true, false))
        }
        pendingFolderCallback = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ModeManager.applyModeTheme(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_profiles)
        DeviceUtils.applySystemBarInsets(this)
        db = ProfileDatabase(this)

        rvProfiles = findViewById(R.id.rvProfiles)
        tvEmpty = findViewById(R.id.tvProfilesEmpty)
        tabHost = findViewById(R.id.tabHostProfiles)
        tabClient = findViewById(R.id.tabClientProfiles)
        btnCreate = findViewById(R.id.btnCreateProfile)
        rvProfiles.layoutManager = LinearLayoutManager(this)

        findViewById<ImageButton>(R.id.btnProfilesBack).setOnClickListener { finish() }

        tabHost.setOnClickListener {
            showingHostTab = true
            renderTabs()
        }
        tabClient.setOnClickListener {
            showingHostTab = false
            renderTabs()
        }
        btnCreate.setOnClickListener {
            if (showingHostTab) showHostProfileEditor(null) else showClientProfileCreator()
        }

        renderTabs()
    }

    private fun renderTabs() {
        if (showingHostTab) {
            tabHost.setBackgroundResource(R.drawable.btn_update_primary)
            tabHost.setTextColor(Color.WHITE)
            tabClient.setBackgroundColor(Color.TRANSPARENT)
            tabClient.setTextColor(Color.parseColor("#94A3B8"))
            btnCreate.text = "Create New Host Profile"
            loadHostProfiles()
        } else {
            tabClient.setBackgroundResource(R.drawable.btn_update_primary)
            tabClient.setTextColor(Color.WHITE)
            tabHost.setBackgroundColor(Color.TRANSPARENT)
            tabHost.setTextColor(Color.parseColor("#94A3B8"))
            btnCreate.text = "Add Client Profile"
            loadClientProfiles()
        }
    }

    private fun loadHostProfiles() {
        val list = db.getHostProfiles()
        tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        rvProfiles.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        rvProfiles.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val v = LayoutInflater.from(parent.context).inflate(R.layout.item_profile_row, parent, false)
                return object : RecyclerView.ViewHolder(v) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val p = list[position]
                holder.itemView.findViewById<ImageView>(R.id.ivProfileIcon).setImageResource(R.drawable.ic_apple_server)
                holder.itemView.findViewById<TextView>(R.id.tvProfileName).text = p.profileName
                holder.itemView.findViewById<TextView>(R.id.tvProfileMeta).text = p.summaryText()
                holder.itemView.setOnClickListener { startHostFromProfile(p) }
                holder.itemView.setOnLongClickListener {
                    showHostProfileEditor(p)
                    true
                }
                holder.itemView.findViewById<ImageButton>(R.id.btnProfileDelete).setOnClickListener {
                    IosDialogHelper.show(
                        context = this@ProfilesActivity,
                        title = "Delete Profile?",
                        message = "Remove '${p.profileName}'?",
                        positiveText = "Delete",
                        negativeText = "Cancel",
                        isDestructive = true,
                        onPositive = {
                            db.deleteHostProfile(p.id)
                            loadHostProfiles()
                        }
                    )
                }
            }

            override fun getItemCount(): Int = list.size
        }
    }

    private fun loadClientProfiles() {
        val list = db.getClientProfiles()
        tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        rvProfiles.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        rvProfiles.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val v = LayoutInflater.from(parent.context).inflate(R.layout.item_profile_row, parent, false)
                return object : RecyclerView.ViewHolder(v) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val p = list[position]
                holder.itemView.findViewById<ImageView>(R.id.ivProfileIcon).setImageResource(R.drawable.ic_apple_wifi)
                holder.itemView.findViewById<TextView>(R.id.tvProfileName).text = p.profileName
                holder.itemView.findViewById<TextView>(R.id.tvProfileMeta).text = "${p.savedHostIp}:${p.savedPort}"
                holder.itemView.setOnClickListener {
                    startActivity(Intent(this@ProfilesActivity, ClientActivity::class.java).apply {
                        putExtra("AUTO_CONNECT_IP", p.savedHostIp)
                        putExtra("AUTO_CONNECT_PORT", p.savedPort)
                        putExtra("AUTO_CONNECT_PIN", p.savedPin)
                    })
                    finish()
                }
                holder.itemView.findViewById<ImageButton>(R.id.btnProfileDelete).setOnClickListener {
                    IosDialogHelper.show(
                        context = this@ProfilesActivity,
                        title = "Delete Profile?",
                        message = "Remove '${p.profileName}'?",
                        positiveText = "Delete",
                        negativeText = "Cancel",
                        isDestructive = true,
                        onPositive = {
                            db.deleteClientProfile(p.id)
                            loadClientProfiles()
                        }
                    )
                }
            }

            override fun getItemCount(): Int = list.size
        }
    }

    private var pendingStartProfile: HostProfile? = null
    private val profileSetupLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val profile = pendingStartProfile
        pendingStartProfile = null
        if (result.resultCode == RESULT_OK && profile != null) {
            startHostFromProfile(profile)
        }
    }

    private fun startHostFromProfile(profile: HostProfile) {
        if (profile.folders.isEmpty()) {
            Toast.makeText(this, "Add at least one folder to this profile", Toast.LENGTH_SHORT).show()
            showHostProfileEditor(profile)
            return
        }
        if (!ProfileSetupActivity.hasProfile(this)) {
            pendingStartProfile = profile
            profileSetupLauncher.launch(Intent(this, ProfileSetupActivity::class.java))
            return
        }
        val intent = Intent(this, PhoneServerService::class.java).apply {
            action = PhoneServerService.ACTION_START
            putExtra(PhoneServerService.EXTRA_PROFILE_ID, profile.id)
            putExtra(PhoneServerService.EXTRA_TREE_URI, profile.folders.first().uri)
            putExtra(PhoneServerService.EXTRA_SESSION_MODE, profile.sessionMode)
            putExtra(PhoneServerService.EXTRA_SESSION_DURATION_MS, profile.durationMinutes * 60_000L)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        startActivity(Intent(this, MainActivity::class.java).apply {
            putExtra("mode", "host")
        })
        finish()
    }

    private fun showHostProfileEditor(existing: HostProfile?) {
        val view = layoutInflater.inflate(R.layout.dialog_host_profile_editor, null)
        val dialog = Dialog(this).apply {
            setContentView(view)
            window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            window?.setGravity(Gravity.BOTTOM)
            window?.setBackgroundDrawableResource(android.R.color.transparent)
        }

        val etName = view.findViewById<EditText>(R.id.etHostProfileName)
        val etPin = view.findViewById<EditText>(R.id.etHostProfilePin)
        val llFolders = view.findViewById<LinearLayout>(R.id.llEditorFolders)
        val btnAddFolder = view.findViewById<Button>(R.id.btnAddFolderToProfile)
        val cbRead = view.findViewById<CheckBox>(R.id.cbPermRead)
        val cbDownload = view.findViewById<CheckBox>(R.id.cbPermDownload)
        val cbWrite = view.findViewById<CheckBox>(R.id.cbPermWrite)
        val cbDelete = view.findViewById<CheckBox>(R.id.cbPermDelete)
        val tvWarning = view.findViewById<TextView>(R.id.tvDeleteWarning)
        val btnSave = view.findViewById<Button>(R.id.btnSaveHostProfile)

        val folders = (existing?.folders ?: emptyList()).toMutableList()
        etName.setText(existing?.profileName ?: "")
        etPin.setText(existing?.pin ?: "")
        cbRead.isChecked = existing?.canRead ?: true
        cbDownload.isChecked = existing?.canDownload ?: false
        cbWrite.isChecked = existing?.canWrite ?: true
        cbDelete.isChecked = existing?.canDelete ?: false
        tvWarning.visibility = if (cbDelete.isChecked) View.VISIBLE else View.GONE

        cbDelete.setOnCheckedChangeListener { _, checked ->
            tvWarning.visibility = if (checked) View.VISIBLE else View.GONE
        }

        fun renderFolders() {
            llFolders.removeAllViews()
            if (folders.isEmpty()) {
                val empty = TextView(this).apply {
                    text = "No folders selected yet."
                    setTextColor(Color.parseColor("#94A3B8"))
                    textSize = 12.5f
                }
                llFolders.addView(empty)
            } else {
                folders.forEachIndexed { idx, fp ->
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, 6, 0, 6)
                    }
                    val tv = TextView(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        text = fp.name
                        setTextColor(androidx.core.content.ContextCompat.getColor(this@ProfilesActivity, R.color.text_main))
                        textSize = 13.5f
                    }
                    val del = TextView(this).apply {
                        text = "Remove"
                        setTextColor(Color.parseColor("#FF453A"))
                        textSize = 12.5f
                        setPadding(12, 4, 4, 4)
                        setOnClickListener {
                            folders.removeAt(idx)
                            renderFolders()
                        }
                    }
                    row.addView(tv)
                    row.addView(del)
                    llFolders.addView(row)
                }
            }
        }
        renderFolders()

        btnAddFolder.setOnClickListener {
            pendingFolderCallback = { fp ->
                if (folders.none { it.uri == fp.uri }) {
                    folders.add(fp)
                    renderFolders()
                }
            }
            folderPicker.launch(null)
        }

        btnSave.setOnClickListener {
            val name = etName.text.toString().trim().ifBlank { "My Host Profile" }
            val pin = etPin.text.toString().trim()
            if (pin.isNotEmpty() && pin.length != 4) {
                Toast.makeText(this, "PIN must be 4 digits or empty", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (folders.isEmpty()) {
                Toast.makeText(this, "Please add at least one folder", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val updatedFolders = folders.map {
                it.copy(
                    canRead = cbRead.isChecked,
                    canDownload = cbDownload.isChecked,
                    canWrite = cbWrite.isChecked,
                    canDelete = cbDelete.isChecked
                )
            }
            db.saveHostProfile(
                HostProfile(
                    id = existing?.id ?: 0L,
                    profileName = name,
                    folders = updatedFolders,
                    pin = pin,
                    sessionMode = existing?.sessionMode ?: "indefinite",
                    durationMinutes = existing?.durationMinutes ?: 0,
                    canRead = cbRead.isChecked,
                    canDownload = cbDownload.isChecked,
                    canWrite = cbWrite.isChecked,
                    canDelete = cbDelete.isChecked
                )
            )
            dialog.dismiss()
            loadHostProfiles()
        }

        dialog.show()
    }

    private fun showClientProfileCreator() {
        val mainTextColor = androidx.core.content.ContextCompat.getColor(this, R.color.text_main)
        val mutedTextColor = androidx.core.content.ContextCompat.getColor(this, R.color.text_muted)
        val scroll = android.widget.ScrollView(this).apply {
            setBackgroundResource(R.drawable.bottom_sheet_bg)
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (20 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
        }
        scroll.addView(layout)
        val title = TextView(this).apply {
            text = "Add Client Profile"
            setTextColor(mainTextColor)
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        val etName = EditText(this).apply {
            hint = "Profile Name (e.g. Living Room TV)"
            setTextColor(mainTextColor)
            setHintTextColor(mutedTextColor)
        }
        val etIp = EditText(this).apply {
            hint = "Host IP (e.g. 192.168.10.34)"
            setTextColor(mainTextColor)
            setHintTextColor(mutedTextColor)
        }
        val etPin = EditText(this).apply {
            hint = "4-char PIN"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setTextColor(mainTextColor)
            setHintTextColor(mutedTextColor)
        }
        val btnSave = Button(this).apply {
            text = "Save Client Profile"
            setBackgroundResource(R.drawable.btn_update_primary)
            setTextColor(Color.WHITE)
            isAllCaps = false
        }
        layout.addView(title)
        layout.addView(etName)
        layout.addView(etIp)
        layout.addView(etPin)
        layout.addView(btnSave)

        val dialog = Dialog(this).apply {
            setContentView(scroll)
            window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            window?.setGravity(Gravity.BOTTOM)
            window?.setBackgroundDrawableResource(android.R.color.transparent)
        }
        btnSave.setOnClickListener {
            val ip = etIp.text.toString().trim().removePrefix("http://").removePrefix("https://").trimEnd('/')
            val pin = etPin.text.toString().trim().uppercase()
            if (ip.isBlank() || ip.any { it.isWhitespace() } || !ip.matches(Regex("[A-Za-z0-9.\\-]+"))) {
                Toast.makeText(this, "Enter a valid Host IP or hostname", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (pin.isNotEmpty() && pin.length != 4) {
                Toast.makeText(this, "PIN must be 4 characters (or leave empty)", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            db.saveClientProfile(
                ClientProfile(
                    profileName = etName.text.toString().trim().ifBlank { ip },
                    savedHostIp = ip,
                    savedPort = 8080,
                    savedPin = pin
                )
            )
            dialog.dismiss()
            loadClientProfiles()
        }
        dialog.show()
    }
}
