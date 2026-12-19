package com.vaanidub.app

import com.vaanidub.app.data.models.ModelCatalog
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCatalogTest {

    @Test
    fun `all catalog models have valid urls, licenses, and ram metadata`() {
        assertTrue(ModelCatalog.allModels.isNotEmpty())
        val ids = HashSet<String>()
        for (model in ModelCatalog.allModels) {
            assertTrue("Duplicate model id: ${model.id}", ids.add(model.id))
            assertTrue(model.totalSizeMb > 0)
            assertTrue(model.ramRequiredMb > 0)
            assertFalse(model.licenseName.isBlank())
            assertFalse(model.attribution.isBlank())
            assertTrue(model.files.isNotEmpty())
            for (f in model.files) {
                assertTrue(f.downloadUrl.startsWith("https://"))
                assertTrue(f.approxBytes > 0L)
            }
        }
    }

    @Test
    fun `starter bundle references valid models`() {
        val bundle = ModelCatalog.starterBundleIds()
        assertTrue(bundle.size >= 4)
        for (id in bundle) {
            assertNotNull("Missing starter model: $id", ModelCatalog.findById(id))
        }
    }
}
