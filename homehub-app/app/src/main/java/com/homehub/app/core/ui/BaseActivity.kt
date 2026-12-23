package com.homehub.app.core.ui

import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import com.homehub.app.DeviceUtils

/**
 * Base [AppCompatActivity] for new feature screens.
 *
 * Automatically applies system bar / display cutout insets to prevent top bar overlap
 * and provides shared UI lifecycle hooks.
 */
abstract class BaseActivity : AppCompatActivity() {

    override fun setContentView(layoutResID: Int) {
        super.setContentView(layoutResID)
        DeviceUtils.applySystemBarInsets(this)
    }

    override fun setContentView(view: View?) {
        super.setContentView(view)
        DeviceUtils.applySystemBarInsets(this)
    }

    override fun setContentView(view: View?, params: ViewGroup.LayoutParams?) {
        super.setContentView(view, params)
        DeviceUtils.applySystemBarInsets(this)
    }

    /**
     * Override to initialize views and listeners after [setContentView].
     */
    protected open fun setupUi() {}

    /**
     * Override to attach [androidx.lifecycle.LiveData] observers.
     */
    protected open fun observeState() {}
}
