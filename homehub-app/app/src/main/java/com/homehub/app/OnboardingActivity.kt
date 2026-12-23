package com.homehub.app

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2

class OnboardingActivity : AppCompatActivity() {

    private data class Page(val iconRes: Int, val title: String, val desc: String)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_onboarding)
        DeviceUtils.applySystemBarInsets(this)

        val pages = listOf(
            Page(
                R.drawable.ic_apple_wifi,
                "Wi-Fi & Hotspot Server",
                "Turn one device into a local server and stream its videos, photos, and files to other devices over Wi-Fi or Hotspot — zero internet data used."
            ),
            Page(
                R.drawable.ic_apple_folder,
                "Your Files, Your Control",
                "Only the folder you choose is visible. Set session timers or stop sharing anytime with one tap."
            )
        )

        val pager = findViewById<ViewPager2>(R.id.onboardingPager)
        val dot1 = findViewById<View>(R.id.dotPage1)
        val dot2 = findViewById<View>(R.id.dotPage2)
        val btnNext = findViewById<Button>(R.id.btnOnboardingNext)
        val btnSkip = findViewById<TextView>(R.id.btnOnboardingSkip)

        pager.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val v = LayoutInflater.from(parent.context).inflate(R.layout.item_onboarding_page, parent, false)
                return object : RecyclerView.ViewHolder(v) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val item = pages[position]
                holder.itemView.findViewById<ImageView>(R.id.ivOnboardingIcon).setImageResource(item.iconRes)
                holder.itemView.findViewById<TextView>(R.id.tvOnboardingTitle).text = item.title
                holder.itemView.findViewById<TextView>(R.id.tvOnboardingDesc).text = item.desc
            }

            override fun getItemCount(): Int = pages.size
        }

        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                dot1.setBackgroundResource(if (position == 0) R.drawable.version_pill_bg else R.drawable.card_item_bg)
                dot2.setBackgroundResource(if (position == 1) R.drawable.version_pill_bg else R.drawable.card_item_bg)
                btnNext.text = if (position == pages.lastIndex) "Get Started" else "Next"
            }
        })

        btnSkip.setOnClickListener { completeOnboarding() }
        btnNext.setOnClickListener {
            if (pager.currentItem < pages.lastIndex) {
                pager.currentItem += 1
            } else {
                completeOnboarding()
            }
        }
    }

    private fun completeOnboarding() {
        getSharedPreferences("homehub_prefs", MODE_PRIVATE)
            .edit()
            .putBoolean("onboarding_done", true)
            .apply()
        finish()
    }
}
