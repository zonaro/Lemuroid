package com.swordfish.lemuroid.lib.game

import java.text.Normalizer

enum class RomRegion(
    val label: String,
) {
    WESTERN("Ocidental"),
    JAPANESE("Japonês"),
    BRAZIL("Brasil"),
    ASIA("Ásia"),
}

data class RomIdentity(
    val title: String,
    val revision: String?,
    val region: RomRegion?,
) {
    val baseTitle: String = normalize(title)

    companion object {
        private const val TITLE_OFFSET = 0x134
        private const val TITLE_LENGTH = 0x0F
        private const val MASK_ROM_VERSION_OFFSET = 0x14C
        private const val HEADER_LENGTH = 0x150

        private val REVISION =
            Regex(
                """\(?\b(?:rev(?:ision)?\.?\s*|v(?:ersion)?\.?\s*)([0-9]+(?:[.\-][0-9]+)*|[a-z0-9]+)\)?""",
                RegexOption.IGNORE_CASE,
            )
        private val TAGS = Regex("""\(([^()]*)\)""")
        private val NON_ALPHANUMERIC = Regex("""[^a-z0-9]+""")

        private val WESTERN = setOf("u", "usa", "us", "europe", "eu", "ue", "world", "pal")
        private val JAPANESE = setOf("j", "jp", "japan")
        private val BRAZIL = setOf("bra", "brazil", "br")
        private val ASIA = setOf("asia")

        fun parse(
            bytes: ByteArray,
            sourceName: String? = null,
        ): RomIdentity? {
            if (bytes.size < HEADER_LENGTH) return null
            val title =
                bytes
                    .copyOfRange(TITLE_OFFSET, TITLE_OFFSET + TITLE_LENGTH)
                    .toString(Charsets.US_ASCII)
                    .substringBefore('\u0000')
                    .trim()
            if (title.isEmpty()) return null
            val source = sourceName?.substringBeforeLast('.').orEmpty()
            val maskRomVersion = bytes[MASK_ROM_VERSION_OFFSET].toInt() and 0xFF
            val revision =
                parseRevision(title)
                    ?: parseRevision(source)
                    ?: maskRomVersion.takeIf { it != 0 }?.let { "0x%02X".format(it) }
            val region = parseRegion(title) ?: parseRegion(source)
            return RomIdentity(title, revision, region)
        }

        private fun parseRevision(text: String): String? {
            val match = REVISION.find(text) ?: return null
            return normalizeRevision(match.groupValues[1])
        }

        private fun normalizeRevision(value: String): String = value.trim().uppercase().replace('.', '-')

        private fun parseRegion(text: String): RomRegion? {
            val tags =
                TAGS
                    .findAll(text)
                    .flatMap { it.groupValues[1].split(',') }
                    .map { normalizeTag(it) }
                    .filter(String::isNotBlank)
                    .toSet()
            if (tags.isEmpty()) return null
            val japanese = tags.any { it in JAPANESE }
            val western = tags.any { it in WESTERN }
            val brazil = tags.any { it in BRAZIL }
            val asia = tags.any { it in ASIA }
            return when {
                japanese && !western && !brazil && !asia -> RomRegion.JAPANESE
                brazil && !japanese && !western && !asia -> RomRegion.BRAZIL
                asia && !japanese && !western && !brazil -> RomRegion.ASIA
                western && !japanese && !brazil && !asia -> RomRegion.WESTERN
                else -> null
            }
        }

        private fun normalizeTag(tag: String): String =
            Normalizer
                .normalize(tag, Normalizer.Form.NFD)
                .replace(Regex("""\p{M}"""), "")
                .lowercase()
                .replace(Regex("""[^a-z0-9]+"""), " ")
                .trim()

        private fun normalize(title: String): String {
            val plain =
                Normalizer
                    .normalize(title, Normalizer.Form.NFD)
                    .replace(Regex("""\p{M}"""), "")
                    .lowercase()
            val withoutTags = TAGS.replace(plain, " ")
            return withoutTags
                .replace(NON_ALPHANUMERIC, " ")
                .trim()
                .replace(Regex("""\s+"""), " ")
        }
    }
}
