package com.ajayrajesh.musify.audio.studio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Clean-room AutoEQ Headphone Profile Catalog, Safe `ParametricEQ.txt` Parser,
 * and Zero-GC 64-bit RBJ Parametric Equalizer.
 *
 * - Ships with curated offline target curves for popular headphones & earbuds (works with
 *   zero network access and zero telemetry).
 * - Parses user-imported AutoEQ `ParametricEQ.txt` files with strict size and bounds checks.
 * - Automatically bypasses near-flat bands (`|gainDb| < 0.05`) to save mobile CPU & battery.
 */
enum class ParametricBandType {
    PEAKING,
    LOW_SHELF,
    HIGH_SHELF
}

data class ParametricBand(
    val type: ParametricBandType,
    val frequencyHz: Double,
    val gainDb: Double,
    val q: Double
)

data class AutoEqProfile(
    val id: String,
    val name: String,
    val brand: String,
    val formFactor: String,
    val preampDb: Double,
    val bands: List<ParametricBand>
)

object AutoEqProfileCatalog {
    const val MAX_IMPORT_BYTES = 64 * 1024
    const val MAX_BANDS = 32
    const val FLAT_BAND_SKIP_DB = 0.05

    val builtInProfiles: List<AutoEqProfile> = listOf(
        AutoEqProfile(
            id = "musify:flat",
            name = "Flat Reference (Bypass)",
            brand = "Musify",
            formFactor = "Reference",
            preampDb = 0.0,
            bands = emptyList()
        ),
        AutoEqProfile(
            id = "autoeq:sony-wh1000xm5",
            name = "Sony WH-1000XM5",
            brand = "Sony",
            formFactor = "Over-Ear",
            preampDb = -5.6,
            bands = listOf(
                ParametricBand(ParametricBandType.LOW_SHELF, 105.0, -3.8, 0.71),
                ParametricBand(ParametricBandType.PEAKING, 195.0, -4.2, 0.85),
                ParametricBand(ParametricBandType.PEAKING, 920.0, 2.4, 1.40),
                ParametricBand(ParametricBandType.PEAKING, 2_850.0, 4.9, 1.80),
                ParametricBand(ParametricBandType.PEAKING, 5_600.0, 3.1, 2.50),
                ParametricBand(ParametricBandType.HIGH_SHELF, 10_000.0, 2.0, 0.71)
            )
        ),
        AutoEqProfile(
            id = "autoeq:sony-wh1000xm4",
            name = "Sony WH-1000XM4",
            brand = "Sony",
            formFactor = "Over-Ear",
            preampDb = -6.0,
            bands = listOf(
                ParametricBand(ParametricBandType.LOW_SHELF, 105.0, -4.5, 0.71),
                ParametricBand(ParametricBandType.PEAKING, 220.0, -3.6, 0.90),
                ParametricBand(ParametricBandType.PEAKING, 1_150.0, 2.1, 1.50),
                ParametricBand(ParametricBandType.PEAKING, 3_100.0, 5.4, 1.70),
                ParametricBand(ParametricBandType.PEAKING, 6_400.0, -2.2, 3.00),
                ParametricBand(ParametricBandType.HIGH_SHELF, 10_500.0, 2.8, 0.71)
            )
        ),
        AutoEqProfile(
            id = "autoeq:sony-wf1000xm5",
            name = "Sony WF-1000XM5",
            brand = "Sony",
            formFactor = "TWS",
            preampDb = -4.2,
            bands = listOf(
                ParametricBand(ParametricBandType.LOW_SHELF, 105.0, -2.0, 0.71),
                ParametricBand(ParametricBandType.PEAKING, 240.0, -2.4, 1.00),
                ParametricBand(ParametricBandType.PEAKING, 3_000.0, 3.4, 1.60),
                ParametricBand(ParametricBandType.PEAKING, 6_200.0, 2.6, 2.20),
                ParametricBand(ParametricBandType.HIGH_SHELF, 11_000.0, 1.8, 0.71)
            )
        ),
        AutoEqProfile(
            id = "autoeq:samsung-buds2-pro",
            name = "Samsung Galaxy Buds2 Pro",
            brand = "Samsung",
            formFactor = "TWS",
            preampDb = -2.8,
            bands = listOf(
                ParametricBand(ParametricBandType.LOW_SHELF, 95.0, -1.2, 0.71),
                ParametricBand(ParametricBandType.PEAKING, 450.0, 1.1, 1.20),
                ParametricBand(ParametricBandType.PEAKING, 3_200.0, 1.8, 2.00),
                ParametricBand(ParametricBandType.PEAKING, 7_600.0, -3.4, 3.40),
                ParametricBand(ParametricBandType.HIGH_SHELF, 12_000.0, 1.5, 0.71)
            )
        ),
        AutoEqProfile(
            id = "autoeq:samsung-buds3-pro",
            name = "Samsung Galaxy Buds3 Pro",
            brand = "Samsung",
            formFactor = "TWS",
            preampDb = -3.4,
            bands = listOf(
                ParametricBand(ParametricBandType.LOW_SHELF, 105.0, -2.4, 0.71),
                ParametricBand(ParametricBandType.PEAKING, 280.0, -1.5, 1.10),
                ParametricBand(ParametricBandType.PEAKING, 2_700.0, 2.4, 1.80),
                ParametricBand(ParametricBandType.PEAKING, 6_800.0, -2.8, 3.20),
                ParametricBand(ParametricBandType.HIGH_SHELF, 11_500.0, 1.2, 0.71)
            )
        ),
        AutoEqProfile(
            id = "autoeq:apple-airpods-pro-2",
            name = "Apple AirPods Pro 2",
            brand = "Apple",
            formFactor = "TWS",
            preampDb = -2.4,
            bands = listOf(
                ParametricBand(ParametricBandType.LOW_SHELF, 85.0, 1.2, 0.71),
                ParametricBand(ParametricBandType.PEAKING, 310.0, -1.3, 1.20),
                ParametricBand(ParametricBandType.PEAKING, 2_600.0, 1.9, 1.70),
                ParametricBand(ParametricBandType.PEAKING, 5_500.0, -1.6, 2.80),
                ParametricBand(ParametricBandType.HIGH_SHELF, 10_000.0, 1.4, 0.71)
            )
        ),
        AutoEqProfile(
            id = "autoeq:oneplus-buds-pro-2",
            name = "OnePlus Buds Pro 2",
            brand = "OnePlus",
            formFactor = "TWS",
            preampDb = -5.2,
            bands = listOf(
                ParametricBand(ParametricBandType.LOW_SHELF, 110.0, -4.5, 0.71),
                ParametricBand(ParametricBandType.PEAKING, 260.0, -2.2, 1.00),
                ParametricBand(ParametricBandType.PEAKING, 1_800.0, 2.8, 1.40),
                ParametricBand(ParametricBandType.PEAKING, 4_200.0, 3.6, 2.00),
                ParametricBand(ParametricBandType.PEAKING, 8_200.0, -3.2, 3.50)
            )
        ),
        AutoEqProfile(
            id = "autoeq:nothing-ear",
            name = "Nothing Ear",
            brand = "Nothing",
            formFactor = "TWS",
            preampDb = -4.1,
            bands = listOf(
                ParametricBand(ParametricBandType.LOW_SHELF, 100.0, -2.9, 0.71),
                ParametricBand(ParametricBandType.PEAKING, 350.0, -1.4, 1.10),
                ParametricBand(ParametricBandType.PEAKING, 2_900.0, 3.1, 1.70),
                ParametricBand(ParametricBandType.PEAKING, 7_200.0, -2.5, 3.00)
            )
        ),
        AutoEqProfile(
            id = "autoeq:boat-nirvana-ion",
            name = "boAt Nirvana Ion",
            brand = "boAt",
            formFactor = "TWS",
            preampDb = -6.2,
            bands = listOf(
                ParametricBand(ParametricBandType.LOW_SHELF, 115.0, -5.5, 0.71),
                ParametricBand(ParametricBandType.PEAKING, 240.0, -3.8, 0.90),
                ParametricBand(ParametricBandType.PEAKING, 1_400.0, 3.2, 1.30),
                ParametricBand(ParametricBandType.PEAKING, 3_400.0, 4.8, 1.80),
                ParametricBand(ParametricBandType.HIGH_SHELF, 9_500.0, 2.4, 0.71)
            )
        ),
        AutoEqProfile(
            id = "autoeq:boat-airdopes-141",
            name = "boAt Airdopes 141",
            brand = "boAt",
            formFactor = "TWS",
            preampDb = -6.5,
            bands = listOf(
                ParametricBand(ParametricBandType.LOW_SHELF, 120.0, -6.0, 0.71),
                ParametricBand(ParametricBandType.PEAKING, 280.0, -3.5, 0.95),
                ParametricBand(ParametricBandType.PEAKING, 1_600.0, 3.4, 1.25),
                ParametricBand(ParametricBandType.PEAKING, 3_600.0, 5.1, 1.90),
                ParametricBand(ParametricBandType.HIGH_SHELF, 10_000.0, 2.6, 0.71)
            )
        ),
        AutoEqProfile(
            id = "autoeq:sennheiser-hd600",
            name = "Sennheiser HD 600",
            brand = "Sennheiser",
            formFactor = "Open-Back",
            preampDb = -5.5,
            bands = listOf(
                ParametricBand(ParametricBandType.LOW_SHELF, 105.0, 5.2, 0.71),
                ParametricBand(ParametricBandType.PEAKING, 180.0, -1.6, 1.10),
                ParametricBand(ParametricBandType.PEAKING, 3_400.0, -2.4, 2.40),
                ParametricBand(ParametricBandType.HIGH_SHELF, 11_000.0, 1.8, 0.71)
            )
        ),
        AutoEqProfile(
            id = "autoeq:sennheiser-hd650",
            name = "Sennheiser HD 650 / HD 6XX",
            brand = "Sennheiser",
            formFactor = "Open-Back",
            preampDb = -5.8,
            bands = listOf(
                ParametricBand(ParametricBandType.LOW_SHELF, 105.0, 5.5, 0.71),
                ParametricBand(ParametricBandType.PEAKING, 220.0, -2.1, 0.90),
                ParametricBand(ParametricBandType.PEAKING, 3_200.0, -1.4, 2.10),
                ParametricBand(ParametricBandType.PEAKING, 5_600.0, 2.2, 2.40),
                ParametricBand(ParametricBandType.HIGH_SHELF, 10_500.0, 2.5, 0.71)
            )
        ),
        AutoEqProfile(
            id = "autoeq:sennheiser-momentum-4",
            name = "Sennheiser Momentum 4",
            brand = "Sennheiser",
            formFactor = "Over-Ear",
            preampDb = -4.6,
            bands = listOf(
                ParametricBand(ParametricBandType.LOW_SHELF, 105.0, -3.4, 0.71),
                ParametricBand(ParametricBandType.PEAKING, 210.0, -2.1, 1.00),
                ParametricBand(ParametricBandType.PEAKING, 1_500.0, 1.9, 1.50),
                ParametricBand(ParametricBandType.PEAKING, 3_600.0, 3.8, 2.00),
                ParametricBand(ParametricBandType.PEAKING, 7_500.0, -2.4, 3.20)
            )
        ),
        AutoEqProfile(
            id = "autoeq:ath-m50x",
            name = "Audio-Technica ATH-M50x",
            brand = "Audio-Technica",
            formFactor = "Over-Ear",
            preampDb = -4.8,
            bands = listOf(
                ParametricBand(ParametricBandType.LOW_SHELF, 105.0, -2.4, 0.71),
                ParametricBand(ParametricBandType.PEAKING, 260.0, -3.2, 1.10),
                ParametricBand(ParametricBandType.PEAKING, 1_200.0, 2.4, 1.60),
                ParametricBand(ParametricBandType.PEAKING, 4_400.0, -3.8, 2.80),
                ParametricBand(ParametricBandType.PEAKING, 6_400.0, 3.2, 2.50)
            )
        ),
        AutoEqProfile(
            id = "autoeq:beyerdynamic-dt770",
            name = "Beyerdynamic DT 770 Pro",
            brand = "Beyerdynamic",
            formFactor = "Over-Ear",
            preampDb = -5.2,
            bands = listOf(
                ParametricBand(ParametricBandType.LOW_SHELF, 95.0, 2.2, 0.71),
                ParametricBand(ParametricBandType.PEAKING, 215.0, 3.6, 1.70),
                ParametricBand(ParametricBandType.PEAKING, 3_900.0, 2.8, 2.10),
                ParametricBand(ParametricBandType.PEAKING, 8_400.0, -5.8, 3.50)
            )
        ),
        AutoEqProfile(
            id = "autoeq:bose-qc-ultra",
            name = "Bose QuietComfort Ultra",
            brand = "Bose",
            formFactor = "Over-Ear",
            preampDb = -4.5,
            bands = listOf(
                ParametricBand(ParametricBandType.LOW_SHELF, 105.0, -3.2, 0.71),
                ParametricBand(ParametricBandType.PEAKING, 250.0, -1.8, 1.00),
                ParametricBand(ParametricBandType.PEAKING, 2_700.0, 3.5, 1.80),
                ParametricBand(ParametricBandType.PEAKING, 6_500.0, -2.6, 3.10)
            )
        ),
        AutoEqProfile(
            id = "autoeq:jbl-tune-760nc",
            name = "JBL Tune 760NC",
            brand = "JBL",
            formFactor = "Over-Ear",
            preampDb = -3.6,
            bands = listOf(
                ParametricBand(ParametricBandType.LOW_SHELF, 100.0, -1.9, 0.71),
                ParametricBand(ParametricBandType.PEAKING, 320.0, -1.6, 1.10),
                ParametricBand(ParametricBandType.PEAKING, 2_800.0, 2.4, 1.70),
                ParametricBand(ParametricBandType.HIGH_SHELF, 10_000.0, 1.8, 0.71)
            )
        ),
        AutoEqProfile(
            id = "autoeq:moondrop-chu-2",
            name = "Moondrop Chu II",
            brand = "Moondrop",
            formFactor = "IEM",
            preampDb = -2.2,
            bands = listOf(
                ParametricBand(ParametricBandType.LOW_SHELF, 105.0, -1.0, 0.71),
                ParametricBand(ParametricBandType.PEAKING, 2_500.0, 1.4, 1.80),
                ParametricBand(ParametricBandType.PEAKING, 5_800.0, -2.0, 3.20),
                ParametricBand(ParametricBandType.HIGH_SHELF, 11_000.0, 1.2, 0.71)
            )
        ),
        AutoEqProfile(
            id = "autoeq:tangzu-waner",
            name = "Tangzu Wan'er S.G",
            brand = "Tangzu",
            formFactor = "IEM",
            preampDb = -2.5,
            bands = listOf(
                ParametricBand(ParametricBandType.LOW_SHELF, 95.0, 1.1, 0.71),
                ParametricBand(ParametricBandType.PEAKING, 420.0, -1.2, 1.10),
                ParametricBand(ParametricBandType.PEAKING, 3_100.0, 1.8, 1.90),
                ParametricBand(ParametricBandType.HIGH_SHELF, 10_500.0, 1.6, 0.71)
            )
        ),
        AutoEqProfile(
            id = "autoeq:truthear-hexa",
            name = "Truthear Hexa",
            brand = "Truthear",
            formFactor = "IEM",
            preampDb = -3.4,
            bands = listOf(
                ParametricBand(ParametricBandType.LOW_SHELF, 105.0, 3.1, 0.71),
                ParametricBand(ParametricBandType.PEAKING, 1_900.0, 1.2, 1.60),
                ParametricBand(ParametricBandType.PEAKING, 5_400.0, -1.5, 2.80)
            )
        ),
        AutoEqProfile(
            id = "autoeq:apple-earpods",
            name = "Apple EarPods",
            brand = "Apple",
            formFactor = "Earbud",
            preampDb = -6.0,
            bands = listOf(
                ParametricBand(ParametricBandType.LOW_SHELF, 105.0, 5.8, 0.71),
                ParametricBand(ParametricBandType.PEAKING, 380.0, -2.4, 1.00),
                ParametricBand(ParametricBandType.PEAKING, 2_400.0, 2.2, 1.60),
                ParametricBand(ParametricBandType.HIGH_SHELF, 10_000.0, 3.0, 0.71)
            )
        )
    )

    fun findById(id: String?): AutoEqProfile? {
        if (id.isNullOrBlank()) return null
        return builtInProfiles.firstOrNull { it.id == id }
    }

    fun search(query: String): List<AutoEqProfile> {
        val tokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return builtInProfiles
        return builtInProfiles.filter { profile ->
            val haystack = "${profile.name} ${profile.brand} ${profile.formFactor}".lowercase()
            tokens.all { haystack.contains(it) }
        }
    }

    /**
     * Parses a standard AutoEQ `ParametricEQ.txt` payload cleanly and safely.
     * Supports `Preamp:` plus `PK`, `LSC`/`LS`, and `HSC`/`HS` filter lines.
     */
    fun parseParametricEqText(
        rawText: String,
        profileName: String = "Custom AutoEQ",
        id: String = "custom:autoeq"
    ): AutoEqProfile? {
        if (rawText.isBlank() || rawText.length > MAX_IMPORT_BYTES) return null
        var preampDb = 0.0
        val bands = mutableListOf<ParametricBand>()

        val preampRegex = Regex("""(?i)^\s*Preamp\s*:\s*([+-]?\d+(?:\.\d+)?)\s*dB\b""")
        val filterRegex = Regex(
            """(?i)^\s*Filter\s+\d+\s*:\s*ON\s+(PK|LSC|LS|HSC|HS)\s+Fc\s+(\d+(?:\.\d+)?)\s*Hz\s+Gain\s+([+-]?\d+(?:\.\d+)?)\s*dB\s+Q\s+(\d+(?:\.\d+)?)"""
        )

        for (line in rawText.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue

            val pMatch = preampRegex.find(trimmed)
            if (pMatch != null) {
                preampDb = pMatch.groupValues[1].toDoubleOrNull()?.coerceIn(-24.0, 12.0) ?: 0.0
                continue
            }

            val fMatch = filterRegex.find(trimmed)
            if (fMatch != null && bands.size < MAX_BANDS) {
                val type = when (fMatch.groupValues[1].uppercase()) {
                    "LSC", "LS" -> ParametricBandType.LOW_SHELF
                    "HSC", "HS" -> ParametricBandType.HIGH_SHELF
                    else -> ParametricBandType.PEAKING
                }
                val fc = fMatch.groupValues[2].toDoubleOrNull()?.coerceIn(10.0, 24_000.0) ?: continue
                val gain = fMatch.groupValues[3].toDoubleOrNull()?.coerceIn(-24.0, 24.0) ?: continue
                val q = fMatch.groupValues[4].toDoubleOrNull()?.coerceIn(0.1, 20.0) ?: continue
                bands.add(ParametricBand(type, fc, gain, q))
            }
        }

        if (bands.isEmpty() && abs(preampDb) < FLAT_BAND_SKIP_DB) return null
        return AutoEqProfile(
            id = id,
            name = profileName.trim().ifBlank { "Custom AutoEQ" },
            brand = "Custom",
            formFactor = "Imported",
            preampDb = preampDb,
            bands = bands
        )
    }
}

/**
 * Zero-GC 64-bit RBJ biquad parametric equalizer chain.
 * Automatically skips near-flat bands (`|gainDb| < 0.05 dB`) and guards every filter state
 * against non-finite values so a bad profile can never silence playback.
 */
class ParametricEqProcessor {
    private var sampleRate: Int = 48_000
    private var activeProfile: AutoEqProfile? = null
    private var preampLinear: Double = 1.0

    // Flattened per-band arrays for zero object indirection in the inner loop.
    private var bandCount: Int = 0
    private var b0 = DoubleArray(0)
    private var b1 = DoubleArray(0)
    private var b2 = DoubleArray(0)
    private var a1 = DoubleArray(0)
    private var a2 = DoubleArray(0)

    // Direct Form II Transposed state (numerically superior in 64-bit float).
    private var z1L = DoubleArray(0)
    private var z2L = DoubleArray(0)
    private var z1R = DoubleArray(0)
    private var z2R = DoubleArray(0)

    fun configure(newSampleRate: Int) {
        sampleRate = newSampleRate.coerceIn(8_000, 192_000)
        rebuildCoefficients()
    }

    fun setProfile(profile: AutoEqProfile?) {
        if (profile == activeProfile) return
        activeProfile = profile
        rebuildCoefficients()
    }

    fun currentProfile(): AutoEqProfile? = activeProfile

    fun activeBandCount(): Int = bandCount

    fun canBypass(): Boolean =
        bandCount == 0 && abs(preampLinear - 1.0) < 1e-4

    fun reset() {
        z1L.fill(0.0)
        z2L.fill(0.0)
        z1R.fill(0.0)
        z2R.fill(0.0)
    }

    fun processFrame(frame: DoubleArray) {
        if (frame.size < 2 || canBypass()) return
        var l = (if (frame[0].isFinite()) frame[0] else 0.0) * preampLinear
        var r = (if (frame[1].isFinite()) frame[1] else 0.0) * preampLinear

        for (i in 0 until bandCount) {
            val cb0 = b0[i]
            val cb1 = b1[i]
            val cb2 = b2[i]
            val ca1 = a1[i]
            val ca2 = a2[i]

            val yL = cb0 * l + z1L[i]
            val nz1L = cb1 * l - ca1 * yL + z2L[i]
            val nz2L = cb2 * l - ca2 * yL
            if (yL.isFinite() && nz1L.isFinite() && nz2L.isFinite()) {
                z1L[i] = nz1L
                z2L[i] = nz2L
                l = yL
            } else {
                z1L[i] = 0.0
                z2L[i] = 0.0
            }

            val yR = cb0 * r + z1R[i]
            val nz1R = cb1 * r - ca1 * yR + z2R[i]
            val nz2R = cb2 * r - ca2 * yR
            if (yR.isFinite() && nz1R.isFinite() && nz2R.isFinite()) {
                z1R[i] = nz1R
                z2R[i] = nz2R
                r = yR
            } else {
                z1R[i] = 0.0
                z2R[i] = 0.0
            }
        }

        frame[0] = l
        frame[1] = r
    }

    private fun rebuildCoefficients() {
        val profile = activeProfile
        if (profile == null) {
            bandCount = 0
            preampLinear = 1.0
            return
        }
        val clampedPreamp = profile.preampDb.takeIf { it.isFinite() }?.coerceIn(-24.0, 12.0) ?: 0.0
        preampLinear = 10.0.pow(clampedPreamp / 20.0).coerceIn(0.0625, 4.0)

        val nyquist = sampleRate * 0.48
        val activeBands = profile.bands
            .filter {
                it.gainDb.isFinite() &&
                    abs(it.gainDb) >= AutoEqProfileCatalog.FLAT_BAND_SKIP_DB &&
                    it.frequencyHz.isFinite() &&
                    it.frequencyHz in 10.0..nyquist &&
                    it.q.isFinite() &&
                    it.q > 0.05
            }
            .take(AutoEqProfileCatalog.MAX_BANDS)

        val n = activeBands.size
        // Shrink bandCount to 0 before reallocating arrays so a concurrent audio-thread frame cannot index past array bounds.
        bandCount = 0
        b0 = DoubleArray(n)
        b1 = DoubleArray(n)
        b2 = DoubleArray(n)
        a1 = DoubleArray(n)
        a2 = DoubleArray(n)
        z1L = DoubleArray(n)
        z2L = DoubleArray(n)
        z1R = DoubleArray(n)
        z2R = DoubleArray(n)

        for (i in 0 until n) {
            val band = activeBands[i]
            val fc = band.frequencyHz.coerceIn(10.0, nyquist)
            val gainDb = band.gainDb.coerceIn(-24.0, 24.0)
            val q = band.q.coerceIn(0.1, 20.0)
            val w0 = 2.0 * PI * fc / sampleRate.toDouble()
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val a = 10.0.pow(gainDb / 40.0)

            val rb0: Double
            val rb1: Double
            val rb2: Double
            val ra0: Double
            val ra1: Double
            val ra2: Double

            when (band.type) {
                ParametricBandType.PEAKING -> {
                    val alpha = sinW0 / (2.0 * q)
                    rb0 = 1.0 + alpha * a
                    rb1 = -2.0 * cosW0
                    rb2 = 1.0 - alpha * a
                    ra0 = 1.0 + alpha / a
                    ra1 = -2.0 * cosW0
                    ra2 = 1.0 - alpha / a
                }
                ParametricBandType.LOW_SHELF -> {
                    val disc = (a + 1.0 / a) * (1.0 / q - 1.0) + 2.0
                    val alpha = if (disc > 0.0) sinW0 * 0.5 * sqrt(disc) else sinW0 / (2.0 * q)
                    val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                    rb0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)
                    rb1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)
                    rb2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)
                    ra0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
                    ra1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0)
                    ra2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha
                }
                ParametricBandType.HIGH_SHELF -> {
                    val disc = (a + 1.0 / a) * (1.0 / q - 1.0) + 2.0
                    val alpha = if (disc > 0.0) sinW0 * 0.5 * sqrt(disc) else sinW0 / (2.0 * q)
                    val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                    rb0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)
                    rb1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)
                    rb2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)
                    ra0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
                    ra1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0)
                    ra2 = (a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha
                }
            }

            if (ra0.isFinite() && abs(ra0) > 1e-12) {
                b0[i] = rb0 / ra0
                b1[i] = rb1 / ra0
                b2[i] = rb2 / ra0
                a1[i] = ra1 / ra0
                a2[i] = ra2 / ra0
            } else {
                b0[i] = 1.0
                b1[i] = 0.0
                b2[i] = 0.0
                a1[i] = 0.0
                a2[i] = 0.0
            }
        }
        bandCount = n
    }
}
