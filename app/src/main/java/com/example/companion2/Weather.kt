package com.example.companion2

import android.util.Log
import java.net.URLEncoder
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.roundToInt
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

// Météo : dans les yeux pendant quelques secondes (une teinte plus un peu de pluie, de neige, de soleil ou d'étoiles
// à l'intérieur des anneaux), et en mots lorsque tu demandes (« quel temps fait-il ? », « pleuvra-t-il
// demain ? »). Utilise Open-Meteo (gratuit, sans clé, sans compte). Seul le nom de ta ville est envoyé, et
// seulement sa position approximative ensuite, jamais la localisation de ton téléphone.
class Weather(private val settings: Settings) {
    @Volatile var kind = ""        // clair, nuageux, brouillard, pluie, neige, orage ("" = inconnu pour l'instant)
        private set
    @Volatile var isDay = true
        private set
    @Volatile var celsius = 0f
        private set
    @Volatile var shownAt = 0L     // quand elle est apparue pour la dernière fois dans les yeux
        private set
    @Volatile var status = ""      // affiché dans les paramètres
        private set
    @Volatile private var busy = false

    // La grande vue météo « zoomée » (une icône dans un œil, la température dans l'autre),
    // affichée pendant qu'Orbit en parle. viewAt = quand elle a été demandée (0 = affichage désactivé).
    @Volatile var viewAt = 0L
        private set
    @Volatile var viewKind = ""
        private set
    @Volatile var viewDay = true
        private set
    @Volatile var viewNow = 0.0      // °C (grand nombre ; NaN pour un autre jour ou la semaine : pas de "maintenant")
        private set
    @Volatile var viewLabel = ""     // affiché au-dessus des chiffres pour un autre jour (« SAMEDI », « CETTE SEMAINE »)
        private set
    @Volatile var viewHigh = 0.0     // °C
        private set
    @Volatile var viewLow = 0.0      // °C
        private set
    private var lastAsked = ""        // ce qui a été demandé en dernier, et quand, pour ne pas le dire deux fois
    private var lastAskedAt = 0L

    // La vue est terminée (Orbit a fini d'en parler)
    fun endView() {
        viewAt = 0L
    }
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    // Récupère la météo actuelle (sur un thread d'arrière-plan), puis l'affiche dans les yeux
    fun show() {
        if (busy) return
        busy = true
        status = "Vérification de la météo…"
        thread(name = "weather") {
            try {
                val now = forecast().getJSONObject("current")
                setLook(now.optInt("weather_code", 0), now.optInt("is_day", 1) == 1)
                celsius = now.optDouble("temperature_2m", 0.0).toFloat()
                shownAt = System.currentTimeMillis()
                status = "${describe(kind, isDay)}, ${temp(celsius.toDouble())}"
            } catch (e: Exception) {
                Log.w("Orbit", "Météo échouée", e)
                status = "Impossible d'obtenir la météo : ${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy = false
            }
        }
    }

    // Intensité de l'affichage en ce moment : fondu entrant, maintient pendant 10 secondes, fondu sortant (0..1)
    fun strength(now: Long): Float {
        val t = (now - shownAt) / 1000f
        if (shownAt == 0L || t > 11f) return 0f
        return minOf(t / 0.8f, (11f - t) / 1.2f, 1f).coerceAtLeast(0f)
    }

    // ---- Pour la conversation ----

    // « Où es-tu ? » : trouve la ville, l'enregistre et énonce ce qui a été trouvé (pour que Gemini
    // confirme). Attend sur internet, donc appeler depuis un thread d'arrière-plan.
    fun setTown(town: String): String {
        val place = findPlace(town) ?: return "Impossible de trouver « $town ». Demande-lui le nom de la ville ainsi que le pays ou l'état."
        settings.weatherTown = town.trim()
        settings.weatherSpot = "${town.trim()}|${place.second}|${place.third}"
        return "Emplacement enregistré : ${place.first}. Utilise-le pour la météo à partir de maintenant."
    }

    // La météo dont Gemini doit parler, et la grande vue météo dans les yeux. `wanted` : "now",
    // "today", "tomorrow", un jour de la semaine (« samedi »), une date (« 2026-11-01 ») ou "week".
    // Ce qu'il dit correspond exactement à ce que les yeux affichent. Attend sur internet : appeler depuis un
    // thread d'arrière-plan.
    fun report(wanted: String): String {
        if (settings.weatherTown.isBlank()) {
            return "Tu ne sais pas encore où elle se trouve. Demande-lui dans quelle ville elle est, puis appelle set_location."
        }
        // Demandé la même chose à nouveau en moins d'une demi-minute (ou appelé deux fois) : ne pas le dire deux fois
        val now = System.currentTimeMillis()
        val asked = wanted.trim().lowercase().let {
            if (it in listOf("today", "aujourd'hui", "aujourdhui") || it.isEmpty()) "now" else it
        }
        if (asked == lastAsked && now - lastAskedAt < 30_000) {
            return "Tu viens juste de le lui dire. Ne le répète pas ; ne dis plus rien sur la météo."
        }
        val data = try {
            forecast()
        } catch (e: Exception) {
            Log.w("Orbit", "Rapport météo échoué", e)
            return "Impossible d'obtenir la météo pour l'instant (${e.message}). Dis-le brièvement, une seule fois."
        }
        lastAsked = asked
        lastAskedAt = now
        val current = data.getJSONObject("current")
        val hourly = data.getJSONObject("hourly")
        val daily = data.getJSONObject("daily")
        val unit = if (settings.tempUnit == "F") "°F" else "°C"
        celsius = current.optDouble("temperature_2m", 0.0).toFloat()
        val times = hourly.getJSONArray("time")
        val temps = hourly.getJSONArray("temperature_2m")
        val days = daily.getJSONArray("time")
        val codes = daily.getJSONArray("weather_code")
        val rain = daily.getJSONArray("precipitation_probability_max")
        // « Aujourd'hui » selon la prévision (la date de la ville, pas celle du téléphone)
        val today = LocalDate.parse(days.getString(0))
        fun dayName(date: LocalDate) = when (date) {
            today -> "aujourd'hui"
            today.plusDays(1) -> "demain"
            else -> date.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.FRENCH)
        }
        // Les heures la plus chaude et la plus froide parmi `hours`, avec approximativement quand
        fun highLow(hours: List<Int>): Pair<Int, Int>? {
            if (hours.isEmpty()) return null
            return (hours.maxByOrNull { temps.optDouble(it) } ?: hours[0]) to (hours.minByOrNull { temps.optDouble(it) } ?: hours[0])
        }
        fun whenIs(i: Int, onDay: LocalDate?): String {
            val stamp = times.getString(i)
            val hour = stamp.substringAfter('T').substringBefore(':').toInt()
            val date = LocalDate.parse(stamp.substringBefore('T'))
            val day = if (onDay == null && date != today) " ${dayName(date)}" else ""
            return "vers ${hourLabel(hour)}$day"
        }
        val text = StringBuilder("Météo à ${settings.weatherTown}, températures en $unit. ")

        // Quel jour a été demandé (null = maintenant et les 24 heures suivantes, ou la semaine)
        val frenchDays = mapOf(
            "lundi" to java.time.DayOfWeek.MONDAY,
            "mardi" to java.time.DayOfWeek.TUESDAY,
            "mercredi" to java.time.DayOfWeek.WEDNESDAY,
            "jeudi" to java.time.DayOfWeek.THURSDAY,
            "vendredi" to java.time.DayOfWeek.FRIDAY,
            "samedi" to java.time.DayOfWeek.SATURDAY,
            "dimanche" to java.time.DayOfWeek.SUNDAY
        )
        val day: LocalDate? = when (asked) {
            "now", "maintenant", "aujourd'hui", "week", "semaine", "cette semaine" -> null
            "tomorrow", "demain" -> today.plusDays(1)
            "weekend", "this weekend", "week-end", "ce week-end" ->
                (0L..6L).map { today.plusDays(it) }.first { it.dayOfWeek == java.time.DayOfWeek.SATURDAY }
            else -> runCatching { LocalDate.parse(asked) }.getOrNull()
                ?: (frenchDays[asked] ?: java.time.DayOfWeek.values().firstOrNull { it.name.lowercase() == asked })?.let { weekday ->
                    (0L..6L).map { today.plusDays(it) }.first { it.dayOfWeek == weekday }
                }
        }?.takeIf { it != today }
        val index = if (day == null) 0 else (0 until days.length()).firstOrNull { days.getString(it) == day.toString() }
        if (index == null) {
            return "Les prévisions ne vont que jusqu'à 7 jours à l'avance, tu ne peux donc pas lui parler de ce jour-là. Dis-le brièvement."
        }

        when {
            asked in listOf("week", "semaine", "cette semaine") -> {
                text.append("Maintenant : ${temp(current.optDouble("temperature_2m"))}, ${describe(kindOf(current.optInt("weather_code")), current.optInt("is_day", 1) == 1).lowercase()}. Prochains jours : ")
                for (i in 0 until days.length()) {
                    text.append(
                        "${dayName(LocalDate.parse(days.getString(i)))} ${describe(kindOf(codes.optInt(i)), true).lowercase()} " +
                            "max ${temp(daily.getJSONArray("temperature_2m_max").optDouble(i))} min ${temp(daily.getJSONArray("temperature_2m_min").optDouble(i))}, " +
                            "risque de pluie ${rain.optInt(i)}% ; "
                    )
                }
                text.append(
                    "Dis-le UNE SEULE FOIS en deux ou trois phrases courtes : la tendance générale de la semaine et les jours remarquables. " +
                        "Ne liste pas chaque jour. Les températures maximales et minimales de la semaine s'affichent dans tes yeux."
                )
                // Les yeux : la météo la plus fréquente de la semaine, son maximum le plus élevé et son minimum le plus bas
                val kinds = (0 until days.length()).map { kindOf(codes.optInt(it)) }
                viewKind = kinds.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: "cloudy"
                viewDay = true
                viewLabel = "CETTE SEMAINE"
                viewNow = Double.NaN
                viewHigh = (0 until days.length()).maxOf { daily.getJSONArray("temperature_2m_max").optDouble(it) }
                viewLow = (0 until days.length()).minOf { daily.getJSONArray("temperature_2m_min").optDouble(it) }
            }
            day == null -> {
                // Maintenant, et les 24 heures suivantes
                val nowTime = current.optString("time")
                val start = (0 until times.length()).firstOrNull { times.getString(it) >= nowTime } ?: 0
                val (hi, lo) = highLow((start until minOf(start + 24, times.length())).toList()) ?: (start to start)
                val nowKind = kindOf(current.optInt("weather_code"))
                val isDayNow = current.optInt("is_day", 1) == 1
                text.append(
                    "Maintenant : ${temp(current.optDouble("temperature_2m"))} et ${describe(nowKind, isDayNow).lowercase()}, " +
                        "vent ${speed(current.optDouble("wind_speed_10m"))}. Prochaines 24 heures : max ${temp(temps.optDouble(hi))} ${whenIs(hi, null)}, " +
                        "min ${temp(temps.optDouble(lo))} ${whenIs(lo, null)}, risque de pluie ${rain.optInt(0)}%. " +
                        "Dis-le UNE SEULE FOIS, en une ou deux phrases courtes : le temps actuel, puis les températures max et min avec à peu près quand. " +
                        "Ne répète rien, ne liste pas les heures. Les températures s'affichent dans tes yeux pendant que tu parles."
                )
                viewKind = nowKind
                viewDay = isDayNow
                viewLabel = ""
                viewNow = current.optDouble("temperature_2m")
                viewHigh = temps.optDouble(hi)
                viewLow = temps.optDouble(lo)
            }
            else -> {
                // Un jour à l'avance (demain, un jour de la semaine, une date) : ce jour uniquement
                val name = dayName(day)
                val hours = (0 until times.length()).filter { times.getString(it).startsWith(day.toString()) }
                val (hi, lo) = highLow(hours) ?: return "Pas de prévisions horaires pour $name. Dis-le brièvement."
                val kind = kindOf(codes.optInt(index))
                text.append(
                    "${name.replaceFirstChar { it.uppercase() }} (${day}) : ${describe(kind, true).lowercase()}, " +
                        "max ${temp(temps.optDouble(hi))} ${whenIs(hi, day)}, min ${temp(temps.optDouble(lo))} ${whenIs(lo, day)}, " +
                        "risque de pluie ${rain.optInt(index)}%. " +
                        "Dis-le UNE SEULE FOIS, en une ou deux phrases courtes : la météo de $name, puis le max et le min avec à peu près quand. " +
                        "Parle uniquement de $name, pas d'aujourd'hui. Ne répète rien. La météo de $name s'affiche dans tes yeux."
                )
                viewKind = kind
                viewDay = true
                viewLabel = name.uppercase()
                viewNow = Double.NaN
                viewHigh = temps.optDouble(hi)
                viewLow = temps.optDouble(lo)
            }
        }
        kind = viewKind
        isDay = viewDay
        viewAt = System.currentTimeMillis()
        status = "${describe(kind, isDay)}, ${temp(celsius.toDouble())}"
        return text.toString()
    }

    // Une température sous forme de nombre brut avec un signe de degré (« 14° »)
    fun deg(c: Double): String = if (settings.tempUnit == "F") "${(c * 9 / 5 + 32).roundToInt()}°" else "${c.roundToInt()}°"

    // ---- En coulisses ----

    private fun setLook(code: Int, day: Boolean) {
        kind = kindOf(code)
        isDay = day
    }

    // Codes météo de l'Organisation Météorologique Mondiale → les apparences que les yeux peuvent afficher
    private fun kindOf(code: Int) = when (code) {
        0, 1 -> "clear"
        2, 3 -> "cloudy"
        45, 48 -> "fog"
        in 51..67, in 80..82 -> "rain"
        in 71..77, 85, 86 -> "snow"
        in 95..99 -> "storm"
        else -> "cloudy"
    }

    private fun describe(kind: String, day: Boolean) = when (kind) {
        "clear" -> if (day) "Ensoleillé" else "Dégagé"
        "cloudy" -> "Nuageux"
        "fog" -> "Brouillard"
        "rain" -> "Pluie"
        "snow" -> "Neige"
        "storm" -> "Orages"
        else -> "Inconnu"
    }

    // Une température dans les unités choisies, ex. « 14°C » ou « 57°F »
    fun temp(c: Double): String =
        if (settings.tempUnit == "F") "${(c * 9 / 5 + 32).roundToInt()}°F" else "${c.roundToInt()}°C"

    private fun speed(kmh: Double): String =
        if (settings.tempUnit == "F") "${(kmh / 1.609).roundToInt()} mph" else "${kmh.roundToInt()} km/h"

    // Météo actuelle plus prévisions horaires et journalières, toujours récupérées en °C (converties pour l'affichage)
    private fun forecast(): JSONObject {
        val spot = spot()
        return get(
            "https://api.open-meteo.com/v1/forecast?latitude=${spot.first}&longitude=${spot.second}" +
                "&current=temperature_2m,apparent_temperature,weather_code,is_day,wind_speed_10m" +
                "&hourly=temperature_2m,weather_code,precipitation_probability" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
                "&timezone=auto&forecast_days=7"
        )
    }

    // Où se trouve la ville (recherchée une fois, jusqu'à ce que la ville change)
    private fun spot(): Pair<String, String> {
        val town = settings.weatherTown.trim()
        if (town.isEmpty()) throw IllegalStateException("entre d'abord ta ville")
        val saved = settings.weatherSpot.split('|')
        if (saved.size == 3 && saved[0] == town) return saved[1] to saved[2]
        val place = findPlace(town) ?: throw IllegalStateException("impossible de trouver « $town »")
        settings.weatherSpot = "$town|${place.second}|${place.third}"
        return place.second to place.third
    }

    // « Portland, Maine » → (« Portland, Maine, United States », latitude, longitude). Utilise les
    // mots après la virgule pour choisir entre des lieux portant le même nom.
    private fun findPlace(town: String): Triple<String, String, String>? {
        val name = URLEncoder.encode(town.substringBefore(',').trim(), "UTF-8")
        val hint = town.substringAfter(',', "").trim().lowercase()
        val results = get("https://geocoding-api.open-meteo.com/v1/search?name=$name&count=10")
            .optJSONArray("results") ?: JSONArray()
        val list = (0 until results.length()).map { results.getJSONObject(it) }
        val best = list.firstOrNull { r ->
            hint.isNotEmpty() && listOf("admin1", "country", "country_code").any {
                r.optString(it).lowercase().startsWith(hint)
            }
        } ?: (if (hint.isNotEmpty()) list.firstOrNull { r ->
            listOf("admin1", "country", "country_code").any {
                r.optString(it).lowercase().contains(hint)
            }
        } else null) ?: list.firstOrNull() ?: return null
        val label = listOf(best.optString("name"), best.optString("admin1"), best.optString("country"))
            .filter { it.isNotBlank() }.joinToString(", ")
        return Triple(label, best.getDouble("latitude").toString(), best.getDouble("longitude").toString())
    }

    private fun get(url: String): JSONObject {
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("erreur ${response.code}")
            return JSONObject(response.body?.string().orEmpty())
        }
    }
}
