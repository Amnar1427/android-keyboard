package org.futo.inputmethod.custom.clipboard

import androidx.datastore.preferences.core.booleanPreferencesKey
import org.futo.inputmethod.latin.uix.SettingsKey

/** Enables extracting one-time verification codes (OTP) into a highlighted quick-paste chip. */
val SmartOtpChipEnabledSetting = SettingsKey(
    key = booleanPreferencesKey("custom_smart_otp_chip_enabled"),
    default = true
)

/**
 * Local, offline detector for numeric one-time verification codes (OTP) copied to the clipboard.
 *
 * Handles both standalone codes (e.g. `482910`, `123-456`, `٤٨٢٩١٠`) and full SMS messages in
 * English or Arabic, converting Arabic-Indic digits to ASCII while filtering out phone numbers,
 * dates, times, URLs, and currency amounts.
 */
object SmartOtpDetector {
    private const val MAX_INPUT_LENGTH = 2_000

    private val OTP_KEYWORDS = listOf(
        // English
        "otp", "one-time", "one time", "verification", "verify", "passcode",
        "code", "pin", "login", "log in", "sign in", "security", "auth", "2fa", "mfa",
        // Arabic
        "رمز", "كود", "التحقق", "تحقق", "تأكيد", "تاكيد", "تفعيل", "دخول", "مؤقت", "المرور", "سري"
    )

    // Matches URLs, dates, times, and international/Saudi-style phone numbers to mask before scanning.
    private val NOISE_PATTERNS = listOf(
        """https?://\S+""".toRegex(RegexOption.IGNORE_CASE),
        """\b\d{4}[-/]\d{1,2}[-/]\d{1,2}\b""".toRegex(),
        """\b\d{1,2}[-/]\d{1,2}[-/]\d{2,4}\b""".toRegex(),
        """\b\d{1,2}:\d{2}(?::\d{2})?\b""".toRegex(),
        """(?:\+|00)\d[\d\s\-]{7,16}""".toRegex(),
        """\b05\d{8}\b""".toRegex()
    )

    // Standalone pure code: 4–8 digits, or two 3–4 digit halves separated by '-' or space.
    private val STANDALONE_OTP_REGEX = """^(?:\d{4,8}|\d{3}[-\s]\d{3}|\d{4}[-\s]\d{4})$""".toRegex()
    // Contextual message token: 4–8 contiguous digits or ddd-ddd / dddd-dddd.
    private val CONTEXT_OTP_REGEX = """(?<![A-Za-z0-9_])(\d{3}-\d{3}|\d{4}-\d{4}|\d{4,8})(?![A-Za-z0-9_])""".toRegex()
    private val CURRENCY_BEFORE_REGEX = """(?:\$|€|£|SAR|USD|EUR|AED|ريال|ر\.س)\s*$""".toRegex(RegexOption.IGNORE_CASE)
    private val CURRENCY_AFTER_REGEX = """^\s*(?:\$|€|£|SAR|USD|EUR|AED|ريال|ر\.س)\b""".toRegex(RegexOption.IGNORE_CASE)
    private val YEAR_ONLY_REGEX = """^(?:19|20)\d{2}$""".toRegex()

    /** Converts Arabic-Indic (`٠-٩`) and Extended Arabic-Indic (`۰-۹`) digits to ASCII `0-9`. */
    @JvmStatic
    fun normalizeDigits(input: CharSequence): String {
        val sb = StringBuilder(input.length)
        for (i in 0 until input.length) {
            val ch = input[i]
            val mapped = when (ch) {
                in '٠'..'٩' -> ('0'.code + (ch.code - '٠'.code)).toChar()
                in '۰'..'۹' -> ('0'.code + (ch.code - '۰'.code)).toChar()
                else -> ch
            }
            sb.append(mapped)
        }
        return sb.toString()
    }

    /**
     * Extracts a single OTP code as normalized ASCII digits from [rawText], or returns `null`
     * when the text does not look like a verification code or contains only non-OTP numbers.
     */
    @JvmStatic
    fun extractOtp(rawText: CharSequence?): String? {
        if (rawText.isNullOrBlank() || rawText.length > MAX_INPUT_LENGTH) return null

        val normalized = normalizeDigits(rawText).trim()
        if (normalized.isEmpty()) return null

        // Case 1: Standalone code (e.g. user tapped "Copy code" on an SMS notification).
        if (STANDALONE_OTP_REGEX.matches(normalized)) {
            val digits = normalized.replace("-", "").replace(" ", "")
            if (digits.length == 4 && YEAR_ONLY_REGEX.matches(digits)) return null
            return digits
        }

        // Case 2: Full SMS/message containing an OTP keyword.
        val lower = normalized.lowercase()
        val hasKeyword = OTP_KEYWORDS.any { lower.contains(it) }
        if (!hasKeyword) return null

        var masked = normalized
        for (pattern in NOISE_PATTERNS) {
            masked = pattern.replace(masked) { " ".repeat(it.value.length) }
        }

        var bestDigits: String? = null
        var bestScore = Int.MIN_VALUE

        for (match in CONTEXT_OTP_REGEX.findAll(masked)) {
            val start = match.range.first
            val end = match.range.last + 1

            val before = masked.substring(0, start)
            val after = masked.substring(end)
            if (CURRENCY_BEFORE_REGEX.containsMatchIn(before) || CURRENCY_AFTER_REGEX.containsMatchIn(after)) {
                continue
            }

            val rawToken = match.value
            val digits = rawToken.replace("-", "")
            if (digits.length !in 4..8) continue
            // Reject isolated calendar years in messages (e.g. copyright 2027) unless 6+ digits.
            if (digits.length == 4 && YEAR_ONLY_REGEX.matches(digits)) continue

            // Favor standard 6-digit OTPs, then 5/4/8/7-digit codes, and tokens with a hyphen split.
            var score = when (digits.length) {
                6 -> 100
                5 -> 85
                4 -> 80
                8 -> 70
                else -> 60
            }
            if (rawToken.contains('-')) score += 10

            // Prefer codes appearing close to an OTP keyword.
            val nearbyStart = (start - 36).coerceAtLeast(0)
            val nearbyEnd = (end + 36).coerceAtMost(lower.length)
            val window = lower.substring(nearbyStart, nearbyEnd)
            if (OTP_KEYWORDS.any { window.contains(it) }) {
                score += 25
            }

            if (score > bestScore) {
                bestScore = score
                bestDigits = digits
            }
        }

        return bestDigits
    }
}
