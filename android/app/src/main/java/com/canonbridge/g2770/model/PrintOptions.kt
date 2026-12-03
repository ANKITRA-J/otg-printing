package com.canonbridge.g2770.model

enum class PaperSize(
    val id: String,
    val label: String,
    val pwgMedia: String,
    val widthPt: Int,
    val heightPt: Int,
    val width600: Int,
    val height600: Int,
    val borderless: Boolean,
    val ppdName: String
) {
    A4("A4", "A4", "iso_a4_210x297mm", 595, 842, 4800, 6826, false, "A4"),
    A4_BORDERLESS("A4.bl", "A4 (Borderless)", "iso_a4_210x297mm", 595, 842, 5092, 7181, true, "A4.Borderless"),
    PHOTO_4X6("4x6", "4\" × 6\" Photo", "na_index-4x6_4x6in", 288, 432, 2239, 3411, false, "4x6"),
    PHOTO_4X6_BORDERLESS("4x6.bl", "4\" × 6\" (Borderless)", "na_index-4x6_4x6in", 288, 432, 2532, 3765, true, "4x6.Borderless"),
    PHOTO_5X7("5x7in", "5\" × 7\" Photo", "na_5x7_5x7in", 360, 504, 2839, 4011, false, "5x7"),
    PHOTO_5X7_BORDERLESS("5x7in.bl", "5\" × 7\" (Borderless)", "na_5x7_5x7in", 360, 504, 3132, 4365, true, "5x7.Borderless"),
    LETTER("Letter", "Letter", "na_letter_8.5x11in", 612, 792, 4800, 6411, false, "Letter"),
    A5("A5", "A5", "iso_a5_148x210mm", 420, 595, 3335, 4771, false, "A5"),
    LEGAL("legal", "Legal", "na_legal_8.5x14in", 612, 1008, 4800, 8211, false, "Legal");

    fun pixelSizeForDpi(dpi: Int): Pair<Int, Int> {
        val factor = dpi / 600.0
        val w = Math.round(width600 * factor).toInt().coerceAtLeast(1)
        val h = Math.round(height600 * factor).toInt().coerceAtLeast(1)
        return w to h
    }

    companion object {
        fun fromId(id: String): PaperSize = values().firstOrNull { it.id == id } ?: A4
    }
}

enum class MediaType(
    val id: String,
    val label: String,
    val canonIvecType: String
) {
    PLAIN("plain", "Plain Paper", "stationery"),
    GLOSSY_GOLD("glossygold", "Photo Paper Plus Glossy II", "custom-media-type-canon-3"),
    GLOSSY_PAPER("glossypaper", "Glossy Photo Paper", "custom-media-type-canon-14"),
    MATTE("matte", "Matte Photo Paper", "custom-media-type-canon-15"),
    PHOTO_PAPER("photopaper", "Photo Paper", "photographic"),
    HIGH_RES("highres", "High Resolution Paper", "custom-media-type-canon-9");

    companion object {
        fun fromId(id: String): MediaType = values().firstOrNull { it.id == id } ?: PLAIN
    }
}

enum class ColorMode(val id: String, val label: String, val ippColorMode: String, val ivecColorMode: String) {
    COLOR("color", "Color", "color", "color"),
    BW("bw", "B&W", "monochrome", "monochrome")
}

enum class QualityMode(val label: String, val dpi: Int, val ippQuality: Int) {
    FAST_300("Fast / Standard (300 DPI)", 300, 4),
    HIGH_600("High / Photo (600 DPI)", 600, 5)
}

enum class PageSet(val label: String) {
    ALL("All"),
    ODD("Odd"),
    EVEN("Even")
}

enum class PageOrder(val label: String) {
    NORMAL("First to Last"),
    REVERSE("Reverse")
}

enum class AppThemeMode(val label: String) {
    SYSTEM("Auto"),
    LIGHT("Light"),
    DARK("Dark")
}

enum class TransportPreference(val label: String) {
    AUTO("Automatic"),
    IPP_USB("Standard IPP"),
    CANON_IVEC("Canon Direct"),
    SHRIKE_WIFI("Shrike-Fi Wi-Fi"),
    CLOUD_BRIDGE("Remote Server")
}

data class PrintOptions(
    val paperSize: PaperSize = PaperSize.A4,
    val mediaType: MediaType = MediaType.PLAIN,
    val colorMode: ColorMode = ColorMode.COLOR,
    val quality: QualityMode = QualityMode.HIGH_600,
    val copies: Int = 1,
    val pageSet: PageSet = PageSet.ALL,
    val pageRanges: String = "",
    val pageOrder: PageOrder = PageOrder.NORMAL,
    val fitToPage: Boolean = true,
    val transport: TransportPreference = TransportPreference.AUTO,
    val fastPhotoMode: Boolean = false
)

data class PrinterSnapshot(
    val usbAttached: Boolean = false,
    val permissionGranted: Boolean = false,
    val permissionDenied: Boolean = false,
    val probed: Boolean = false,
    val deviceName: String = "",
    val vidPid: String = "",
    val serialNumber: String = "",
    val ieee1284Id: String = "",
    val supportsIppUsb: Boolean = false,
    val ippVerified: Boolean = false,
    val supportsCanonIvec: Boolean = false,
    val printerState: String = "disconnected",
    val stateReasons: String = "",
    val paperEmpty: Boolean = false,
    val portError: Boolean = false,
    val markerNames: List<String> = emptyList(),
    val markerLevels: List<Int> = emptyList(),
    val supportedFormats: List<String> = emptyList(),
    val supportedResolutions: List<Int> = emptyList(),
    val activeDetail: String = "Connect Canon G2770 over USB-C"
)

data class PrintJobHistoryItem(
    val id: String,
    val title: String,
    val transportUsed: String,
    val summary: String,
    val bytesSent: Long,
    val status: String,
    val detail: String,
    val timestampMs: Long = System.currentTimeMillis()
)
