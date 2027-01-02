package br.com.redclaw.jolven.build

import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipFile

abstract class MoonlightDepsTask : DefaultTask() {
    @get:Input
    abstract val downloadUrl: Property<String>

    @get:Input
    abstract val expectedSha256: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun setup() {
        val destination = outputDir.get().asFile
        if (File(destination, "openssl").isDirectory) {
            return
        }

        val archiveFile = File(temporaryDir, "moonlight-android-deps.zip")
        URI(downloadUrl.get()).toURL().openStream().use { input ->
            archiveFile.outputStream().use { output -> input.copyTo(output) }
        }

        val digest =
            MessageDigest.getInstance("SHA-256").digest(archiveFile.readBytes())
                .joinToString("") { "%02x".format(it) }
        check(digest == expectedSha256.get()) { "Moonlight prebuilt deps SHA-256 mismatch: $digest" }

        destination.mkdirs()
        ZipFile(archiveFile).use { archive ->
            archive.entries().asSequence().forEach { entry ->
                val target = File(destination, entry.name).canonicalFile
                check(target.path.startsWith(destination.canonicalPath + File.separator)) {
                    "Unsafe entry in Moonlight deps archive: ${entry.name}"
                }
                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile.mkdirs()
                    archive.getInputStream(entry).use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }
        }
        archiveFile.delete()
    }
}
