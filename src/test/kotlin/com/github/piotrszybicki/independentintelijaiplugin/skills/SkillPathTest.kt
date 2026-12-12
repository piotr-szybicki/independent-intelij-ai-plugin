package com.github.piotrszybicki.independentintelijaiplugin.skills

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SkillPathTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `path inside the project is shown relative with forward slashes`() {
        val base = temp.newFolder("project")
        val file = File(base.canonicalFile, "skills" + File.separator + "x" + File.separator + "SKILL.md")

        assertEquals("skills/x/SKILL.md", SkillPath.display(base, file))
    }

    @Test
    fun `path outside the project stays absolute`() {
        val base = temp.newFolder("project")
        val outside = File(temp.newFolder("other"), "SKILL.md")

        assertEquals(outside.path, SkillPath.display(base, outside))
    }

    @Test
    fun `sibling directory sharing a name prefix is not treated as inside`() {
        val base = temp.newFolder("project")
        val sibling = File(temp.newFolder("project-two"), "SKILL.md")

        assertEquals(sibling.path, SkillPath.display(base, sibling))
    }

    @Test
    fun `without a project base the path is returned unchanged`() {
        val file = File("some/where/SKILL.md")

        assertEquals(file.path, SkillPath.display(null as File?, file))
    }
}
