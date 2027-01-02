package com.swordfish.lemuroid.lib.game

import java.io.File
import java.security.MessageDigest
import java.util.UUID

object PatchSession {
    private const val PREFIX = "jolven-patch:"
    private val filePattern = Regex("[\\p{L}\\p{N} _-]{1,40}-[a-f0-9]{16}[.][a-z0-9]{1,12}")
    private val folderPattern = Regex("[a-f0-9-]{36}")

    fun hash(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun key(
        system: String,
        base: String,
        patch: String,
    ): String = hash("$system|$base|$patch".toByteArray())

    fun fileName(
        label: String,
        key: String,
        extension: String,
    ): String {
        val stem =
            label
                .substringBeforeLast('.')
                .filter { it.isLetterOrDigit() || it in " _-" }
                .trim()
                .take(40)
                .ifBlank { "Patch" }
        return "$stem-${key.take(16)}.$extension".also { require(filePattern.matches(it)) }
    }

    fun create(
        cache: File,
        name: String,
        bytes: ByteArray,
    ): String {
        require(filePattern.matches(name))
        val token = UUID.randomUUID().toString()
        val dir = File(File(cache, "patch-sessions"), token)
        check(dir.mkdirs())
        try {
            File(dir, name).writeBytes(bytes)
        } catch (failure: Exception) {
            dir.deleteRecursively()
            throw failure
        }
        return PREFIX + token
    }

    fun resolve(
        cache: File,
        uri: String,
        name: String,
    ): File? {
        if (!uri.startsWith(PREFIX)) return null
        val token = uri.removePrefix(PREFIX)
        require(folderPattern.matches(token) && filePattern.matches(name))
        return File(File(File(cache, "patch-sessions"), token), name)
    }

    fun remove(
        cache: File,
        uri: String,
        name: String,
    ) {
        val file = resolve(cache, uri, name) ?: return
        file.delete()
        file.parentFile?.delete()
    }

    fun prune(
        cache: File,
        now: Long,
    ) {
        File(cache, "patch-sessions").listFiles()?.forEach {
            if (folderPattern.matches(it.name) && now - it.lastModified() > 86400000L) it.deleteRecursively()
        }
    }
}
