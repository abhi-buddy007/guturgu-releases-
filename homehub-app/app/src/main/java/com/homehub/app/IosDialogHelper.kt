package com.homehub.app

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

object IosDialogHelper {

    private fun applyCompactWindowWidth(dialog: Dialog, context: Context, maxWidthDp: Int) {
        val dm = context.resources.displayMetrics
        val maxPx = (maxWidthDp * dm.density).toInt()
        val marginPx = (36 * dm.density).toInt()
        val minPx = (220 * dm.density).toInt()
        val widthPx = minOf(dm.widthPixels - marginPx, maxPx).coerceAtLeast(minPx)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
            attributes?.windowAnimations = R.style.DialogScaleAnimation
        }
    }

    fun show(
        context: Context,
        title: String,
        message: String,
        positiveText: String = "OK",
        negativeText: String? = null,
        isDestructive: Boolean = false,
        iconRes: Int = 0,
        cancelable: Boolean = true,
        onPositive: (() -> Unit)? = null,
        onNegative: (() -> Unit)? = null
    ) {
        if (context !is Activity || context.isFinishing || context.isDestroyed) return

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_ios_alert, null)
        dialog.setContentView(view)
        dialog.setCancelable(cancelable)
        applyCompactWindowWidth(dialog, context, maxWidthDp = 310)

        val ivIcon = view.findViewById<ImageView>(R.id.ivIosIcon)
        val tvTitle = view.findViewById<TextView>(R.id.tvIosTitle)
        val tvMessage = view.findViewById<TextView>(R.id.tvIosMessage)
        val btnPositive = view.findViewById<Button>(R.id.btnIosPositive)
        val btnNegative = view.findViewById<Button>(R.id.btnIosNegative)
        val dividerVert = view.findViewById<View>(R.id.dividerIosVertical)

        if (iconRes != 0) {
            ivIcon.setImageResource(iconRes)
            ivIcon.visibility = View.VISIBLE
        } else {
            ivIcon.visibility = View.GONE
        }

        tvTitle.text = title
        tvMessage.text = message

        val accentColor = ModeManager.resolveThemeColor(context, R.attr.modePrimaryLight, Color.parseColor("#9D6BFF"))
        btnPositive.text = positiveText
        btnPositive.setTextColor(if (isDestructive) Color.parseColor("#FF453A") else accentColor)
        btnPositive.setOnClickListener {
            dialog.dismiss()
            onPositive?.invoke()
        }

        if (negativeText != null) {
            btnNegative.visibility = View.VISIBLE
            dividerVert.visibility = View.VISIBLE
            btnNegative.text = negativeText
            btnNegative.setOnClickListener {
                dialog.dismiss()
                onNegative?.invoke()
            }
        } else {
            btnNegative.visibility = View.GONE
            dividerVert.visibility = View.GONE
        }

        dialog.show()
    }

    fun showList(
        context: Context,
        title: String,
        items: Array<String>,
        checkedIndex: Int = -1,
        cancelText: String = "Cancel",
        onCancel: (() -> Unit)? = null,
        onSelected: (Int) -> Unit
    ) {
        if (context !is Activity || context.isFinishing || context.isDestroyed) return

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_ios_list, null)
        dialog.setContentView(view)
        applyCompactWindowWidth(dialog, context, maxWidthDp = 260)

        view.findViewById<TextView>(R.id.tvIosListTitle).text = title
        val container = view.findViewById<LinearLayout>(R.id.iosListContainer)
        val density = context.resources.displayMetrics.density

        items.forEachIndexed { index, label ->
            val row = TextView(context).apply {
                text = if (index == checkedIndex) "$label  ✓" else label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                val accentColor = ModeManager.resolveThemeColor(context, R.attr.modePrimaryLight, Color.parseColor("#9D6BFF"))
                setTextColor(accentColor)
                gravity = Gravity.CENTER
                isFocusable = true
                isClickable = true
                val outValue = TypedValue()
                context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
                setBackgroundResource(outValue.resourceId)
                val vPad = (13 * density).toInt()
                val hPad = (16 * density).toInt()
                setPadding(hPad, vPad, hPad, vPad)
                setOnClickListener {
                    dialog.dismiss()
                    onSelected(index)
                }
            }
            container.addView(row)

            if (index < items.lastIndex) {
                val divider = View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        (0.5f * density).toInt().coerceAtLeast(1)
                    )
                    setBackgroundResource(R.drawable.divider_ios)
                }
                container.addView(divider)
            }
        }

        view.findViewById<Button>(R.id.btnIosListCancel).apply {
            text = cancelText
            setOnClickListener {
                dialog.dismiss()
                onCancel?.invoke()
            }
        }

        dialog.show()
    }

    fun showInput(
        context: Context,
        title: String,
        message: String? = null,
        hint: String = "",
        initialText: String = "",
        positiveText: String = "Create",
        negativeText: String = "Cancel",
        onConfirm: (String) -> Unit
    ) {
        if (context !is Activity || context.isFinishing || context.isDestroyed) return

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_ios_alert, null)
        dialog.setContentView(view)
        applyCompactWindowWidth(dialog, context, maxWidthDp = 260)

        view.findViewById<ImageView>(R.id.ivIosIcon).visibility = View.GONE
        view.findViewById<TextView>(R.id.tvIosTitle).text = title
        val tvMsg = view.findViewById<TextView>(R.id.tvIosMessage)
        if (message.isNullOrBlank()) {
            tvMsg.visibility = View.GONE
        } else {
            tvMsg.visibility = View.VISIBLE
            tvMsg.text = message
        }

        val density = context.resources.displayMetrics.density
        val input = android.widget.EditText(context).apply {
            this.hint = hint
            setText(initialText)
            setSelection(text?.length ?: 0)
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#8892A0"))
            textSize = 15f
            setPadding((14 * density).toInt(), (10 * density).toInt(), (14 * density).toInt(), (10 * density).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 10 * density
                setColor(Color.parseColor("#1E2430"))
                setStroke((1 * density).toInt().coerceAtLeast(1), Color.parseColor("#384152"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins((16 * density).toInt(), (8 * density).toInt(), (16 * density).toInt(), (14 * density).toInt())
            }
        }
        val parent = tvMsg.parent as? ViewGroup
        val idx = parent?.indexOfChild(tvMsg) ?: -1
        if (parent != null && idx >= 0) {
            parent.addView(input, idx + 1)
        }

        val accentColor = ModeManager.resolveThemeColor(context, R.attr.modePrimaryLight, Color.parseColor("#9D6BFF"))
        val btnPositive = view.findViewById<Button>(R.id.btnIosPositive)
        val btnNegative = view.findViewById<Button>(R.id.btnIosNegative)
        val dividerVert = view.findViewById<View>(R.id.dividerIosVertical)

        btnPositive.text = positiveText
        btnPositive.setTextColor(accentColor)
        btnPositive.setOnClickListener {
            val value = input.text?.toString()?.trim().orEmpty()
            dialog.dismiss()
            onConfirm(value)
        }

        btnNegative.visibility = View.VISIBLE
        dividerVert.visibility = View.VISIBLE
        btnNegative.text = negativeText
        btnNegative.setOnClickListener { dialog.dismiss() }

        dialog.show()
    }
}
