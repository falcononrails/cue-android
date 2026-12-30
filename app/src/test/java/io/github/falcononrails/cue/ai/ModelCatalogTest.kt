package io.github.falcononrails.cue.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelCatalogTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `only expose a compiled model for the exact chip`() {
        for (soc in listOf("Tensor G5", "Tensor G6", "Google Tensor G5")) {
            val models = ModelCatalog.compatibleModels(soc)
            assertEquals(soc.removePrefix("Google "), models.first().tensor)
            assertEquals(1, models.count { it.tensor != null })
            assertTrue(models.any { it.filename == "gemma-4-E2B-it.litertlm" })
        }
        for (soc in listOf("", "unknown", "Tensor", "Tensor G2", "Tensor G3", "Tensor G4", "Tensor G7",
            "SM8750", "SM8850", "Snapdragon 8 Elite", "Exynos 2400", "MT6991")) {
            val models = ModelCatalog.compatibleModels(soc)
            assertEquals("gemma-4-E2B-it.litertlm", models.first().filename)
            assertTrue(models.none { it.tensor != null })
        }
    }

    @Test
    fun `portable acceleration requires a working GPU with a clear speed advantage`() {
        assertEquals("GPU", PortableBackends.faster(2000L, 800L))
        assertEquals("GPU", PortableBackends.faster(null, 800L))
        assertEquals("CPU", PortableBackends.faster(900L, 2300L))
        assertEquals("CPU", PortableBackends.faster(900L, 860L))
        assertEquals("CPU", PortableBackends.faster(900L, null))
        assertEquals("CPU", PortableBackends.faster(null, null))
    }

    @Test
    fun `manifest URLs sizes and digests are consistent`() {
        val models = (ModelCatalog.compatibleModels("Tensor G5") + ModelCatalog.compatibleModels("Tensor G6")).distinct()
        assertEquals(7, models.map { it.id }.toSet().size)
        for (spec in models) {
            assertTrue(spec.downloadUrl.startsWith("https://") && spec.downloadUrl.endsWith("/" + spec.filename))
            assertTrue(spec.sha256.matches(Regex("[a-f0-9]{64}")))
            assertTrue(spec.sizeBytes > 0)
        }
    }

    @Test
    fun `partial downloads and incomplete speech folders stay unavailable`() {
        val models = ModelCatalog.compatibleModels("Tensor G6")
        assertFalse(ModelCatalog.isComplete(folder.newFile(), models.first()))
        val spec = models.first { it.id == ModelCatalog.ID_PARAKEET_V3 }
        val dir = folder.newFolder()
        for (file in listOf("tokens.txt", "encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx")) {
            assertFalse(ModelCatalog.isComplete(dir, spec))
            dir.resolve(file).writeText("fixture")
        }
        assertTrue(ModelCatalog.isComplete(dir, spec))
    }
}
