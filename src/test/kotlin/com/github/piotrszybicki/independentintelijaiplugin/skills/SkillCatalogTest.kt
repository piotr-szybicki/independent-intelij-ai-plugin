package com.github.piotrszybicki.independentintelijaiplugin.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SkillCatalogTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun skill(
        root: File,
        directory: String,
        text: String,
    ) {
        val dir = File(root, directory).apply { mkdirs() }
        File(dir, "SKILL.md").writeText(text)
    }

    @Test
    fun `scan finds skills one level down and sorts them by directory name`() {
        val root = temp.newFolder("skills")
        skill(root, "beta", "---\ndescription: Second.\n---\n")
        skill(root, "alpha", "---\ndescription: First.\n---\n")

        val scan = SkillCatalog.scan(listOf(SkillRoot("skills", root)))

        assertEquals(listOf("alpha", "beta"), scan.skills.map { it.name })
        val status = scan.statuses.single()
        assertEquals(2, status.skillCount)
        assertNull(status.error)
    }

    @Test
    fun `scan finds a skill file directly in the root`() {
        val root = temp.newFolder("single")
        File(root, "SKILL.md").writeText("---\nname: top\ndescription: At the top.\n---\n")

        val scan = SkillCatalog.scan(listOf(SkillRoot("single", root)))

        assertEquals(listOf("top"), scan.skills.map { it.name })
    }

    @Test
    fun `scan skips skills with no description and no body`() {
        val root = temp.newFolder("skills")
        skill(root, "empty", "---\nname: empty\n---\n")
        skill(root, "good", "---\ndescription: Works.\n---\n")

        val scan = SkillCatalog.scan(listOf(SkillRoot("skills", root)))

        assertEquals(listOf("good"), scan.skills.map { it.name })
        assertEquals(1, scan.statuses.single().skillCount)
    }

    @Test
    fun `scan keeps the first skill when names collide across roots`() {
        val first = temp.newFolder("first")
        val second = temp.newFolder("second")
        skill(first, "same", "---\ndescription: From first.\n---\n")
        skill(second, "same", "---\ndescription: From second.\n---\n")

        val scan = SkillCatalog.scan(listOf(SkillRoot("first", first), SkillRoot("second", second)))

        assertEquals(listOf("From first."), scan.skills.map { it.description })
        assertEquals(0, scan.statuses[1].skillCount)
    }

    @Test
    fun `scan reports unusable and missing roots without failing`() {
        val missing = File(temp.root, "nope")

        val scan =
            SkillCatalog.scan(
                listOf(
                    SkillRoot("broken", null, "bad path"),
                    SkillRoot("unnamed", null),
                    SkillRoot("nope", missing),
                ),
            )

        assertTrue(scan.skills.isEmpty())
        assertEquals("bad path", scan.statuses[0].error)
        assertEquals("unusable path", scan.statuses[1].error)
        assertEquals("does not exist", scan.statuses[2].error)
        assertEquals(missing.path, scan.statuses[2].resolved)
    }
}
