package app.kagem.engine

/** Compares work names the way sites write them: extra words, years and Arabic spelling do not matter. */
object Match {
  private const val B = "(?<![\\p{L}\\p{N}])"; private const val E = "(?![\\p{L}\\p{N}])"
  private val ORDER = listOf("الاول", "الثاني", "الثالث", "الرابع", "الخامس", "السادس", "السابع", "الثامن", "التاسع", "العاشر", "الحادي عشر", "الثاني عشر", "الثالث عشر", "الرابع عشر", "الخامس عشر")
  private val ORD = ORDER.sortedByDescending { it.length }.joinToString("|")
  private val SEASON = Regex("$B(?:(?:الموسم|موسم|الجزء|جزء|ج|season|saison|part|s)\\s*(\\d{1,2}|$ORD)|(\\d{1,2})(?:st|nd|rd|th)\\s+season)(?=e\\d|$E)")
  private val EPISODE = Regex("$B(?:(?:الحلقه|حلقه|episode|ep|e)\\s*(\\d{1,4})|s\\d{1,2}e(\\d{1,4}))$E")
  private val YEAR = Regex("[\\[(](?:19|20)\\d\\d[])]")
  private val EXTRA = Regex("$B(مسلسل|المسلسل|فيلم|الفيلم|فلم|انمي|كرتون|برنامج|قصه عشق|التركي|تركي|الكوري|الصيني|الياباني|الهندي|مشاهده|تحميل|مترجم|مترجمه|مدبلج|مدبلجه|بالعربي|للعربيه|بالعربيه|كامل|كامله|اون لاين|اونلاين|حلقات|جميع|الاخيره|والاخيره|بجوده|عاليه|the movie|movie|film|series|part one|chapter one|anime|dubbed|subbed|dub|sub|vostfr|vf|uncut|bluray|webrip|web dl|hd|fhd|4k|1080p|720p|online|full)$E")

  private val MARKS = Regex("[\\u0300-\\u036F\\u064B-\\u065F\\u0670\\u0640]"); private val QUOTES = Regex("['’`]"); private val OTHER = Regex("[^\\p{L}\\p{N}]+")
  private val ANYYEAR = Regex("(?<!\\d)((?:19|20)\\d\\d)(?!\\d)"); private val TAIL = Regex("^(.+) (\\d{1,2})$")

  /** One spelling for all: no marks, one alef, no case. */
  private fun plain(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFKD).replace(MARKS, "")
    .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ٱ', 'ا').replace('ى', 'ي').replace('ة', 'ه').replace('ؤ', 'و').replace('ئ', 'ي').replace('ı', 'i')
    .map { c -> if (c in '٠'..'٩') '0' + (c - '٠') else c }.joinToString("").replace("&", " and ").replace(QUOTES, "")
  private fun bare(s: String) = s.replace(OTHER, " ").trim()

  /** For finding a name inside others. */
  fun flat(s: String) = bare(plain(s))
  fun clean(s: String): String {
    val base = bare(plain(s).replace(YEAR, " "))
    return bare(base.replace(SEASON, " ").replace(EPISODE, " ").replace(EXTRA, " ")).ifEmpty { base }
  }
  fun year(s: String): Int? = ANYYEAR.findAll(s).lastOrNull()?.value?.toInt()
  private fun number(v: String) = v.toIntOrNull() ?: ORDER.indexOf(v).takeIf { it >= 0 }?.plus(1)
  fun season(s: String): Int? = SEASON.find(bare(plain(s)))?.let { m -> number(m.groupValues[1].ifEmpty { m.groupValues[2] }) }
  fun episode(s: String): Int? = EPISODE.find(bare(plain(s)))?.let { m -> m.groupValues[1].ifEmpty { m.groupValues[2] }.toIntOrNull() }

  // ---- A name as it is shown -------------------------------------------------------------------------
  private val LEAD = "مسلسل المسلسل مسلسلات فيلم الفيلم فلم الفلم انمي أنمي الانمي الأنمي كرتون كارتون برنامج مشاهدة مشاهده تحميل وتحميل مترجم مدبلج".split(' ').toSet()
  /** The site's own words for certain; [LOOSE] ones go only along with them. */
  private val SURE = "مترجم مترجمة مترجمه اون اونلاين أونلاين لاين بجودة جودة hd fhd uhd 4k 1080p 720p 480p bluray webrip web-dl webdl hdrip subbed vostfr online".split(' ').toSet()
  private val LOOSE = "كامل كاملة كامله عالية عاليه مشاهدة مشاهده تحميل وتحميل و على مباشرة مباشره".split(' ').toSet()
  private val KIND = "مسلسل انمي أنمي فيلم tv movie film series anime".split(' ').toSet()
  /** «مسلسل ون بيس الموسم الثاني مترجم HD» is shown as «ون بيس الموسم الثاني»: the season, the part and «مدبلج» tell pages apart, so they stay. */
  fun title(s: String): String {
    val w = s.trim().split(' ', '\u00a0').filter { it.isNotEmpty() }
    if (w.size < 2) return s.trim()
    fun bare(x: String) = x.trim { !it.isLetterOrDigit() }.lowercase()
    var a = 0; while (a < w.size - 1 && bare(w[a]).let { it.isEmpty() || it in LEAD }) a++
    var z = w.size; var cut = z
    while (z > a + 1) {
      val x = bare(w[z - 1]); val boxed = w[z - 1].let { it.first() in "([" && it.last() in ")]" }
      if (x in SURE || boxed && x in KIND) cut = z - 1 else if (x.isNotEmpty() && x !in LOOSE) break
      z--
    }
    return w.subList(a, cut).joinToString(" ").trim { it.isWhitespace() || it in "-–—|:،,/•" }.ifEmpty { s.trim() }
  }
  private val DUB = Regex("$B(مدبلج|مدبلجه|دبلجه|dubbed|dub)$E")
  fun dubbed(s: String) = DUB.containsMatchIn(bare(plain(s)))
  private val OPENS = Regex("^\\s*[#(\\[]?0*(\\d{1,4})\\s*([\\])]|[-:.]|$)")
  /** The numbers the episodes' titles say, where the site's list only counts its own lines (1, 2, 3 for One Piece from 1136 on). Null when what was given stands. */
  fun listed(given: List<Int?>, titles: List<String?>): List<Int>? {
    val n = given.size; if (n == 0 || given.toSet() != (1..n).toSet()) return null
    val said = titles.map { t -> t?.let { episode(it) ?: OPENS.find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: return null }
    if (said.toSet().size != n || said.min() <= 1 || said == given) return null
    return said.takeIf { given.indices.sortedBy { given[it] }.map { said[it] }.zipWithNext().all { (a, b) -> b > a } }
  }

  /** 100 = same name; a name that holds the whole wanted name scores less the longer it is; 0 = another work. */
  fun score(want: String, wantYear: Int?, got: String, gotYear: Int?): Int {
    val a = clean(want); val b = clean(got)
    if (a.isEmpty() || b.isEmpty()) return 0
    val y2 = gotYear ?: year(got)
    if (wantYear != null && y2 != null && kotlin.math.abs(wantYear - y2) > 1) return 0
    if (a == b) return 100
    if (a.replace(" ", "") == b.replace(" ", "")) return 95
    val x = a.split(' '); val y = b.split(' ')
    if (wantYear != null && y - wantYear.toString() == x) return 100
    val holds = x.size < y.size && y.windowed(x.size).any { it == x }
    return if (holds) (90 - (y.size - x.size) * 8).coerceAtLeast(40) else 0
  }

  /** The season a site's page is about, also when it only adds a number to the work's name. */
  fun season(names: List<String>, got: String): Int? {
    season(got)?.let { return it }
    val m = TAIL.find(clean(got)) ?: return null
    val all = names.map(::clean)
    return if (clean(got) !in all && m.groupValues[1] in all) m.groupValues[2].toInt() else null
  }
  /** Sites like to write a name in two languages side by side. */
  private fun twice(names: List<String>, got: String): Boolean {
    val g = clean(got); val all = names.map(::clean).filter { it.isNotEmpty() }
    return all.any { a -> all.any { b -> a != b && g == "$a $b" } }
  }

  private val FILM = setOf("Movie", "AnimeMovie")
  /** How surely a site's result is this catalogue work: 70 and more is taken by itself. */
  fun fits(names: List<String>, year: Int?, series: Boolean, gotName: String, gotYear: Int?, gotKind: String): Int {
    val y = gotYear ?: year(gotName)
    val part = season(gotName) != null || episode(gotName) != null
    // A site often gives a series the year of its newest season, never one before it began.
    val yearOk = year == null || y == null || (if (series) y >= year - 1 else kotlin.math.abs(y - year) <= 1)
    if (!yearOk) return 0
    val numbered = series && season(gotName) == null && season(names, gotName) != null
    val best = if (numbered || twice(names, gotName)) 100 else names.maxOfOrNull { score(it, y, gotName, y) } ?: 0
    val sameYear = year != null && y != null && kotlin.math.abs(y - year) <= 1
    // A longer name with the same year is taken only when most of it is the wanted name.
    val most = names.any { n -> val w = clean(n).split(' ').size; w >= 3 && w * 2 > clean(gotName).split(' ').size && score(n, null, gotName, null) > 0 }
    val s = when { best >= 95 -> best; best > 0 && sameYear && most -> 75; else -> minOf(best, 60) }
    val film = gotKind in FILM
    if (!series) return if (part && !names.any { season(it) != null }) minOf(s, 50) else if (gotKind.isEmpty() || film || gotKind in setOf("Documentary", "Others", "AsianDrama", "Cartoon", "Torrent")) s else if (sameYear) s else minOf(s, 60)
    return if (!film || part) s else if (best >= 95) minOf(s, 80) else minOf(s, 60)
  }
}
