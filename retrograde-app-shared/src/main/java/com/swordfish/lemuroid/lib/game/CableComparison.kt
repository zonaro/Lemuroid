package com.swordfish.lemuroid.lib.game

enum class CableCompatibility {
    COMPATIBLE,
    DIVERGENT,
    UNKNOWN,
}

enum class CableField(
    val label: String,
) {
    TITLE("Título"),
    REVISION("Edição"),
    REGION("Região"),
}

data class CableComparison(
    val first: RomIdentity?,
    val second: RomIdentity?,
    val result: CableCompatibility,
    val differences: List<CableField> = emptyList(),
    val missing: List<CableField> = emptyList(),
) {
    val allowManualSelection: Boolean
        get() = result != CableCompatibility.COMPATIBLE

    val manualButtonLabel: String
        get() = if (result == CableCompatibility.COMPATIBLE) "Escolher ROM GB/GBC" else "Escolher ROM manualmente"

    val manualHint: String?
        get() =
            when (result) {
                CableCompatibility.COMPATIBLE -> null
                CableCompatibility.DIVERGENT ->
                    "Os cartuchos divergem. " +
                        "Escolha manualmente se souber que eles se conectam."
                CableCompatibility.UNKNOWN -> "Resultado desconhecido. Escolha manualmente o cartucho."
            }
}

fun compareRomIdentities(
    first: RomIdentity?,
    second: RomIdentity?,
): CableComparison {
    if (first == null || second == null) {
        return CableComparison(first, second, CableCompatibility.UNKNOWN, missing = listOf(CableField.TITLE))
    }
    val differences =
        buildList {
            if (first.baseTitle != second.baseTitle) add(CableField.TITLE)
            if (first.region != null && second.region != null && first.region != second.region) add(CableField.REGION)
            if (first.revision != null &&
                second.revision != null &&
                first.revision != second.revision
            ) {
                add(CableField.REVISION)
            }
        }
    val missing =
        buildList {
            if (first.region == null || second.region == null) add(CableField.REGION)
            if (first.revision == null || second.revision == null) add(CableField.REVISION)
        }
    val result =
        when {
            differences.isNotEmpty() -> CableCompatibility.DIVERGENT
            missing.isEmpty() -> CableCompatibility.COMPATIBLE
            else -> CableCompatibility.UNKNOWN
        }
    return CableComparison(first, second, result, differences, missing)
}

fun compareRoms(
    first: ByteArray,
    firstSource: String?,
    second: ByteArray,
    secondSource: String?,
): CableComparison {
    if (runCatching { LocalCable.validate(first) }.isFailure ||
        runCatching { LocalCable.validate(second) }.isFailure
    ) {
        return CableComparison(null, null, CableCompatibility.UNKNOWN, missing = listOf(CableField.TITLE))
    }
    val firstIdentity = RomIdentity.parse(first, firstSource)
    val secondIdentity = RomIdentity.parse(second, secondSource)
    if (firstIdentity == null || secondIdentity == null) {
        return CableComparison(null, null, CableCompatibility.UNKNOWN, missing = listOf(CableField.TITLE))
    }
    return compareRomIdentities(firstIdentity, secondIdentity)
}
