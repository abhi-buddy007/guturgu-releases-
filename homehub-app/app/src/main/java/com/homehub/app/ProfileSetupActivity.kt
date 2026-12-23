package com.homehub.app

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

class ProfileSetupActivity : AppCompatActivity() {

    companion object {
        const val PREFS_NAME = "homehub_share_profile"
        const val KEY_USER_NAME = "user_name"
        const val KEY_AVATAR_ID = "selected_avatar_id"

        val AVATAR_RES_LIST = listOf(
            R.drawable.ic_avatar_1,
            R.drawable.ic_avatar_2,
            R.drawable.ic_avatar_3,
            R.drawable.ic_avatar_4,
            R.drawable.ic_avatar_5,
            R.drawable.ic_avatar_6,
            R.drawable.ic_avatar_7,
            R.drawable.ic_avatar_8
        )

        fun hasProfile(context: Context): Boolean {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return !prefs.getString(KEY_USER_NAME, "").isNullOrBlank()
        }

        fun getUserName(context: Context): String {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_USER_NAME, "")
                ?.trim()
                .orEmpty()
        }

        fun getAvatarIndex(context: Context): Int {
            val idx = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getInt(KEY_AVATAR_ID, 0)
            return idx.coerceIn(0, AVATAR_RES_LIST.lastIndex)
        }

        fun getAvatarRes(context: Context): Int {
            return AVATAR_RES_LIST[getAvatarIndex(context)]
        }
    }

    private lateinit var ivSelectedAvatar: ImageView
    private lateinit var etUserName: EditText
    private lateinit var rvAvatars: RecyclerView
    private lateinit var btnSaveProfile: Button

    private var selectedAvatarIndex = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        ModeManager.applyModeTheme(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_profile_setup)

        ivSelectedAvatar = findViewById(R.id.ivSelectedAvatar)
        etUserName = findViewById(R.id.etUserName)
        rvAvatars = findViewById(R.id.rvAvatars)
        btnSaveProfile = findViewById(R.id.btnSaveProfile)

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener {
            setResult(RESULT_CANCELED)
            finish()
        }

        applySafeInsets()

        val savedName = getUserName(this)
        if (savedName.isNotEmpty()) {
            etUserName.setText(savedName)
            etUserName.setSelection(savedName.length)
        }
        selectedAvatarIndex = getAvatarIndex(this)
        ivSelectedAvatar.setImageResource(AVATAR_RES_LIST[selectedAvatarIndex])

        val adapter = AvatarAdapter(AVATAR_RES_LIST, selectedAvatarIndex) { newIndex ->
            selectedAvatarIndex = newIndex
            ivSelectedAvatar.setImageResource(AVATAR_RES_LIST[newIndex])
        }
        rvAvatars.layoutManager = GridLayoutManager(this, 4)
        rvAvatars.adapter = adapter

        btnSaveProfile.setOnClickListener {
            val name = etUserName.text?.toString()?.trim().orEmpty()
            if (name.isEmpty()) {
                IosDialogHelper.show(
                    context = this,
                    title = "Name Required",
                    message = "Please enter your name before saving your profile.",
                    positiveText = "OK"
                )
                return@setOnClickListener
            }

            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_USER_NAME, name)
                .putInt(KEY_AVATAR_ID, selectedAvatarIndex)
                .apply()

            setResult(RESULT_OK)
            finish()
        }
    }

    private fun applySafeInsets() {
        val root = findViewById<View>(R.id.profileSetupRoot)
        val baseSaveMargin = (24 * resources.displayMetrics.density).toInt()

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            root.setPadding(root.paddingLeft, sysBars.top, root.paddingRight, 0)
            (btnSaveProfile.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                val targetBottom = baseSaveMargin + sysBars.bottom
                if (lp.bottomMargin != targetBottom) {
                    lp.bottomMargin = targetBottom
                    btnSaveProfile.layoutParams = lp
                }
            }
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    private class AvatarAdapter(
        private val avatars: List<Int>,
        private var selectedIndex: Int,
        private val onSelected: (Int) -> Unit
    ) : RecyclerView.Adapter<AvatarAdapter.AvatarViewHolder>() {

        inner class AvatarViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val ivAvatar: ImageView = view.findViewById(R.id.ivAvatar)
            val vSelectedRing: View = view.findViewById(R.id.vSelectedRing)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AvatarViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_avatar_option, parent, false)
            return AvatarViewHolder(view)
        }

        override fun onBindViewHolder(holder: AvatarViewHolder, position: Int) {
            holder.ivAvatar.setImageResource(avatars[position])
            holder.vSelectedRing.visibility = if (position == selectedIndex) View.VISIBLE else View.GONE
            holder.itemView.setOnClickListener {
                val oldIndex = selectedIndex
                if (oldIndex == position) return@setOnClickListener
                selectedIndex = position
                notifyItemChanged(oldIndex)
                notifyItemChanged(position)
                onSelected(position)
            }
        }

        override fun getItemCount(): Int = avatars.size
    }
}
