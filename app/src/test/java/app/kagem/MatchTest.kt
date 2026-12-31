package app.kagem
import kotlinx.collections.immutable.*
import app.kagem.core.*
import app.kagem.engine.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Test
private fun S_(n: String, e: List<app.kagem.core.Ep>, num: Int? = null) = app.kagem.core.Season(n, e.toImmutableList(), num)
private fun W_(item: Item, plot: String, year: Int?, rating: String?, tags: List<String>, backdrop: String?, minutes: Int?, series: Boolean, live: Boolean, seasons: List<app.kagem.core.Season>, related: List<Item>) = app.kagem.core.Work(item, plot, year, rating, tags.toImmutableList(), backdrop, minutes, series, live, seasons.toImmutableList(), related.toImmutableList())

class MatchTest {
  private fun fit(names: List<String>, y: Int?, series: Boolean, got: String, gy: Int? = null, k: String = "") = Match.fits(names, y, series, got, gy, k)
  @Test fun same() {
    assertEquals(100, Match.score("حلم أشرف", null, "مسلسل حلم اشرف مترجم", null))
    assertEquals(100, Match.score("One Piece", 1999, "One Piece (1999)", null))
    assertEquals(100, Match.score("المدينة", null, "فيلم المدينه مدبلج", null))
    assertEquals(100, Match.score("Amélie", null, "Amelie", null))
    assertEquals(100, Match.score("Movie", null, "movie", null))
  }
  @Test fun other() {
    assertEquals(0, Match.score("One Piece", null, "Two Pieces", null)); assertEquals(0, Match.score("Dune", 1984, "Dune", 2021)); assertEquals(0, Match.score("قلب", null, "قلبي", null))
  }
  @Test fun tags() {
    assertEquals(2, Match.season("مسلسل حلم اشرف الموسم الثاني الحلقة 5 مترجمة")); assertEquals(5, Match.episode("مسلسل حلم اشرف الموسم الثاني الحلقة 5 مترجمة"))
    assertEquals(12, Match.season("الموسم الثاني عشر")); assertEquals(3, Match.season("Attack on Titan 3rd Season")); assertEquals(2, Match.season("Dark S02E07")); assertEquals(7, Match.episode("Dark S02E07"))
    assertNull(Match.season("Seasons of Love")); assertNull(Match.episode("One Piece")); assertEquals(14, Match.episode("الحلقة ١٤"))
  }
  @Test fun taken() {
    assertTrue(fit(listOf("أشرف تيك", "حلم أشرف"), 2025, true, "مسلسل حلم اشرف الموسم الثاني الحلقة 5 مترجمة قصة عشق") >= 70)
    assertTrue(fit(listOf("One Piece"), 1999, true, "One Piece الحلقة 1100", null, "Anime") >= 70)
    assertTrue(fit(listOf("Dark"), 2017, true, "Dark Season 3", 2020, "TvSeries") >= 70)
    assertTrue(fit(listOf("Dune: Part Two"), 2024, false, "Dune: Part Two", 2024, "Movie") >= 70)
    assertTrue(fit(listOf("Dune"), 2021, false, "Dune Part One", 2021, "Movie") >= 70)
    assertTrue(fit(listOf("باب الحارة"), 2006, true, "مسلسل باب الحارة الجزء 13 كامل", 2023, "TvSeries") >= 70)
  }
  @Test fun refused() {
    assertTrue(fit(listOf("One Piece"), 1999, true, "One Piece Film Red", 2022, "AnimeMovie") < 70)
    assertTrue(fit(listOf("Dune"), 2021, false, "Dune", 1984, "Movie") < 70)
    assertTrue(fit(listOf("Dark"), 2017, true, "Dark Matter", null, "TvSeries") < 70)
    assertTrue(fit(listOf("Dark"), 2017, true, "Dark", 2005, "TvSeries") < 70)
    assertTrue(fit(listOf("The Boys"), 2019, true, "The Boys Presents Diabolical", 2022, "TvSeries") < 70)
    assertTrue(fit(listOf("It"), 2017, false, "It Follows", null, "Movie") < 70)
    assertTrue(fit(listOf("Fargo"), 1996, false, "Fargo", 2014, "TvSeries") < 70)
  }
  @Test fun live() { // names as the sites really wrote them
    assertTrue(fit(listOf("One Piece", "ون بيس"), 1999, true, "انمي ون بيس one piece", null, "TvSeries") >= 70)
    assertTrue(fit(listOf("Squid Game", "لعبة الحبّار"), 2021, true, "مسلسل لعبة الحبار Squid Game", null, "TvSeries") >= 70)
    assertTrue(fit(listOf("باب الحارة"), 2006, true, "باب الحارة 10", null, "TvSeries") >= 70); assertEquals(10, Match.season(listOf("باب الحارة"), "باب الحارة 10"))
    assertTrue(fit(listOf("حلم أشرف"), 2025, true, "حلم أشرف ج2 مترجم", null, "TvSeries") >= 70); assertEquals(2, Match.season("حلم أشرف ج2 مترجم"))
    assertNull(Match.season(listOf("Babylon 5"), "Babylon 5"))
    assertTrue(fit(listOf("Dark"), 2017, true, "فيلم A Dark Song 2016", 2016, "Movie") < 70)
    assertTrue(fit(listOf("The Boys"), 2019, true, "فيلم The Boys in the Band 2020", 2020, "Movie") < 70)
    assertTrue(fit(listOf("It"), 2017, false, "It Comes at Night 2017", 2017, "Movie") < 70)
    assertTrue(fit(listOf("Demon Slayer: Kimetsu no Yaiba Infinity Castle"), 2025, false, "فيلم Demon Slayer -Kimetsu no Yaiba- The Movie: Infinity Castle 2025 مترجم كامل HD", 2025, "Movie") >= 70)
  }
  @Test fun shown() {
    fun t(s: String) = Match.title(s)
    assertEquals("ون بيس الموسم الثاني", t("مسلسل ون بيس الموسم الثاني مترجم HD")); assertEquals("Dune 2021", t("فيلم Dune 2021 مترجم اون لاين")); assertEquals("One Piece", t("One Piece [TV]"))
    assertEquals("مصطفى كامل", t("مصطفى كامل")); assertEquals("نجوم الحي مدبلج", t("مسلسل نجوم الحي مدبلج")); assertEquals("مسلسل", t("مسلسل")); assertEquals("The Movie", t("The Movie"))
    assertEquals("حلم أشرف", t("مشاهدة مسلسل حلم أشرف مترجمة كاملة")); assertEquals("Movie 43", t("Movie 43"))
  }
  @Test fun numbered() {
    assertEquals(listOf(1136, 1137), Match.listed(listOf(1, 2), listOf("الحلقة 1136", "الحلقة 1137"))); assertNull(Match.listed(listOf(1, 2), listOf("الحلقة 1", "الحلقة 2"))); assertNull(Match.listed(listOf(1, 2), listOf("الحلقة 9", null)))
  }
  @Test fun strangers() {
    fun link(y: Int?, m: Map<Int, Int>) = Link(CoroutineScope(Dispatchers.Unconfined), Card(work("P").let { it.copy(item = it.item.copy(year = y)) }, listOf("P"), listOf("P"), m))
    val many = work("P", S_("|1", eps(1, 1..120)))
    assertTrue(link(2020, mapOf(1 to 10)).stranger(many, item("P"))); assertFalse(link(2020, mapOf(1 to 100)).stranger(many, item("P")))
    assertTrue(link(2020, mapOf(1 to 120)).stranger(many.copy(year = 2004), item("P"))); assertFalse(link(2020, mapOf(1 to 120)).stranger(many.copy(year = 2024), item("P")))
    assertEquals(listOf("P مترجم", "P مدبلج"), link(2020, emptyMap()).order(listOf(item("P مدبلج"), item("P مترجم")), 1, 1).map { it.name })
  }
  @Test fun adverts() {
    assertTrue(app.kagem.play.Decoys.link("https://x.com/alyoon.mp4", "Server 1")); assertTrue(app.kagem.play.Decoys.link("https://x.com/a.mp4", "إعلان")); assertFalse(app.kagem.play.Decoys.link("https://x.com/a.m3u8", "Vidhide 1080p"))
    assertTrue(app.kagem.play.Decoys.short(30_000, 24, false)); assertFalse(app.kagem.play.Decoys.short(12 * 60_000, 24, false)); assertTrue(app.kagem.play.Decoys.short(80_000, null, false)); assertFalse(app.kagem.play.Decoys.short(0, 24, false))
  }
  @Test fun remakes() {
    val l = Link(CoroutineScope(Dispatchers.Unconfined), Card(work("P"), listOf("P"), listOf("P"), mapOf(1 to 61, 2 to 16, 3 to 14)))
    assertNull(l.pick(work("P", S_("|1", eps(1, 1..8)), S_("|2", eps(2, 1..8))), item("P"), 1, 3)) // the live version
    assertEquals("d1-64", l.pick(work("P", S_("|1", eps(1, 1..500)), S_("|100", eps(100, 1..3))), item("P"), 2, 64)!!.data)
    assertEquals("d1-64", l.pick(work("P", S_("|1", eps(1, 1..500))), item("P"), 2, 3)!!.data)
    val m = Link(CoroutineScope(Dispatchers.Unconfined), Card(work("P"), listOf("P"), listOf("P"), mapOf(1 to 8, 2 to 8)))
    assertNull(m.pick(work("P", S_("|1", eps(1, 1..1180))), item("P"), 1, 3)); assertNull(m.pick(work("P", S_("|5", eps(5, 1..30))), item("P"), 2, 3))
  }
  private fun item(n: String) = Item(n, n, "X", null)
  private fun eps(s: Int?, r: IntRange) = r.map { Ep("${s ?: 1}x$it", "", it, s, "d$s-$it", null, null, null) }
  private fun work(n: String, vararg s: Season) = W_(item(n), "", null, null, persistentListOf(), null, null, true, false, s.toList(), persistentListOf())
  @Test fun episodes() {
    val l = Link(CoroutineScope(Dispatchers.Unconfined), Card(work("A"), listOf("A"), listOf("A"), mapOf(1 to 12, 2 to 12, 3 to 10)))
    assertEquals("d2-5", l.pick(work("A", S_("|1", eps(1, 1..12)), S_("|2", eps(2, 1..12))), item("A"), 2, 5)!!.data)
    assertEquals("dnull-17", l.pick(work("A", S_("|", eps(null, 1..34))), item("A"), 2, 5)!!.data) // one long list
    assertNull(l.pick(work("A", S_("|", eps(null, 1..12))), item("A"), 2, 5)) // only the first season there
    assertEquals("d1-5", l.pick(work("A", S_("|1", eps(1, 1..12))), item("A الموسم الثاني"), 2, 5)!!.data) // a page per season
    assertNull(l.pick(work("A", S_("|1", eps(1, 1..12))), item("A الموسم الثاني"), 3, 5))
    assertEquals("m", l.pick(work("A", S_("", listOf(Ep("m", "", null, null, "m", null, null, null)))), item("A الحلقة 5"), 1, 5)!!.data)
    val o = l.order(listOf("A الحلقة 4", "A الموسم 2 الحلقة 5", "A الحلقة 17", "A الموسم 2", "A").map(::item), 2, 5).map { it.name }
    assertEquals(listOf("A الموسم 2 الحلقة 5", "A الحلقة 17", "A الموسم 2", "A").toSet(), o.toSet()); assertEquals("A", o.last())
  }
}
