package com.aether.home.data.content

import android.util.Xml
import androidx.core.text.HtmlCompat
import com.aether.home.data.SettingsRepository
import com.aether.home.data.network.ConnectivityMonitor
import com.aether.home.data.network.HttpClient
import com.aether.home.data.network.NetResult
import com.aether.home.data.network.NetworkError
import com.aether.home.data.network.RemoteData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader

data class Headline(val title: String, val published: String?)

/** Nachrichten per RSS (Quelle konfigurierbar). Parser ist im Android-SDK enthalten – keine Library nötig. */
class NewsRepository(
    private val http: HttpClient,
    private val connectivity: ConnectivityMonitor,
    private val settings: SettingsRepository,
) {
    private val _state = MutableStateFlow(RemoteData<List<Headline>>())
    val state: StateFlow<RemoteData<List<Headline>>> = _state.asStateFlow()
    private val mutex = Mutex()

    suspend fun refresh(maxAgeMs: Long = 0, force: Boolean = false) = mutex.withLock {
        val current = _state.value
        if (!force && current.data != null && System.currentTimeMillis() - current.fetchedAtMs < maxAgeMs) return@withLock
        if (!connectivity.currentlyOnline()) {
            _state.value = current.copy(loading = false, error = NetworkError.OFFLINE)
            return@withLock
        }
        _state.value = current.copy(loading = true)
        val url = settings.settings.first().newsFeedUrl
        _state.value = when (val r = http.getText(url)) {
            is NetResult.Ok -> runCatching { parse(r.value) }.fold(
                onSuccess = { RemoteData(it, System.currentTimeMillis()) },
                onFailure = { current.copy(loading = false, error = NetworkError.PARSE) },
            )
            is NetResult.Err -> current.copy(loading = false, error = r.error)
        }
    }

    private fun parse(xml: String, max: Int = 8): List<Headline> {
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(StringReader(xml))
        }
        val out = mutableListOf<Headline>()
        var inItem = false
        var title: String? = null
        var date: String? = null
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT && out.size < max) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "item", "entry" -> { inItem = true; title = null; date = null }
                    "title" -> if (inItem) title = parser.nextText()
                    "pubDate", "updated" -> if (inItem) date = parser.nextText()
                }
                XmlPullParser.END_TAG -> if (parser.name == "item" || parser.name == "entry") {
                    inItem = false
                    title?.let { t ->
                        val clean = HtmlCompat.fromHtml(t, HtmlCompat.FROM_HTML_MODE_LEGACY).toString().trim()
                        if (clean.isNotEmpty()) out += Headline(clean, date)
                    }
                }
            }
            event = parser.next()
        }
        return out
    }
}
