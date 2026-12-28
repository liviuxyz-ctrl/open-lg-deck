package dev.openlg.deck.protocol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit

data class TvEpgProgram(
    val id: String,
    val title: String,
    val description: String = "",
    val genre: String = "",
    val startClock: String = "",
    val endClock: String = "",
    val durationMin: Int? = null,
    val elapsedMin: Int = 0,
    val remainingMin: Int? = null,
    val isLive: Boolean = false,
    val isPast: Boolean = false,
    val progressPct: Int = 0
)

data class TvEpgPayload(
    val channel: TvCurrentChannel = TvCurrentChannel(),
    val programs: List<TvEpgProgram> = emptyList()
)

data class EpgMovieInfo(
    val title: String,
    val lang: String = "en",
    val description: String = "",
    val extract: String = "",
    val wikiUrl: String = "",
    val imdbId: String? = null,
    val imdbUrl: String = ""
)

data class ChannelCategoryOption(val id: String, val label: String)

val CHANNEL_CATEGORIES = listOf(
    ChannelCategoryOption("all", "All"),
    ChannelCategoryOption("sports", "Sports"),
    ChannelCategoryOption("movies", "Movies"),
    ChannelCategoryOption("news", "News"),
    ChannelCategoryOption("docs", "Docs"),
    ChannelCategoryOption("kids", "Kids"),
    ChannelCategoryOption("music", "Music")
)

private val HD_NAME_REGEX = Regex("\\b(hd|fhd|4k|uhd)\\b", RegexOption.IGNORE_CASE)
private val BASE_STRIP_REGEX = Regex("\\b(uhd|4k|fhd|full\\s*hd|hd|sd)\\b", RegexOption.IGNORE_CASE)
private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")

private val CAT_SPORTS = Regex("(sport|eurosport|prima sport|digi sport|arena|fight|golf|motor)")
private val CAT_MOVIES = Regex("(hbo|cinemax|film|axn|amc|diva|epic drama|comedy|warner|tnt|pro cinema|paramount|fx|movie|cinema)")
private val CAT_NEWS = Regex("(news|digi 24|digi24|cnn|bbc|euronews|romania tv|antena 3|realitatea|b1|tvr info|bloomberg|cnbc|france 24)")
private val CAT_DOCS = Regex("(discovery|nat geo|national geographic|history|viasat|animal|bbc earth|digi world|digi life|digi animal|travel|docu|science)")
private val CAT_KIDS = Regex("(cartoon|nickelodeon|nick |disney|minimax|jimjam|boomerang|duck|baby|kids|trala)")
private val CAT_MUSIC = Regex("(mtv|kiss|utv|zu tv|magic tv|hit music|mezzo|music|rock|vh1|radio)")

object ChannelEpgHelper {
    private val wikiHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    fun isChannelHd(ch: TvChannel): Boolean =
        ch.hd || ch.serviceType == 25 || HD_NAME_REGEX.containsMatchIn(ch.name)

    fun normalizeBaseName(name: String): String =
        name.lowercase(Locale.US)
            .replace(BASE_STRIP_REGEX, "")
            .replace(NON_ALNUM_REGEX, " ")
            .trim()

    fun classifyCategory(ch: TvChannel): String {
        val n = ch.name.lowercase(Locale.US)
        return when {
            CAT_SPORTS.containsMatchIn(n) -> "sports"
            CAT_MOVIES.containsMatchIn(n) -> "movies"
            CAT_NEWS.containsMatchIn(n) -> "news"
            CAT_DOCS.containsMatchIn(n) -> "docs"
            CAT_KIDS.containsMatchIn(n) -> "kids"
            CAT_MUSIC.containsMatchIn(n) -> "music"
            else -> "general"
        }
    }

    data class FilteredChannelsResult(
        val channels: List<TvChannel>,
        val hiddenDupes: Int,
        val hiddenAdult: Int
    )

    fun filterChannels(
        all: List<TvChannel>,
        query: String,
        dedupeHd: Boolean,
        hideAdult: Boolean,
        hideRadio: Boolean,
        category: String
    ): FilteredChannelsResult {
        var pool = all
        var hiddenAdult = 0
        if (hideAdult) {
            pool = pool.filter { ch ->
                if (ch.adult || ch.locked) {
                    hiddenAdult++
                    false
                } else true
            }
        }
        if (hideRadio) {
            pool = pool.filterNot { it.radio }
        }
        var hiddenDupes = 0
        if (dedupeHd) {
            val hdBases = pool.filter(::isChannelHd)
                .map { normalizeBaseName(it.name) }
                .filter { it.isNotBlank() }
                .toSet()
            pool = pool.filter { ch ->
                if (isChannelHd(ch)) return@filter true
                val base = normalizeBaseName(ch.name)
                if (base.isNotBlank() && base in hdBases) {
                    hiddenDupes++
                    false
                } else true
            }
        }
        if (category != "all") {
            pool = pool.filter { classifyCategory(it) == category }
        }
        val q = query.trim().lowercase(Locale.US)
        val finalList = if (q.isBlank()) {
            pool
        } else {
            pool.filter { "${it.number} ${it.name} ${it.type}".lowercase(Locale.US).contains(q) }
        }
        return FilteredChannelsResult(finalList, hiddenDupes, hiddenAdult)
    }

    private fun parseLgTimeMs(str: String?): Long? {
        val parts = str?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: return null
        if (parts.size < 6) return null
        val cal = Calendar.getInstance()
        cal.set(Calendar.YEAR, parts[0])
        cal.set(Calendar.MONTH, parts[1] - 1)
        cal.set(Calendar.DAY_OF_MONTH, parts[2])
        cal.set(Calendar.HOUR_OF_DAY, parts[3])
        cal.set(Calendar.MINUTE, parts[4])
        cal.set(Calendar.SECOND, parts[5])
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun formatClock(ms: Long?): String {
        if (ms == null) return ""
        val cal = Calendar.getInstance().apply { timeInMillis = ms }
        return String.format(Locale.US, "%02d:%02d", cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
    }

    fun parseEpg(current: TvCurrentChannel, rawEpg: JSONObject): TvEpgPayload {
        val nowMs = System.currentTimeMillis()
        val chObj = rawEpg.optJSONObject("channel") ?: JSONObject()
        val enrichedChannel = current.copy(
            number = current.number.ifBlank { chObj.optString("channelNumber") },
            name = current.name.ifBlank { chObj.optString("channelName") },
            type = current.type.ifBlank { chObj.optString("channelType") },
            frequencyKhz = if (chObj.has("Frequency")) chObj.optLong("Frequency") else current.frequencyKhz,
            physicalNumber = current.physicalNumber ?: if (chObj.has("physicalNumber")) chObj.optInt("physicalNumber") else null,
            tsid = if (chObj.has("TSID")) chObj.optInt("TSID") else null,
            svcid = if (chObj.has("SVCID")) chObj.optInt("SVCID") else null,
            onid = if (chObj.has("ONID")) chObj.optInt("ONID") else null,
            isScrambled = current.isScrambled || chObj.optBoolean("scrambled", false),
            isDescrambled = current.isDescrambled || chObj.optBoolean("descrambled", false)
        )

        val arr = rawEpg.optJSONArray("programList") ?: JSONArray()
        val programs = List(arr.length()) { i ->
            val pr = arr.getJSONObject(i)
            val startMs = parseLgTimeMs(pr.optString("localStartTime").ifBlank { pr.optString("startTime") })
            val endMs = parseLgTimeMs(pr.optString("localEndTime").ifBlank { pr.optString("endTime") })
            val isLive = startMs != null && endMs != null && nowMs in startMs until endMs
            val isPast = endMs != null && nowMs >= endMs
            val progressPct = if (isLive && endMs > startMs) {
                (((nowMs - startMs).toDouble() / (endMs - startMs).toDouble()) * 100.0).toInt().coerceIn(0, 100)
            } else 0
            val durSec = pr.optLong("duration", 0L)
            val durationMin = when {
                durSec > 0 -> (durSec / 60L).toInt()
                startMs != null && endMs != null -> ((endMs - startMs) / 60_000L).toInt()
                else -> null
            }
            val elapsedMin = if (isLive) ((nowMs - startMs) / 60_000L).toInt().coerceAtLeast(0) else 0
            val remainingMin = if (isLive) ((endMs - nowMs) / 60_000L).toInt().coerceAtLeast(0) else null
            TvEpgProgram(
                id = pr.optString("programId"),
                title = pr.optString("programName").ifBlank { "Untitled" },
                description = pr.optString("description"),
                genre = pr.optString("genre"),
                startClock = formatClock(startMs),
                endClock = formatClock(endMs),
                durationMin = durationMin,
                elapsedMin = elapsedMin,
                remainingMin = remainingMin,
                isLive = isLive,
                isPast = isPast,
                progressPct = progressPct
            )
        }
        return TvEpgPayload(enrichedChannel, programs)
    }

    /**
     * 🎬 Zero-key Movie/Show Synopsis & Exact IMDb `tt...` Lookup (Wikipedia + Wikidata P345).
     */
    suspend fun lookupMovieInfo(rawTitle: String): EpgMovieInfo = withContext(Dispatchers.IO) {
        val clean = rawTitle.trim()
        val fallbackImdb = "https://www.imdb.com/find/?q=${URLEncoder.encode(clean, "UTF-8")}"
        if (clean.isBlank()) return@withContext EpgMovieInfo(title = clean, imdbUrl = fallbackImdb)

        fun getJson(url: String): JSONObject? = runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "OpenLGDeck/0.2 (Android LAN TV Remote)")
                .build()
            wikiHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching null
                JSONObject(res.body?.string().orEmpty())
            }
        }.getOrNull()

        fun fetchImdbFromWikidata(qid: String?): Pair<String, String>? {
            if (qid.isNullOrBlank()) return null
            val wd = getJson("https://www.wikidata.org/wiki/Special:EntityData/${URLEncoder.encode(qid, "UTF-8")}.json")
                ?: return null
            val imdbId = wd.optJSONObject("entities")
                ?.optJSONObject(qid)
                ?.optJSONObject("claims")
                ?.optJSONArray("P345")
                ?.optJSONObject(0)
                ?.optJSONObject("mainsnak")
                ?.optJSONObject("datavalue")
                ?.optString("value")
                .orEmpty()
            return if (imdbId.isNotBlank()) imdbId to "https://www.imdb.com/title/$imdbId/" else null
        }

        fun lookupWiki(lang: String): EpgMovieInfo? {
            val queries = listOf("$clean film", clean)
            for (q in queries) {
                val searchUrl = "https://$lang.wikipedia.org/w/api.php?action=query&list=search&srsearch=${URLEncoder.encode(q, "UTF-8")}&srlimit=5&format=json"
                val hits = getJson(searchUrl)?.optJSONObject("query")?.optJSONArray("search") ?: continue
                for (i in 0 until hits.length()) {
                    val hitTitle = hits.optJSONObject(i)?.optString("title").orEmpty()
                    if (hitTitle.isBlank()) continue
                    val sum = getJson("https://$lang.wikipedia.org/api/rest_v1/page/summary/${URLEncoder.encode(hitTitle, "UTF-8").replace("+", "%20")}")
                        ?: continue
                    val extract = sum.optString("extract")
                    val desc = sum.optString("description")
                    val type = sum.optString("type")
                    if (extract.isBlank() || type == "disambiguation" ||
                        desc.contains("dezambiguizare", true) || desc.contains("disambiguation", true)
                    ) {
                        continue
                    }
                    val imdb = fetchImdbFromWikidata(sum.optString("wikibase_item"))
                    val pageUrl = sum.optJSONObject("content_urls")?.optJSONObject("desktop")?.optString("page").orEmpty()
                    return EpgMovieInfo(
                        title = sum.optString("title").ifBlank { hitTitle },
                        lang = lang,
                        description = desc,
                        extract = extract,
                        wikiUrl = pageUrl,
                        imdbId = imdb?.first,
                        imdbUrl = imdb?.second ?: fallbackImdb
                    )
                }
            }
            return null
        }

        lookupWiki("ro") ?: lookupWiki("en") ?: EpgMovieInfo(
            title = clean,
            lang = "en",
            description = "Direct IMDb search",
            extract = "No Wikipedia article matched — jump straight to IMDb search below.",
            imdbUrl = fallbackImdb
        )
    }
}
