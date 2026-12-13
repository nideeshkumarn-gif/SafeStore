package com.safestore.app.data

import java.security.SecureRandom

/** A saved login. Stored inside the encrypted vault metadata (meta.enc), never in plain form. */
data class PasswordEntry(
    val id: String,
    val title: String,
    val username: String,
    val password: String,
    val url: String,
    val note: String,
    val category: String,
    val updatedAt: Long,
)

/** key to display name */
val PasswordCategories: List<Pair<String, String>> = listOf(
    "login" to "Website",
    "email" to "Email",
    "bank" to "Banking",
    "app" to "App / PIN",
    "wifi" to "Wi-Fi",
    "other" to "Other",
)

fun categoryName(key: String): String = PasswordCategories.firstOrNull { it.first == key }?.second ?: "Other"

/** Quick title chips per category. */
val PasswordTitleSuggestions: Map<String, List<String>> = mapOf(
    "login" to listOf("Google", "Amazon", "Flipkart", "IRCTC", "Facebook", "Instagram"),
    "email" to listOf("Gmail", "Outlook", "Official email"),
    "bank" to listOf("Net banking", "UPI PIN", "ATM PIN", "Credit card PIN", "Demat"),
    "app" to listOf("DigiLocker", "mAadhaar", "Income Tax portal", "EPFO", "Phone lock"),
    "wifi" to listOf("Home Wi-Fi", "Office Wi-Fi"),
)

enum class Strength(val label: String, val score: Float) {
    WEAK("Weak", 0.25f), FAIR("Fair", 0.5f), GOOD("Good", 0.75f), STRONG("Strong", 1f)
}

private val commonPasswords = setOf(
    "password", "password1", "password123", "123456", "1234567", "12345678", "123456789",
    "1234567890", "qwerty", "qwerty123", "111111", "000000", "abc123", "iloveyou",
    "admin", "welcome", "india123", "letmein", "monkey", "dragon",
)

fun passwordStrength(p: String): Strength {
    if (p.length < 8 || p.lowercase() in commonPasswords) return Strength.WEAK
    if (p.all { it.isDigit() } && p.length < 12) return Strength.WEAK
    var classes = 0
    if (p.any { it.isLowerCase() }) classes++
    if (p.any { it.isUpperCase() }) classes++
    if (p.any { it.isDigit() }) classes++
    if (p.any { !it.isLetterOrDigit() }) classes++
    var score = 0
    if (p.length >= 12) score++
    if (p.length >= 16) score++
    if (classes >= 3) score++
    if (classes == 4) score++
    return when {
        score >= 3 -> Strength.STRONG
        score == 2 -> Strength.GOOD
        else -> Strength.FAIR
    }
}

/** How many entries use each password (only counts non-empty ones). */
fun reuseCounts(entries: List<PasswordEntry>): Map<String, Int> =
    entries.filter { it.password.isNotEmpty() }.groupingBy { it.password }.eachCount()

object PasswordGenerator {
    private const val LOWER = "abcdefghijkmnopqrstuvwxyz"   // no l
    private const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"    // no I, O
    private const val DIGITS = "23456789"                   // no 0, 1
    private const val SYMBOLS = "!@#\$%^&*-_=+?"
    private val random = SecureRandom()

    fun generate(length: Int, upper: Boolean, digits: Boolean, symbols: Boolean): String {
        val sets = buildList {
            add(LOWER)
            if (upper) add(UPPER)
            if (digits) add(DIGITS)
            if (symbols) add(SYMBOLS)
        }
        val all = sets.joinToString("")
        // At least one character from every chosen set, then fill and shuffle.
        val chars = sets.map { it[random.nextInt(it.length)] }.toMutableList()
        while (chars.size < length) chars += all[random.nextInt(all.length)]
        for (i in chars.indices.reversed()) {
            val j = random.nextInt(i + 1)
            val t = chars[i]; chars[i] = chars[j]; chars[j] = t
        }
        return chars.joinToString("")
    }
}
