package com.swordfish.lemuroid.app.mobile.feature.launcher

internal fun matchPack(
    keys: List<String>,
    files: List<Pair<String, String>>,
): Map<String, String> {
    val allowed = mutableMapOf<String, String>()
    for (key in keys) {
        for (prefix in listOf("art.", "bg.")) {
            for (suffix in listOf("", ".portrait", ".landscape")) {
                val name = prefix + key + suffix
                allowed[name.lowercase()] = name
            }
        }
    }
    return buildMap {
        for ((name, uri) in files.sortedBy { it.first }) {
            if (name.substringAfterLast('.', "").lowercase() !in setOf("jpg", "jpeg", "png", "webp")) continue
            val target = allowed[name.substringBeforeLast('.').lowercase()] ?: continue
            if (!containsKey(target)) put(target, uri)
        }
    }
}
