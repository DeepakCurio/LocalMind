package dev.localmind.data

import dev.localmind.data.model.ModelCatalog
import dev.localmind.data.model.SourceUrlPolicy
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The catalog is a claim about the world. These checks keep it internally
 * consistent and keep every entry pointing somewhere a download may go.
 */
class ModelCatalogValidationTest {

    @Test
    fun `there is exactly one recommended model`() {
        val recommended = ModelCatalog.all().count { it.role == dev.localmind.data.model.Role.RECOMMENDED }
        assertTrue("expected one recommended model, found $recommended", recommended == 1)
    }

    @Test
    fun `every entry has a usable https url`() {
        ModelCatalog.all().forEach { entry ->
            assertNull("${entry.id}: ${SourceUrlPolicy.check(entry.downloadUrl)}", SourceUrlPolicy.check(entry.downloadUrl))
        }
    }

    @Test
    fun `every entry has a gguf filename and a plausible size`() {
        ModelCatalog.all().forEach { entry ->
            assertTrue("${entry.id} file name", entry.fileName.endsWith(".gguf", ignoreCase = true))
            assertTrue("${entry.id} size", entry.sizeBytes > 0)
            assertTrue("${entry.id} architecture", entry.architecture.isNotBlank())
        }
    }

    @Test
    fun `a pinned entry has both a revision and a digest`() {
        ModelCatalog.all().filter { it.pinned }.forEach { entry ->
            assertNotNull("${entry.id} revision", entry.revision)
            assertNotNull("${entry.id} sha256", entry.sha256)
        }
    }

    @Test
    fun `an entry without a digest is not marked pinned`() {
        ModelCatalog.all().filter { it.sha256 == null }.forEach { entry ->
            assertTrue("${entry.id} must not claim to be pinned", !entry.pinned)
        }
    }

    @Test
    fun `ids and file names are unique`() {
        assertEqualsUnique(ModelCatalog.all().map { it.id })
        assertEqualsUnique(ModelCatalog.all().map { it.fileName })
    }

    private fun assertEqualsUnique(values: List<String>) {
        assertTrue("duplicate in $values", values.size == values.toSet().size)
    }

    @Test
    fun `the recommended model is the default and smaller than every optional one`() {
        // It is no longer the smallest artifact in the catalog: the Heretic build
        // of the same base model is 9 MB smaller. What must hold is that the
        // default is the cheap choice, and that nothing optional undercuts it.
        val primary = ModelCatalog.primary
        assertTrue(
            "the recommended entry must be first",
            ModelCatalog.all().first().id == primary.id,
        )
        for (entry in ModelCatalog.optional) {
            assertTrue(
                "${entry.id} is larger than the default, as intended",
                entry.sizeBytes >= primary.sizeBytes,
            )
        }
    }
}
