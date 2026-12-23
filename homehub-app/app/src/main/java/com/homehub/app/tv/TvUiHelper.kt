package com.homehub.app.tv

import android.content.Context
import android.view.View
import android.widget.HorizontalScrollView
import androidx.recyclerview.widget.RecyclerView
import com.homehub.app.DeviceUtils
import com.homehub.app.R

/**
 * Isolated TV-only UI & D-Pad focus helper.
 * Runs ONLY when DeviceUtils.isTv(context) is true; leaves Phone UI and backend untouched.
 */
object TvUiHelper {

    fun isTv(context: Context): Boolean = DeviceUtils.isTv(context)

    fun configureMainGrid(context: Context, recyclerView: RecyclerView) {
        if (!isTv(context)) return
        recyclerView.clipChildren = false
        recyclerView.clipToPadding = false
        recyclerView.setItemViewCacheSize(6)
    }

    fun configureMainTvChrome(
        context: Context,
        categoryTabs: HorizontalScrollView,
        bottomNavPill: View?,
        btnUploadFab: View?,
        btnTransfersFab: View?,
        showTabs: Boolean
    ) {
        if (!isTv(context)) return
        categoryTabs.visibility = if (showTabs) View.VISIBLE else View.GONE
        bottomNavPill?.visibility = View.GONE
        btnUploadFab?.visibility = View.GONE
        btnTransfersFab?.visibility = View.GONE
    }

    fun focusFirstGridItem(context: Context, recyclerView: RecyclerView, itemCount: Int) {
        if (!isTv(context) || itemCount <= 0) return
        recyclerView.post {
            recyclerView.layoutManager?.findViewByPosition(0)?.requestFocus()
        }
    }

    fun attachCardFocusAnimation(cardView: View) {
        if (!isTv(cardView.context)) return
        cardView.isFocusable = true
        cardView.isFocusableInTouchMode = false
        cardView.setOnFocusChangeListener { view, hasFocus ->
            view.animate().cancel()
            if (hasFocus) {
                view.animate().scaleX(1.07f).scaleY(1.07f).translationZ(20f).setDuration(160).start()
            } else {
                view.animate().scaleX(1.0f).scaleY(1.0f).translationZ(0f).setDuration(160).start()
            }
        }
    }

    fun attachRailItemFocus(railItem: View) {
        if (!isTv(railItem.context)) return
        railItem.isFocusable = true
        railItem.isFocusableInTouchMode = false
        railItem.setOnFocusChangeListener { view, hasFocus ->
            view.animate().cancel()
            if (hasFocus) {
                view.animate().scaleX(1.04f).scaleY(1.04f).setDuration(140).start()
            } else {
                view.animate().scaleX(1.0f).scaleY(1.0f).setDuration(140).start()
            }
        }
    }

    fun configurePlayerForTv(
        context: Context,
        playerView: View,
        btnLock: View,
        btnRotate: View,
        btnPip: View,
        focusableControls: List<View> = emptyList()
    ) {
        if (!isTv(context)) return
        btnLock.visibility = View.GONE
        btnRotate.visibility = View.GONE
        btnPip.visibility = View.GONE
        playerView.isFocusable = true
        playerView.requestFocus()

        focusableControls.forEach { ctrl ->
            ctrl.isFocusable = true
            ctrl.isFocusableInTouchMode = false
            ctrl.setBackgroundResource(R.drawable.bg_tv_player_control_focus)
            ctrl.setOnFocusChangeListener { v, hasFocus ->
                v.animate().cancel()
                if (hasFocus) {
                    v.animate().scaleX(1.15f).scaleY(1.15f).setDuration(140).start()
                    v.alpha = 1.0f
                } else {
                    v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(140).start()
                    v.alpha = 0.85f
                }
            }
        }
    }
}
