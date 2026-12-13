package com.safestore.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** One file (page) inside a document, e.g. the front side of an ID card. */
data class DocFile(val id: String, val mime: String, val name: String, val size: Long)

data class VaultDoc(
    val id: String,
    val folderId: String,
    val title: String,
    val files: List<DocFile>,
    val addedAt: Long,
    val expiry: Long?,      // UTC midnight of the expiry / due / warranty date
    val note: String,
    val favorite: Boolean,
    /** Position chosen by dragging in the folder; null = never arranged (newest first). */
    val order: Long? = null,
)

data class VaultFolder(
    val id: String,
    val name: String,
    val icon: String,
    val color: Long,
    val createdAt: Long,
)

data class VaultData(
    val folders: List<VaultFolder> = emptyList(),
    val docs: List<VaultDoc> = emptyList(),
    val passwords: List<PasswordEntry> = emptyList(),
)

val FolderColors: List<Long> = listOf(
    0xFF5B8DEF, 0xFFF2A65A, 0xFF4CC9A6, 0xFFEF6F7A, 0xFF9B7BEA,
    0xFF3FB8D9, 0xFFC9A26B, 0xFF7AA95C, 0xFF8C9BAB, 0xFFE57BC1,
)

fun defaultFolders(): List<VaultFolder> {
    val now = System.currentTimeMillis()
    return listOf(
        VaultFolder("ids", "Identity & IDs", "badge", 0xFF5B8DEF, now),
        VaultFolder("bills", "Bills & Utilities", "receipt", 0xFFF2A65A, now),
        VaultFolder("receipts", "Receipts & Warranty", "shopping", 0xFF4CC9A6, now),
        VaultFolder("medical", "Medical", "medical", 0xFFEF6F7A, now),
        VaultFolder("insurance", "Insurance", "shield", 0xFF9B7BEA, now),
        VaultFolder("finance", "Bank & Finance", "bank", 0xFF3FB8D9, now),
        VaultFolder("property", "Property & Home", "home", 0xFFC9A26B, now),
        VaultFolder("education", "Education & Work", "school", 0xFF7AA95C, now),
        VaultFolder("vehicle", "Vehicle", "car", 0xFF8C9BAB, now),
        VaultFolder("travel", "Travel", "flight", 0xFFE57BC1, now),
    )
}

/** Quick-fill title chips shown when adding a document to a built-in folder. */
val TitleSuggestions: Map<String, List<String>> = mapOf(
    "ids" to listOf("Aadhaar Card", "PAN Card", "Passport", "Driving Licence", "Voter ID", "Ration Card"),
    "bills" to listOf("Electricity Bill", "Water Bill", "Mobile Bill", "Internet Bill", "Gas Bill", "Credit Card Bill"),
    "receipts" to listOf("Purchase Invoice", "Warranty Card", "Service Receipt"),
    "medical" to listOf("Prescription", "Lab Report", "Scan Report", "Discharge Summary", "Vaccination Record"),
    "insurance" to listOf("Health Policy", "Life Policy", "Vehicle Policy", "Home Policy"),
    "finance" to listOf("Bank Passbook", "Cancelled Cheque", "FD Receipt", "ITR", "Form 16", "Salary Slip"),
    "property" to listOf("Sale Deed", "Rent Agreement", "Property Tax", "Electricity Connection"),
    "education" to listOf("Degree Certificate", "Marksheet", "Experience Letter", "Appointment Letter"),
    "vehicle" to listOf("RC Book", "PUC Certificate", "Service Record"),
    "travel" to listOf("Tickets", "Visa", "Hotel Booking", "Itinerary"),
)

/** The date field means different things in different folders. */
fun expiryLabel(folderId: String): String = when (folderId) {
    "bills" -> "Due date"
    "receipts" -> "Warranty ends on"
    "ids", "insurance", "vehicle", "travel" -> "Valid until"
    else -> "Expiry / reminder date"
}

fun todayUtc(): Long = LocalDate.now().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

fun daysUntil(utcMillis: Long): Long = Math.floorDiv(utcMillis - todayUtc(), 86_400_000L)

fun expiryText(folderId: String, utcMillis: Long): String {
    val days = daysUntil(utcMillis)
    val (soon, past) = when (folderId) {
        "bills" -> "Due" to "Overdue"
        "receipts" -> "Warranty ends" to "Warranty over"
        else -> "Expires" to "Expired"
    }
    return when {
        days < 0 -> "$past · ${-days}d ago"
        days == 0L -> "$soon today"
        days <= 60 -> "$soon in ${days}d"
        else -> "$soon ${formatDay(utcMillis)}"
    }
}

private val dayFormat = DateTimeFormatter.ofPattern("d MMM yyyy")

fun formatDay(utcMillis: Long): String =
    Instant.ofEpochMilli(utcMillis).atZone(ZoneOffset.UTC).toLocalDate().format(dayFormat)

fun formatTimestamp(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate().format(dayFormat)

fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.0f KB".format(bytes / 1024.0)
    else -> "%.1f MB".format(bytes / 1_048_576.0)
}

fun plural(n: Int, word: String) = if (n == 1) "1 $word" else "$n ${word}s"

// ---------- JSON (stored encrypted on disk) ----------

internal fun VaultData.toJsonBytes(): ByteArray {
    val o = JSONObject()
    o.put("version", 1)
    o.put("folders", JSONArray().apply {
        folders.forEach { f ->
            put(JSONObject().put("id", f.id).put("name", f.name).put("icon", f.icon)
                .put("color", f.color).put("createdAt", f.createdAt))
        }
    })
    o.put("docs", JSONArray().apply {
        docs.forEach { d ->
            put(JSONObject()
                .put("id", d.id).put("folderId", d.folderId).put("title", d.title)
                .put("addedAt", d.addedAt).put("expiry", d.expiry ?: JSONObject.NULL)
                .put("note", d.note).put("favorite", d.favorite)
                .put("order", d.order ?: JSONObject.NULL)
                .put("files", JSONArray().apply {
                    d.files.forEach { p ->
                        put(JSONObject().put("id", p.id).put("mime", p.mime)
                            .put("name", p.name).put("size", p.size))
                    }
                }))
        }
    })
    o.put("passwords", JSONArray().apply {
        passwords.forEach { p ->
            put(JSONObject().put("id", p.id).put("title", p.title).put("username", p.username)
                .put("password", p.password).put("url", p.url).put("note", p.note)
                .put("category", p.category).put("updatedAt", p.updatedAt))
        }
    })
    return o.toString().toByteArray(Charsets.UTF_8)
}

internal fun parseVaultData(bytes: ByteArray): VaultData {
    val o = JSONObject(String(bytes, Charsets.UTF_8))
    val fa = o.optJSONArray("folders") ?: JSONArray()
    val folders = (0 until fa.length()).map { i ->
        val f = fa.getJSONObject(i)
        VaultFolder(f.getString("id"), f.getString("name"), f.optString("icon", "folder"),
            f.getLong("color"), f.optLong("createdAt"))
    }
    val da = o.optJSONArray("docs") ?: JSONArray()
    val docs = (0 until da.length()).map { i ->
        val d = da.getJSONObject(i)
        val pa = d.optJSONArray("files") ?: JSONArray()
        VaultDoc(
            id = d.getString("id"),
            folderId = d.getString("folderId"),
            title = d.getString("title"),
            files = (0 until pa.length()).map { j ->
                val p = pa.getJSONObject(j)
                DocFile(p.getString("id"), p.getString("mime"), p.optString("name"), p.optLong("size"))
            },
            addedAt = d.optLong("addedAt"),
            expiry = if (d.isNull("expiry")) null else d.getLong("expiry"),
            note = d.optString("note"),
            favorite = d.optBoolean("favorite"),
            order = if (d.has("order") && !d.isNull("order")) d.getLong("order") else null,
        )
    }
    val pwa = o.optJSONArray("passwords") ?: JSONArray()
    val passwords = (0 until pwa.length()).map { i ->
        val p = pwa.getJSONObject(i)
        PasswordEntry(
            id = p.getString("id"),
            title = p.optString("title"),
            username = p.optString("username"),
            password = p.optString("password"),
            url = p.optString("url"),
            note = p.optString("note"),
            category = p.optString("category", "other"),
            updatedAt = p.optLong("updatedAt"),
        )
    }
    return VaultData(folders, docs, passwords)
}
