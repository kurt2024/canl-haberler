package com.fiko.canlihaberler

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Xml
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

data class NewsItem(
    val title: String,
    val summary: String,
    val link: String,
    val source: String,
    val pubDate: String
)

object NewsRepository {
    private val feeds = listOf(
        "TRT Haber" to "https://www.trthaber.com/sondakika.rss",
        "Anadolu Ajansı" to "https://www.aa.com.tr/tr/rss/default?cat=guncel",
        "NTV Son Dakika" to "https://www.ntv.com.tr/son-dakika.rss"
    )

    suspend fun fetchLatestNews(): List<NewsItem> = withContext(Dispatchers.IO) {
        val allNews = mutableListOf<NewsItem>()
        for ((sourceName, feedUrl) in feeds) {
            try {
                val url = URL(feedUrl)
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Android CanliHaberler)")
                }
                if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                    conn.inputStream.use { stream ->
                        allNews.addAll(parseRss(stream, sourceName))
                    }
                }
                conn.disconnect()
            } catch (_: Exception) {
                // Bir kaynak yanıt vermezse diğer kaynaklardan devam et
            }
        }
        allNews.distinctBy { it.title.trim() }.take(40)
    }

    private fun parseRss(inputStream: InputStream, sourceName: String): List<NewsItem> {
        val items = mutableListOf<NewsItem>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(inputStream, null)

        var insideItem = false
        var title = ""
        var description = ""
        var link = ""
        var pubDate = ""

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            val tagName = parser.name
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    if (tagName.equals("item", ignoreCase = true)) {
                        insideItem = true
                        title = ""
                        description = ""
                        link = ""
                        pubDate = ""
                    } else if (insideItem) {
                        when {
                            tagName.equals("title", ignoreCase = true) -> title = parser.nextText().trim()
                            tagName.equals("description", ignoreCase = true) -> {
                                description = parser.nextText()
                                    .replace(Regex("<[^>]*>"), "")
                                    .replace("&quot;", "\"")
                                    .replace("&amp;", "&")
                                    .replace("&#39;", "'")
                                    .trim()
                            }
                            tagName.equals("link", ignoreCase = true) -> link = parser.nextText().trim()
                            tagName.equals("pubDate", ignoreCase = true) -> pubDate = parser.nextText().trim()
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (tagName.equals("item", ignoreCase = true) && insideItem) {
                        if (title.isNotBlank()) {
                            items.add(
                                NewsItem(
                                    title = title,
                                    summary = description.ifBlank { "Detaylar için habere dokunun." },
                                    link = link,
                                    source = sourceName,
                                    pubDate = pubDate
                                )
                            )
                        }
                        insideItem = false
                    }
                }
            }
            eventType = parser.next()
        }
        return items
    }
}

class NewsWorker(
    private val context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    companion object {
        const val CHANNEL_ID = "canli_haberler_channel"
        private const val PREFS_NAME = "canli_haberler_prefs"
        private const val KEY_LAST_TITLE = "last_notified_title"

        fun createNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Canlı Son Dakika Haberleri",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Türkiye'den sıcak gelişmeler ve son dakika bildirimleri"
                    enableVibration(true)
                }
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.createNotificationChannel(channel)
            }
        }

        fun sendBreakingNewsNotification(context: Context, news: NewsItem) {
            createNotificationChannel(context)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (ActivityCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    return
                }
            }

            val intent = if (news.link.startsWith("http")) {
                Intent(Intent.ACTION_VIEW, Uri.parse(news.link))
            } else {
                Intent(context, MainActivity::class.java)
            }

            val pendingIntent = PendingIntent.getActivity(
                context,
                news.title.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("🔴 ${news.source}")
                .setContentText(news.title)
                .setStyle(NotificationCompat.BigTextStyle().bigText("${news.title}\n\n${news.summary}"))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            NotificationManagerCompat.from(context).notify(System.currentTimeMillis().toInt(), notification)
        }
    }

    override suspend fun doWork(): Result {
        val newsList = NewsRepository.fetchLatestNews()
        val latest = newsList.firstOrNull() ?: return Result.retry()

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastNotifiedTitle = prefs.getString(KEY_LAST_TITLE, null)

        if (lastNotifiedTitle != latest.title) {
            prefs.edit().putString(KEY_LAST_TITLE, latest.title).apply()
            sendBreakingNewsNotification(context, latest)
        }

        return Result.success()
    }
}