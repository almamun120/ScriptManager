package app.scriptmanager

import app.scriptmanager.domain.model.ProfileSummary
import app.scriptmanager.domain.model.WorkingDirMode
import app.scriptmanager.domain.profile.ProfileListing
import app.scriptmanager.domain.profile.ProfileSort
import org.junit.Assert.assertEquals
import org.junit.Test

class ProfileListingTest {

    private fun profile(id: String, name: String, category: String?, created: Long, updated: Long, description: String = "") =
        ProfileSummary(id, name, description, true, category, WorkingDirMode.APP_PRIVATE, created, updated)

    private val all = listOf(
        profile("b", "Beta", "Media", created = 1, updated = 30),
        profile("a", "alpha", null, created = 3, updated = 10, description = "downloads videos"),
        profile("c", "Gamma", "Backup", created = 2, updated = 20)
    )

    @Test
    fun sortsByName() {
        val ids = ProfileListing.filterAndSort(all, "", ProfileSort.NAME, null).map { it.id }
        assertEquals(listOf("a", "b", "c"), ids)
    }

    @Test
    fun sortsByModifiedAndCreatedDescending() {
        assertEquals(listOf("b", "c", "a"), ProfileListing.filterAndSort(all, "", ProfileSort.MODIFIED, null).map { it.id })
        assertEquals(listOf("a", "c", "b"), ProfileListing.filterAndSort(all, "", ProfileSort.CREATED, null).map { it.id })
    }

    @Test
    fun sortsByCategoryWithUncategorizedLast() {
        assertEquals(listOf("c", "b", "a"), ProfileListing.filterAndSort(all, "", ProfileSort.CATEGORY, null).map { it.id })
    }

    @Test
    fun filtersByQueryInNameDescriptionAndCategory() {
        assertEquals(listOf("a"), ProfileListing.filterAndSort(all, "VIDEOS", ProfileSort.NAME, null).map { it.id })
        assertEquals(listOf("c"), ProfileListing.filterAndSort(all, "backup", ProfileSort.NAME, null).map { it.id })
        assertEquals(listOf("b"), ProfileListing.filterAndSort(all, "bet", ProfileSort.NAME, null).map { it.id })
    }

    @Test
    fun filtersByCategory() {
        assertEquals(listOf("b"), ProfileListing.filterAndSort(all, "", ProfileSort.NAME, "Media").map { it.id })
    }

    @Test
    fun listsDistinctSortedCategories() {
        assertEquals(listOf("Backup", "Media"), ProfileListing.categories(all))
    }
}
