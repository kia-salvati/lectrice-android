package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** The names and numbers that phone and computer share: the web page runs the same file. Its colours and letters: `SharedPageTest` in core:designsystem. */
class PageLookTest {
    private val file = sharedCases("page-look.json")

    @Suppress("UNCHECKED_CAST")
    private fun part(name: String) = file.getValue(name) as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.onPhone() = getValue("phone") as Map<String, Any?>

    private fun Any?.float(): Float = (this as Double).toFloat()

    private val papers = cases(part("papers"), "values")

    @Test
    fun `the values have the shared names in the shared order, the usual one first`() {
        val ids = { values: List<Map<String, Any?>> -> values.map { it["id"] } }
        assertEquals(ids(papers), Paper.entries.map { it.id })
        assertEquals(ids(cases(file, "letters")), Letters.entries.map { it.id })
        assertEquals(ids(cases(file, "lines")), Lines.entries.map { it.id })
        assertEquals(ids(cases(file, "spacing")), Spacing.entries.map { it.id })
        assertEquals(ids(cases(file, "width")), ColumnWidth.entries.map { it.id })
        assertEquals(PageLook(Paper.entries.first(), Letters.entries.first(), Lines.entries.first(), Spacing.entries.first(), ColumnWidth.entries.first()), PageLook())
    }

    @Test
    fun `the numbers are the shared ones`() {
        assertEquals(cases(file, "lines").map { it["phone"].float() }, Lines.entries.map { it.height })
        assertEquals(cases(file, "spacing").map { it["letters"].float() to it["words"].float() }, Spacing.entries.map { it.letters to it.words })
        assertEquals(cases(file, "width").map { it.onPhone() }.map { it["margin"].int() to it["longestText"].int() }, ColumnWidth.entries.map { it.marginDp to it.maxTextDp })
        assertEquals(cases(part("textSizes"), "sizes").map { it["size"].int() to it["percent"].int() }, TextSize.entries.map { it.paragraphSp to it.percent })
        assertEquals(part("textSizes")["usual"].int(), TextSize.DEFAULT.paragraphSp)
    }

    private fun lookOf(case: Map<String, Any?>) = PageLook(
        letters = checkNotNull(Letters.byId(case["letters"] as String)),
        lines = checkNotNull(Lines.byId(case["lines"] as String)),
        spacing = checkNotNull(Spacing.byId(case["spacing"] as String)),
        width = checkNotNull(ColumnWidth.byId(case["width"] as String)),
    )

    private val ReadyPage.id: String get() = name.replaceFirstChar(Char::lowercase)

    @Test
    fun `a ready page changes neither paper nor quiet, and none is marked after a single change`() {
        val mine = PageLook(paper = Paper.Cream, quietOthers = true)
        val pages = cases(file, "readyPages")
        assertEquals(pages.map { it["id"] }, ReadyPage.entries.map { it.id })
        for ((page, case) in ReadyPage.entries.zip(pages)) {
            assertEquals(lookOf(case).copy(paper = Paper.Cream, quietOthers = true), page.on(mine))
            assertEquals(page, ReadyPage.of(page.on(mine)))
        }
        for (case in cases(file, "readyPageCases")) {
            assertEquals(case["name"] as String, case["is"], ReadyPage.of(lookOf(case).copy(paper = Paper.Cream, quietOthers = true))?.id)
        }
    }

    @Test
    fun `an older version finds the nearest theme in a backup`() {
        assertEquals(papers.associate { it["id"] to it["theme"] }, Paper.entries.associate { it.id to BackupSettings.of(AppSettings(look = PageLook(it))).theme })
    }

    @Test
    fun `a backup brings its paper`() {
        for (case in cases(file, "backupCases")) {
            @Suppress("UNCHECKED_CAST")
            val page = case["page"] as Map<String, Any?>?
            // What isn't a name never comes out of the file.
            val backup = BackupSettings(theme = case["theme"] as String?, page = page?.let { BackupPage(paper = it["paper"] as? String) })
            // Two papers here, so that one that stays is told from one that comes.
            for (here in listOf(Paper.Strong, Paper.StrongDark)) {
                val expected = (case["paper"] as String?) ?: here.id
                assertEquals(case["name"] as String, expected, backup.applyTo(AppSettings(look = PageLook(here))).look.paper.id)
            }
        }
    }

    @Test
    fun `smaller and larger go one step and stop at the ends`() {
        assertEquals(TextSize.XL to TextSize.M, TextSize.L.larger() to TextSize.L.smaller())
        assertEquals(TextSize.Largest to TextSize.S, TextSize.Largest.larger() to TextSize.S.smaller())
    }
}
