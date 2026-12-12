package app.scriptmanager.domain.profile

import app.scriptmanager.domain.model.ProfileSummary

enum class ProfileSort(val label: String) {
    NAME("Name"),
    MODIFIED("Recently modified"),
    CREATED("Recently created"),
    CATEGORY("Category")
}

object ProfileListing {

    fun categories(all: List<ProfileSummary>): List<String> =
        all.mapNotNull { it.category }.distinct().sortedBy { it.lowercase() }

    fun filterAndSort(
        all: List<ProfileSummary>,
        query: String,
        sort: ProfileSort,
        category: String?
    ): List<ProfileSummary> {
        val q = query.trim().lowercase()
        val filtered = all.filter { profile ->
            (category == null || profile.category == category) &&
                (q.isEmpty() ||
                    profile.name.lowercase().contains(q) ||
                    profile.description.lowercase().contains(q) ||
                    (profile.category?.lowercase()?.contains(q) == true))
        }
        return when (sort) {
            ProfileSort.NAME -> filtered.sortedBy { it.name.lowercase() }
            ProfileSort.MODIFIED -> filtered.sortedByDescending { it.updatedAt }
            ProfileSort.CREATED -> filtered.sortedByDescending { it.createdAt }
            ProfileSort.CATEGORY -> filtered.sortedWith(
                compareBy<ProfileSummary> { it.category == null }
                    .thenBy { it.category?.lowercase() }
                    .thenBy { it.name.lowercase() }
            )
        }
    }
}
