package com.fiko.canlihaberler

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var statusText: TextView
    private lateinit var adapter: NewsAdapter

    private val requestPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            if (isGranted) {
                Toast.makeText(this, "Bildirim izni verildi. Sıcak haberler bildirilecek.", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Bildirim izni reddedildi. Ayarlardan açabilirsiniz.", Toast.LENGTH_LONG).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        NewsWorker.createNotificationChannel(this)
        askNotificationPermission()
        scheduleBackgroundNewsCheck()

        // Koyu Tema Ana Düzen
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0D1117"))
            setPadding(32, 36, 32, 16)
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val titleView = TextView(this).apply {
            text = "🔴 CANLI HABERLER"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F0F6FC"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val testNotifyBtn = Button(this).apply {
            text = "Bildirim Test"
            textSize = 12f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#DA3633"))
                cornerRadius = 20f
            }
            setPadding(24, 10, 24, 10)
            setOnClickListener {
                val sample = adapter.currentItems.firstOrNull() ?: NewsItem(
                    title = "Canlı Haberler Bildirim Sistemi Aktif",
                    summary = "Türkiye'den sıcak gelişmeler arka planda takip ediliyor.",
                    link = "",
                    source = "Canlı Haberler",
                    pubDate = "Şimdi"
                )
                NewsWorker.sendBreakingNewsNotification(this@MainActivity, sample)
            }
        }

        headerRow.addView(titleView)
        headerRow.addView(testNotifyBtn)
        root.addView(headerRow)

        statusText = TextView(this).apply {
            text = "Türkiye gündemi yükleniyor..."
            textSize = 13f
            setTextColor(Color.parseColor("#8B949E"))
            setPadding(0, 8, 0, 20)
        }
        root.addView(statusText)

        adapter = NewsAdapter { item ->
            if (item.link.startsWith("http")) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.link)))
            }
        }

        val recyclerView = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
        }

        swipeRefresh = SwipeRefreshLayout(this).apply {
            setColorSchemeColors(Color.parseColor("#DA3633"))
            setProgressBackgroundColorSchemeColor(Color.parseColor("#161B22"))
            addView(recyclerView)
            setOnRefreshListener { loadNews() }
        }

        root.addView(
            swipeRefresh,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        setContentView(root)
        loadNews()
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun scheduleBackgroundNewsCheck() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val workRequest = PeriodicWorkRequestBuilder<NewsWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "canli_haberler_periodic_sync",
            ExistingPeriodicWorkPolicy.KEEP,
            workRequest
        )
    }

    private fun loadNews() {
        swipeRefresh.isRefreshing = true
        lifecycleScope.launch {
            val news = NewsRepository.fetchLatestNews()
            swipeRefresh.isRefreshing = false
            if (news.isNotEmpty()) {
                adapter.submitList(news)
                statusText.text = "Canlı Akış • ${news.size} sıcak gelişme (Yenilemek için aşağı çekin)"
                getSharedPreferences("canli_haberler_prefs", MODE_PRIVATE)
                    .edit()
                    .putString("last_notified_title", news.first().title)
                    .apply()
            } else {
                statusText.text = "Bağlantı kontrol ediliyor, yenilemek için aşağı çekin."
            }
        }
    }
}

class NewsAdapter(
    private val onClick: (NewsItem) -> Unit
) : RecyclerView.Adapter<NewsAdapter.NewsViewHolder>() {

    var currentItems: List<NewsItem> = emptyList()
        private set

    fun submitList(items: List<NewsItem>) {
        currentItems = items
        notifyDataSetChanged()
    }

    class NewsViewHolder(
        val container: LinearLayout,
        val sourceView: TextView,
        val titleView: TextView,
        val summaryView: TextView
    ) : RecyclerView.ViewHolder(container)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): NewsViewHolder {
        val card = LinearLayout(parent.context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 28, 32, 28)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#161B22"))
                setStroke(2, Color.parseColor("#30363D"))
                cornerRadius = 24f
            }
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(0, 0, 0, 24)
            }
        }

        val sourceTv = TextView(parent.context).apply {
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FF7B72"))
        }

        val titleTv = TextView(parent.context).apply {
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F0F6FC"))
            setPadding(0, 8, 0, 8)
        }

        val summaryTv = TextView(parent.context).apply {
            textSize = 13f
            maxLines = 3
            setTextColor(Color.parseColor("#8B949E"))
        }

        card.addView(sourceTv)
        card.addView(titleTv)
        card.addView(summaryTv)
        return NewsViewHolder(card, sourceTv, titleTv, summaryTv)
    }

    override fun onBindViewHolder(holder: NewsViewHolder, position: Int) {
        val item = currentItems[position]
        holder.sourceView.text = "${item.source.uppercase()}  •  ${item.pubDate.take(22)}"
        holder.titleView.text = item.title
        holder.summaryView.text = item.summary
        holder.container.setOnClickListener { onClick(item) }
    }

    override fun getItemCount(): Int = currentItems.size
}