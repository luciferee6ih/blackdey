package com.uacspoofer.mobile.engine.direct.shape

enum class SplitMode {
    NONE,
    SNI_MID,
    SNI_BRACKET,
    FIRST_BYTE_PLUS_SNI,
    SMALL_CHUNKS,
}

data class ShapeRecipe(
    val id: String,
    val labelFa: String,
    val splitMode: SplitMode,
    val chunkMinBytes: Int = 0,
    val chunkMaxBytes: Int = 0,
    val maxChunks: Int = 8,
    val recordFragments: Int = 1,
    val delayMinMs: Int = 0,
    val delayMaxMs: Int = 0,
    val firstRecordVersion: Int? = null,
    val paddingBytes: Int = 0,
    val xrayFragPackets: String? = null,
    val xrayFragLengths: String? = null,
    val xrayFragDelays: String? = null,
    val xrayMaxSplit: Int = 0,
) {
    val mapsCleanlyToXray: Boolean
        get() = xrayFragPackets != null &&
            xrayFragLengths != null &&
            xrayFragDelays != null &&
            recordFragments <= 1 &&
            firstRecordVersion == null &&
            paddingBytes == 0
}

object ShapeBook {
    val recipes: List<ShapeRecipe> = listOf(
        ShapeRecipe(
            id = "s01",
            labelFa = "تکه‌تکه کوچک TLS",
            splitMode = SplitMode.SMALL_CHUNKS,
            chunkMinBytes = 8,
            chunkMaxBytes = 20,
            maxChunks = 8,
            delayMinMs = 1,
            delayMaxMs = 3,
            xrayFragPackets = "tlshello",
            xrayFragLengths = "8-20",
            xrayFragDelays = "1-3",
            xrayMaxSplit = 8,
        ),
        ShapeRecipe(
            id = "s02",
            labelFa = "برش میانه نام دامنه",
            splitMode = SplitMode.SNI_MID,
            delayMinMs = 1,
            delayMaxMs = 2,
        ),
        ShapeRecipe(
            id = "s03",
            labelFa = "دوتکه رکورد در SNI",
            splitMode = SplitMode.SNI_MID,
            recordFragments = 2,
            delayMinMs = 1,
            delayMaxMs = 2,
        ),
        ShapeRecipe(
            id = "s04",
            labelFa = "بایت اول + برش SNI",
            splitMode = SplitMode.FIRST_BYTE_PLUS_SNI,
            delayMinMs = 1,
            delayMaxMs = 3,
        ),
        ShapeRecipe(
            id = "s05",
            labelFa = "رکورد سه‌تکه با نسخه TLS 1.0",
            splitMode = SplitMode.SNI_BRACKET,
            recordFragments = 3,
            firstRecordVersion = 0x0301,
            delayMinMs = 1,
            delayMaxMs = 3,
        ),
        ShapeRecipe(
            id = "s06",
            labelFa = "تکه‌تکه متوسط TLS",
            splitMode = SplitMode.SMALL_CHUNKS,
            chunkMinBytes = 24,
            chunkMaxBytes = 48,
            maxChunks = 6,
            delayMinMs = 1,
            delayMaxMs = 2,
            xrayFragPackets = "tlshello",
            xrayFragLengths = "24-48",
            xrayFragDelays = "1-2",
            xrayMaxSplit = 6,
        ),
        ShapeRecipe(
            id = "s07",
            labelFa = "محاصره کامل SNI",
            splitMode = SplitMode.SNI_BRACKET,
            delayMinMs = 2,
            delayMaxMs = 5,
        ),
        ShapeRecipe(
            id = "s08",
            labelFa = "رکورد چهاربخشی با تاخیر",
            splitMode = SplitMode.SMALL_CHUNKS,
            chunkMinBytes = 16,
            chunkMaxBytes = 36,
            maxChunks = 8,
            recordFragments = 4,
            delayMinMs = 2,
            delayMaxMs = 4,
        ),
        ShapeRecipe(
            id = "s09",
            labelFa = "پدینگ سبک + برش رکورد",
            splitMode = SplitMode.SNI_MID,
            recordFragments = 2,
            paddingBytes = 128,
            delayMinMs = 1,
            delayMaxMs = 3,
        ),
        ShapeRecipe(
            id = "s10",
            labelFa = "تکه‌تکه ریز پرسرعت",
            splitMode = SplitMode.SMALL_CHUNKS,
            chunkMinBytes = 4,
            chunkMaxBytes = 12,
            maxChunks = 10,
            delayMinMs = 0,
            delayMaxMs = 2,
            xrayFragPackets = "tlshello",
            xrayFragLengths = "4-12",
            xrayFragDelays = "0-2",
            xrayMaxSplit = 10,
        ),
        ShapeRecipe(
            id = "s11",
            labelFa = "پدینگ سنگین + نسخه 1.0",
            splitMode = SplitMode.SNI_BRACKET,
            recordFragments = 2,
            firstRecordVersion = 0x0301,
            paddingBytes = 256,
            delayMinMs = 2,
            delayMaxMs = 5,
        ),
        ShapeRecipe(
            id = "s12",
            labelFa = "تکه‌تکه درشت با تاخیر",
            splitMode = SplitMode.SMALL_CHUNKS,
            chunkMinBytes = 48,
            chunkMaxBytes = 96,
            maxChunks = 5,
            delayMinMs = 2,
            delayMaxMs = 6,
            xrayFragPackets = "tlshello",
            xrayFragLengths = "48-96",
            xrayFragDelays = "2-6",
            xrayMaxSplit = 5,
        ),
    )

    private val byId = recipes.associateBy { it.id }

    fun findById(id: String): ShapeRecipe? = byId[id]
}
