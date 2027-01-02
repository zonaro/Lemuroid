package com.swordfish.lemuroid.lib.library

import com.swordfish.lemuroid.common.files.CompoundExtensions
import com.swordfish.lemuroid.lib.library.covers.Pico8ArtScanner

object Pico8Multicart {
    /** Providers emit one directory at a time. FAKE-08 resolves load() and #include beside the entry cart. */
    fun <T : Any> merge(
        files: MutableMap<T, List<T>>,
        name: (T) -> String,
        path: (T) -> String?,
    ) {
        val carts = files.keys.filter { Pico8ArtScanner.isPico8Cart(name(it)) && isLeaf(name(it)) }
        if (carts.isEmpty()) return

        val scripts = files.keys.filter { name(it).endsWith(".lua", ignoreCase = true) && isLeaf(name(it)) }
        val stems = carts.associateWith { CompoundExtensions.discard(name(it)).lowercase() }
        // A decoded SAF document path may end in "primary:Folder/cart.p8".
        val folder =
            path(carts.first())
                ?.substringBeforeLast('/', "")
                ?.substringAfterLast('/')
                ?.substringAfterLast(':')
                ?.lowercase()
        val initial = initialCart(stems, folder)
        if (initial != null) {
            val parts = carts.filter { it != initial && stems.getValue(it).startsWith("${folder}_") }
            files[initial] = parts + scripts
            parts.forEach(files::remove)
        }
        scripts.forEach(files::remove)

        // Shared directories can contain related parts without a definite start. Keep those carts launchable.
        val remaining = carts.filter { it != initial && it in files }
        val families = remaining.groupBy { stems.getValue(it).substringBefore('_').substringBefore('-') }
        for (peers in families.values) {
            for (cart in peers) {
                files[cart] = (peers - cart) + scripts
            }
        }
    }

    private fun isLeaf(name: String): Boolean = '/' !in name && '\\' !in name

    private fun <T> initialCart(
        stems: Map<T, String>,
        folder: String?,
    ): T? {
        if (folder.isNullOrBlank()) return null
        return stems
            .filterValues { it == folder }
            .ifEmpty { stems.filterValues { it == "${folder}_0" } }
            .keys
            .singleOrNull()
    }
}
