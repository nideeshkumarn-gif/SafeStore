package com.safestore.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.util.Base64
import android.util.LruCache
import android.webkit.MimeTypeMap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.safestore.app.crypto.BioKey
import com.safestore.app.crypto.Crypto
import com.safestore.app.reminders.Reminders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

class WrongPasswordException : Exception("Wrong password or recovery key for this backup")
class InvalidBackupException : Exception("This file is not a SafeStore backup")

/**
 * Everything on disk is encrypted:
 *   files/vault/keys.json   – salt + data key wrapped by the master password
 *   files/vault/meta.enc    – folders & document details (encrypted JSON)
 *   files/vault/files/<id>.bin – document pages (encrypted)
 *   files/vault/thumbs/<id>.bin – small previews (encrypted)
 * The data key exists in memory only while the vault is unlocked.
 */
class Vault(private val context: Context) {
    private val root = File(context.filesDir, "vault").apply { mkdirs() }
    private val blobDir = File(root, "files").apply { mkdirs() }
    private val thumbDir = File(root, "thumbs").apply { mkdirs() }
    private val keysFile = File(root, "keys.json")
    private val metaFile = File(root, "meta.enc")
    private val bioFile = File(context.filesDir, "bio.json") // device-only, never in backups
    private val recoveryFile = File(root, "recovery.json")   // data key wrapped by the recovery key

    private fun cacheSub(name: String) = File(context.cacheDir, name).apply { mkdirs() }

    private val writeLock = Mutex()
    private val thumbCache = LruCache<String, Bitmap>(80)

    @Volatile
    private var dek: SecretKey? = null

    var data by mutableStateOf(VaultData())
        private set
    var isUnlocked by mutableStateOf(false)
        private set
    var biometricEnabled by mutableStateOf(bioFile.exists())
        private set
    var hasRecoveryKey by mutableStateOf(recoveryFile.exists())
        private set

    /** A newly made recovery key, shown to the user once and then cleared. */
    var pendingRecoveryKey by mutableStateOf<String?>(null)

    /** True when this session was opened with the fingerprint (allows a password reset). */
    var unlockedWithBiometric = false
        private set

    /** The "set up a recovery key" reminder is shown at most once per app start. */
    var recoveryPromptShown = false

    /** Set before opening camera / file picker / share sheet so leaving the app doesn't lock it. */
    @Volatile
    var suspendAutoLock = false

    val isSetUp: Boolean get() = keysFile.exists()

    /** Files shared into SafeStore from another app, waiting for unlock. */
    val incoming = mutableStateListOf<Uri>()

    fun receiveShared(uris: List<Uri>) {
        incoming.clear()
        incoming.addAll(uris)
    }

    init {
        clearTemp()
    }

    // ------------------------------------------------------------------ keys

    private class Keys(val salt: ByteArray, val iterations: Int, val wrapped: ByteArray)

    private fun readKeys(f: File = keysFile): Keys {
        val o = JSONObject(f.readText())
        return Keys(b64d(o.getString("salt")), o.getInt("iterations"), b64d(o.getString("wrapped")))
    }

    private fun writeKeys(k: Keys) {
        val o = JSONObject().put("format", "safestore-v1").put("salt", b64e(k.salt))
            .put("iterations", k.iterations).put("wrapped", b64e(k.wrapped))
        atomicWrite(keysFile, o.toString().toByteArray())
    }

    private fun unwrap(k: Keys, password: CharArray): SecretKey? = try {
        val kek = Crypto.deriveKey(password, k.salt, k.iterations)
        SecretKeySpec(Crypto.decrypt(kek, k.wrapped), "AES")
    } catch (e: GeneralSecurityException) {
        null
    }

    private fun requireKey(): SecretKey = dek ?: throw IllegalStateException("Vault is locked")

    suspend fun create(password: CharArray) = withContext(Dispatchers.IO) {
        val salt = Crypto.randomBytes(16)
        val kek = Crypto.deriveKey(password, salt, Crypto.ITERATIONS)
        val raw = Crypto.randomBytes(32)
        writeKeys(Keys(salt, Crypto.ITERATIONS, Crypto.encrypt(kek, raw)))
        val key = SecretKeySpec(raw, "AES")
        val initial = VaultData(defaultFolders(), emptyList())
        writeMeta(key, initial)
        Reminders.writeIndex(context, initial)
        val code = writeRecovery(key)
        withContext(Dispatchers.Main) {
            hasRecoveryKey = true
            pendingRecoveryKey = code
        }
        dek = key
        unlockedWithBiometric = false
        publish(initial)
    }

    suspend fun unlock(password: CharArray): Boolean = withContext(Dispatchers.IO) {
        val key = unwrap(readKeys(), password) ?: return@withContext false
        unlockedWithBiometric = false
        openWith(key)
        true
    }

    private suspend fun openWith(key: SecretKey) {
        val loaded = if (metaFile.exists()) parseVaultData(Crypto.decrypt(key, metaFile.readBytes()))
        else VaultData(defaultFolders(), emptyList())
        Reminders.writeIndex(context, loaded)
        dek = key
        publish(loaded)
    }

    private suspend fun publish(d: VaultData) = withContext(Dispatchers.Main) {
        data = d
        isUnlocked = true
    }

    suspend fun changePassword(old: CharArray, new: CharArray): Boolean = withContext(Dispatchers.IO) {
        val current = dek ?: return@withContext false
        val check = unwrap(readKeys(), old) ?: return@withContext false
        if (!check.encoded.contentEquals(current.encoded)) return@withContext false
        val salt = Crypto.randomBytes(16)
        val kek = Crypto.deriveKey(new, salt, Crypto.ITERATIONS)
        writeKeys(Keys(salt, Crypto.ITERATIONS, Crypto.encrypt(kek, current.encoded)))
        true
    }

    // -------------------------------------------------------------- recovery

    private fun newRecoveryCode(): String {
        val b = Crypto.randomBytes(24)
        // 32-letter alphabet, so each random byte maps evenly (24 chars ≈ 120 bits).
        return String(CharArray(24) { RECOVERY_ALPHABET[b[it].toInt() and 31] })
    }

    private fun normalizeRecovery(code: String): CharArray =
        code.uppercase().filter { it in RECOVERY_ALPHABET }.toCharArray()

    /** Wraps the data key with a new recovery key and returns it formatted as XXXX-XXXX-… */
    private fun writeRecovery(key: SecretKey): String {
        val code = newRecoveryCode()
        val salt = Crypto.randomBytes(16)
        val kek = Crypto.deriveKey(code.toCharArray(), salt, Crypto.ITERATIONS)
        val o = JSONObject().put("format", "safestore-recovery-v1").put("salt", b64e(salt))
            .put("iterations", Crypto.ITERATIONS).put("wrapped", b64e(Crypto.encrypt(kek, key.encoded)))
        atomicWrite(recoveryFile, o.toString().toByteArray())
        return code.chunked(4).joinToString("-")
    }

    /** Makes a new recovery key (the old one stops working). Vault must be unlocked. */
    suspend fun createRecoveryKey(): String = withContext(Dispatchers.IO) {
        val code = writeRecovery(requireKey())
        withContext(Dispatchers.Main) { hasRecoveryKey = true }
        code
    }

    /** Forgot password: opens the vault with the recovery key and sets a new master password. */
    suspend fun recoverWithKey(code: String, newPassword: CharArray): Boolean = withContext(Dispatchers.IO) {
        if (!recoveryFile.exists()) return@withContext false
        val key = try {
            val o = JSONObject(recoveryFile.readText())
            unwrap(
                Keys(b64d(o.getString("salt")), o.getInt("iterations"), b64d(o.getString("wrapped"))),
                normalizeRecovery(code),
            )
        } catch (e: Exception) {
            null
        } ?: return@withContext false
        setPassword(key, newPassword)
        unlockedWithBiometric = false
        openWith(key)
        true
    }

    /** After a fingerprint unlock, a new password can be set without the old one. */
    suspend fun resetPasswordAfterBiometric(new: CharArray): Boolean = withContext(Dispatchers.IO) {
        val current = dek ?: return@withContext false
        if (!unlockedWithBiometric) return@withContext false
        setPassword(current, new)
        true
    }

    private fun setPassword(key: SecretKey, new: CharArray) {
        val salt = Crypto.randomBytes(16)
        val kek = Crypto.deriveKey(new, salt, Crypto.ITERATIONS)
        writeKeys(Keys(salt, Crypto.ITERATIONS, Crypto.encrypt(kek, key.encoded)))
    }

    fun lock() {
        unlockedWithBiometric = false
        dek = null
        thumbCache.evictAll()
        data = VaultData()
        isUnlocked = false
        clearTemp()
    }

    private fun clearTemp() {
        listOf("shared", "view", "camera", "restore").forEach {
            File(context.cacheDir, it).deleteRecursively()
        }
    }

    // ------------------------------------------------------------- biometric

    fun bioEncryptCipher(): Cipher? = runCatching { BioKey.encryptCipher() }.getOrNull()

    suspend fun enableBiometric(cipher: Cipher): Boolean = withContext(Dispatchers.IO) {
        val key = dek ?: return@withContext false
        val ct = runCatching { cipher.doFinal(key.encoded) }.getOrNull() ?: return@withContext false
        val o = JSONObject().put("iv", b64e(cipher.iv)).put("ct", b64e(ct))
        atomicWrite(bioFile, o.toString().toByteArray())
        withContext(Dispatchers.Main) { biometricEnabled = true }
        true
    }

    fun disableBiometric() {
        bioFile.delete()
        BioKey.delete()
        biometricEnabled = false
    }

    /** Returns null if unavailable (e.g. fingerprints changed — then it is switched off). */
    fun bioDecryptCipher(): Cipher? = try {
        val o = JSONObject(bioFile.readText())
        BioKey.decryptCipher(b64d(o.getString("iv")))
    } catch (e: KeyPermanentlyInvalidatedException) {
        disableBiometric(); null
    } catch (e: Exception) {
        null
    }

    suspend fun unlockWithBiometric(cipher: Cipher): Boolean = withContext(Dispatchers.IO) {
        try {
            val o = JSONObject(bioFile.readText())
            val raw = cipher.doFinal(b64d(o.getString("ct")))
            unlockedWithBiometric = true
            openWith(SecretKeySpec(raw, "AES"))
            true
        } catch (e: Exception) {
            false
        }
    }

    // -------------------------------------------------------------- metadata

    private fun writeMeta(key: SecretKey, d: VaultData) =
        atomicWrite(metaFile, Crypto.encrypt(key, d.toJsonBytes()))

    private suspend fun commit(transform: (VaultData) -> VaultData) = writeLock.withLock {
        val key = requireKey()
        val next = transform(data)
        withContext(Dispatchers.IO) {
            writeMeta(key, next)
            Reminders.writeIndex(context, next)
        }
        withContext(Dispatchers.Main) { data = next }
    }

    val totalBytes: Long get() = data.docs.sumOf { d -> d.files.sumOf { it.size } }

    // ------------------------------------------------------------- documents

    fun displayName(uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment ?: "Document"

    private fun sizeOf(uri: Uri): Long = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L }
    }.getOrNull() ?: -1L

    private fun mimeOf(uri: Uri, name: String): String =
        context.contentResolver.getType(uri)?.takeIf { it != "application/octet-stream" }
            ?: MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"

    private fun importPart(key: SecretKey, uri: Uri): Pair<DocFile, ByteArray> {
        val name = displayName(uri)
        if (sizeOf(uri) > MAX_FILE) throw IOException("$name is larger than 50 MB")
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IOException("Cannot read $name")
        if (bytes.size > MAX_FILE) throw IOException("$name is larger than 50 MB")
        val part = DocFile(UUID.randomUUID().toString(), mimeOf(uri, name), name, bytes.size.toLong())
        atomicWrite(File(blobDir, "${part.id}.bin"), Crypto.encrypt(key, bytes))
        return part to bytes
    }

    private fun saveThumb(key: SecretKey, docId: String, mime: String, bytes: ByteArray): Boolean {
        val bmp = runCatching { Media.thumbnail(context, mime, bytes, 360) }.getOrNull() ?: return false
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        atomicWrite(File(thumbDir, "$docId.bin"), Crypto.encrypt(key, out.toByteArray()))
        thumbCache.remove(docId)
        return true
    }

    suspend fun thumbnail(docId: String): Bitmap? {
        thumbCache.get(docId)?.let { return it }
        return withContext(Dispatchers.IO) {
            val key = dek ?: return@withContext null
            val f = File(thumbDir, "$docId.bin")
            if (!f.exists()) return@withContext null
            runCatching {
                val b = Crypto.decrypt(key, f.readBytes())
                BitmapFactory.decodeByteArray(b, 0, b.size)
            }.getOrNull()?.also { thumbCache.put(docId, it) }
        }
    }

    suspend fun createDocument(
        uris: List<Uri>, folderId: String, title: String, expiry: Long?, note: String,
    ): String {
        val docId = UUID.randomUUID().toString()
        val parts = withContext(Dispatchers.IO) {
            val key = requireKey()
            val parts = mutableListOf<DocFile>()
            var thumbDone = false
            try {
                for (u in uris) {
                    val (part, bytes) = importPart(key, u)
                    parts += part
                    if (!thumbDone) thumbDone = saveThumb(key, docId, part.mime, bytes)
                }
            } catch (e: Exception) {
                parts.forEach { File(blobDir, "${it.id}.bin").delete() }
                File(thumbDir, "$docId.bin").delete()
                throw e
            }
            parts
        }
        val doc = VaultDoc(docId, folderId, title.trim(), parts, System.currentTimeMillis(),
            expiry, note.trim(), false)
        commit { it.copy(docs = it.docs + doc) }
        clearCamera()
        return docId
    }

    suspend fun addPages(docId: String, uris: List<Uri>) {
        val parts = withContext(Dispatchers.IO) {
            val key = requireKey()
            var thumbDone = File(thumbDir, "$docId.bin").exists()
            uris.map { u ->
                val (p, b) = importPart(key, u)
                if (!thumbDone) thumbDone = saveThumb(key, docId, p.mime, b)
                p
            }
        }
        commit { d -> d.copy(docs = d.docs.map { if (it.id == docId) it.copy(files = it.files + parts) else it }) }
        clearCamera()
    }

    suspend fun updateDoc(id: String, transform: (VaultDoc) -> VaultDoc) =
        commit { d -> d.copy(docs = d.docs.map { if (it.id == id) transform(it) else it }) }

    /** Saves a new page order (drag to rearrange) and refreshes the cover if page 1 changed. */
    suspend fun reorderPages(docId: String, fileIds: List<String>) {
        val doc = data.docs.find { it.id == docId } ?: return
        val byId = doc.files.associateBy { it.id }
        val files = fileIds.mapNotNull { byId[it] } + doc.files.filter { it.id !in fileIds }
        if (files.map { it.id } == doc.files.map { it.id }) return
        commit { d -> d.copy(docs = d.docs.map { if (it.id == docId) it.copy(files = files) else it }) }
        val first = files.first()
        if (first.id != doc.files.firstOrNull()?.id) withContext(Dispatchers.IO) {
            val key = dek ?: return@withContext
            runCatching {
                val bytes = Crypto.decrypt(key, File(blobDir, "${first.id}.bin").readBytes())
                if (!saveThumb(key, docId, first.mime, bytes)) File(thumbDir, "$docId.bin").delete()
            }
            thumbCache.remove(docId)
        }
    }

    /** Saves the order of documents in a folder, as arranged by dragging. */
    suspend fun reorderDocs(docIds: List<String>) {
        val pos = docIds.withIndex().associate { (i, id) -> id to i.toLong() }
        commit { d -> d.copy(docs = d.docs.map { doc -> pos[doc.id]?.let { doc.copy(order = it) } ?: doc }) }
    }

    suspend fun deleteDoc(id: String) {
        val doc = data.docs.find { it.id == id } ?: return
        commit { d -> d.copy(docs = d.docs.filterNot { it.id == id }) }
        withContext(Dispatchers.IO) { deleteDocFiles(doc) }
    }

    private fun deleteDocFiles(doc: VaultDoc) {
        doc.files.forEach { File(blobDir, "${it.id}.bin").delete() }
        File(thumbDir, "${doc.id}.bin").delete()
        thumbCache.remove(doc.id)
    }

    // --------------------------------------------------------------- folders

    suspend fun addFolder(name: String, icon: String, color: Long): String {
        val f = VaultFolder(UUID.randomUUID().toString(), name, icon, color, System.currentTimeMillis())
        commit { it.copy(folders = it.folders + f) }
        return f.id
    }

    suspend fun updateFolder(folder: VaultFolder) =
        commit { d -> d.copy(folders = d.folders.map { if (it.id == folder.id) folder else it }) }

    suspend fun deleteFolder(id: String) {
        val removed = data.docs.filter { it.folderId == id }
        commit { d -> d.copy(folders = d.folders.filterNot { it.id == id }, docs = d.docs.filterNot { it.folderId == id }) }
        withContext(Dispatchers.IO) { removed.forEach { deleteDocFiles(it) } }
    }

    // ------------------------------------------------------------ image editing

    /** Decodes a picked or captured image at high quality for the rotate & crop editor. */
    suspend fun loadImageForEdit(uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?.let { Media.decodeImage(it, EDIT_MAX_DIM) }
        }.getOrNull()
    }

    /** Same, for a page that is already stored in the vault. */
    suspend fun loadPageForEdit(part: DocFile): Bitmap? = withContext(Dispatchers.IO) {
        val key = dek ?: return@withContext null
        runCatching {
            val bytes = Crypto.decrypt(key, File(blobDir, "${part.id}.bin").readBytes())
            Media.decodeImage(bytes, EDIT_MAX_DIM)
        }.getOrNull()
    }

    /** Saves an edited image as a temporary JPEG (deleted when the vault locks) and returns its Uri. */
    suspend fun saveEditedImage(bmp: Bitmap): Uri = withContext(Dispatchers.IO) {
        val f = File(cacheSub("camera"), "Edited_${System.currentTimeMillis()}.jpg")
        f.writeBytes(Media.toJpeg(bmp))
        FileProvider.getUriForFile(context, "${context.packageName}.files", f)
    }

    /** Replaces one stored image page with an edited version (re-encrypted). */
    suspend fun replaceImagePage(docId: String, part: DocFile, bmp: Bitmap) {
        val size = withContext(Dispatchers.IO) {
            val key = requireKey()
            val bytes = Media.toJpeg(bmp)
            atomicWrite(File(blobDir, "${part.id}.bin"), Crypto.encrypt(key, bytes))
            val isFirst = data.docs.find { it.id == docId }?.files?.firstOrNull()?.id == part.id
            if (isFirst) saveThumb(key, docId, "image/jpeg", bytes)
            bytes.size.toLong()
        }
        commit { d ->
            d.copy(docs = d.docs.map { doc ->
                if (doc.id != docId) doc
                else doc.copy(files = doc.files.map {
                    if (it.id == part.id) it.copy(mime = "image/jpeg", size = size) else it
                })
            })
        }
    }

    // ------------------------------------------------------------- passwords

    suspend fun savePassword(entry: PasswordEntry) {
        val stamped = entry.copy(updatedAt = System.currentTimeMillis())
        commit { d ->
            val exists = d.passwords.any { it.id == stamped.id }
            d.copy(passwords = if (exists) d.passwords.map { if (it.id == stamped.id) stamped else it } else d.passwords + stamped)
        }
    }

    suspend fun deletePassword(id: String) =
        commit { d -> d.copy(passwords = d.passwords.filterNot { it.id == id }) }

    // ---------------------------------------------------------- view & share

    suspend fun openPages(doc: VaultDoc): DocPages = withContext(Dispatchers.IO) {
        val key = requireKey()
        val items = mutableListOf<PageItem>()
        val closeables = mutableListOf<Closeable>()
        val temps = mutableListOf<File>()
        try {
            for (p in doc.files) {
                val bytes = runCatching { Crypto.decrypt(key, File(blobDir, "${p.id}.bin").readBytes()) }.getOrNull()
                when {
                    bytes == null -> items += PageItem.OtherPage(p, broken = true)
                    p.mime.startsWith("image/") -> {
                        val bmp = Media.decodeImage(bytes, 2048)
                        items += if (bmp != null) PageItem.ImagePage(p, bmp) else PageItem.OtherPage(p)
                    }
                    p.mime == "application/pdf" -> {
                        val tmp = File(cacheSub("view"), "${p.id}.pdf")
                        tmp.writeBytes(bytes)
                        temps += tmp
                        val src = runCatching { PdfSource(tmp) }.getOrNull()
                        if (src == null) {
                            items += PageItem.OtherPage(p)
                        } else {
                            closeables += src
                            repeat(src.pageCount) { i -> items += PageItem.PdfPage(p, src, i) }
                        }
                    }
                    else -> items += PageItem.OtherPage(p)
                }
            }
        } catch (e: Throwable) {
            closeables.forEach { runCatching { it.close() } }
            temps.forEach { it.delete() }
            throw e
        }
        DocPages(items, closeables, temps)
    }

    /** Decrypts to a temporary file (deleted when the vault locks) and returns shareable Uris. */
    suspend fun exportPlain(doc: VaultDoc, only: DocFile? = null): List<Uri> = withContext(Dispatchers.IO) {
        val key = requireKey()
        val dir = File(cacheSub("shared"), UUID.randomUUID().toString().take(8)).apply { mkdirs() }
        val list = only?.let { listOf(it) } ?: doc.files
        val base = doc.title.replace(Regex("[^A-Za-z0-9 ._-]"), "").trim().take(60).ifBlank { "document" }
        list.mapIndexed { i, p ->
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(p.mime)
                ?: p.name.substringAfterLast('.', "bin")
            val name = if (list.size == 1) "$base.$ext" else "$base-${i + 1}.$ext"
            val f = File(dir, name)
            f.writeBytes(Crypto.decrypt(key, File(blobDir, "${p.id}.bin").readBytes()))
            FileProvider.getUriForFile(context, "${context.packageName}.files", f)
        }
    }

    fun newCameraUri(): Uri {
        val f = File(cacheSub("camera"), "Photo_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(context, "${context.packageName}.files", f).also { cameraFiles[it] = f }
    }

    private val cameraFiles = mutableMapOf<Uri, File>()
    private val settings = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Clean up camera scans automatically (Settings → Auto-enhance scans). */
    var autoEnhance by mutableStateOf(settings.getBoolean("auto_enhance", true))
        private set

    fun changeAutoEnhance(on: Boolean) {
        autoEnhance = on
        settings.edit().putBoolean("auto_enhance", on).apply()
    }

    /** Enhances a just-taken camera photo in place (see [Media.enhanceDocument]). */
    suspend fun enhanceScan(uri: Uri) {
        if (!autoEnhance) return
        val f = cameraFiles[uri] ?: return
        withContext(Dispatchers.Default) {
            runCatching {
                val raw = Media.decodeImage(f.readBytes(), SCAN_MAX_DIM) ?: return@runCatching
                val s = SCAN_MAX_DIM.toFloat() / maxOf(raw.width, raw.height)
                val bmp = if (s < 1f) {
                    Bitmap.createScaledBitmap(raw, (raw.width * s).toInt(), (raw.height * s).toInt(), true)
                } else raw
                val out = Media.enhanceDocument(bmp)
                val bytes = Media.toJpeg(out, 90)
                withContext(Dispatchers.IO) { atomicWrite(f, bytes) }
            }
        }
    }

    fun clearCamera() {
        File(context.cacheDir, "camera").listFiles()?.forEach { it.delete() }
    }

    // -------------------------------------------------------- backup/restore

    /** Writes an encrypted .zip. It opens only with the master password in use today. */
    suspend fun exportBackup(target: Uri) = writeLock.withLock {
        withContext(Dispatchers.IO) {
            val key = requireKey()
            writeMeta(key, data)
            val os = context.contentResolver.openOutputStream(target)
                ?: throw IOException("Cannot write to the chosen location")
            ZipOutputStream(BufferedOutputStream(os)).use { zip ->
                fun add(f: File, name: String) {
                    zip.putNextEntry(ZipEntry(name))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
                add(keysFile, "keys.json")
                if (recoveryFile.exists()) add(recoveryFile, "recovery.json")
                add(metaFile, "meta.enc")
                blobDir.listFiles()?.filter { it.name.endsWith(".bin") }?.forEach { add(it, "files/${it.name}") }
                thumbDir.listFiles()?.filter { it.name.endsWith(".bin") }?.forEach { add(it, "thumbs/${it.name}") }
            }
        }
    }

    /** Merges a backup into the current vault. Returns how many documents + passwords were added. */
    suspend fun restoreBackup(source: Uri, password: CharArray): Int = writeLock.withLock {
        withContext(Dispatchers.IO) {
            val key = requireKey()
            val tmp = File(context.cacheDir, "restore").apply { deleteRecursively(); mkdirs() }
            try {
                val input = context.contentResolver.openInputStream(source)
                    ?: throw IOException("Cannot open the backup file")
                ZipInputStream(BufferedInputStream(input)).use { zip ->
                    var e = zip.nextEntry
                    while (e != null) {
                        val out = File(tmp, e.name)
                        if (!out.canonicalPath.startsWith(tmp.canonicalPath + File.separator)) {
                            throw InvalidBackupException()
                        }
                        if (e.isDirectory) out.mkdirs() else {
                            out.parentFile?.mkdirs()
                            out.outputStream().use { zip.copyTo(it) }
                        }
                        e = zip.nextEntry
                    }
                }
                val keys = File(tmp, "keys.json")
                val meta = File(tmp, "meta.enc")
                if (!keys.exists() || !meta.exists()) throw InvalidBackupException()
                // Opens with the backup's password, or (backups from v1.4 on) with its recovery key.
                val backupKey = unwrap(readKeys(keys), password)
                    ?: File(tmp, "recovery.json").takeIf { it.exists() }?.let { f ->
                        runCatching {
                            val o = JSONObject(f.readText())
                            unwrap(
                                Keys(b64d(o.getString("salt")), o.getInt("iterations"), b64d(o.getString("wrapped"))),
                                normalizeRecovery(String(password)),
                            )
                        }.getOrNull()
                    }
                    ?: throw WrongPasswordException()
                val incoming = parseVaultData(Crypto.decrypt(backupKey, meta.readBytes()))

                val cur = data
                val folders = cur.folders.toMutableList()
                val folderMap = mutableMapOf<String, String>()
                for (f in incoming.folders) {
                    val match = folders.find { it.id == f.id } ?: folders.find { it.name.equals(f.name, true) }
                    if (match != null) folderMap[f.id] = match.id else {
                        folders += f; folderMap[f.id] = f.id
                    }
                }
                val existing = cur.docs.map { it.id }.toSet()
                val docs = cur.docs.toMutableList()
                var added = 0
                for (d in incoming.docs) {
                    if (d.id in existing) continue
                    val ok = runCatching {
                        d.files.forEach { p ->
                            reencrypt(File(tmp, "files/${p.id}.bin"), File(blobDir, "${p.id}.bin"), backupKey, key)
                        }
                        val t = File(tmp, "thumbs/${d.id}.bin")
                        if (t.exists()) reencrypt(t, File(thumbDir, "${d.id}.bin"), backupKey, key)
                    }.isSuccess
                    if (ok) {
                        docs += d.copy(folderId = folderMap[d.folderId] ?: d.folderId)
                        added++
                    }
                }
                val passwords = cur.passwords.toMutableList()
                val knownPw = cur.passwords.map { it.id }.toSet()
                incoming.passwords.filter { it.id !in knownPw }.forEach { passwords += it; added++ }
                val next = VaultData(folders, docs, passwords)
                writeMeta(key, next)
                Reminders.writeIndex(context, next)
                withContext(Dispatchers.Main) { data = next }
                added
            } finally {
                tmp.deleteRecursively()
            }
        }
    }

    private fun reencrypt(src: File, dst: File, from: SecretKey, to: SecretKey) =
        atomicWrite(dst, Crypto.encrypt(to, Crypto.decrypt(from, src.readBytes())))

    // ---------------------------------------------------------------- utils

    private fun atomicWrite(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) throw IOException("Could not save ${target.name}")
        }
    }

    private fun b64e(b: ByteArray): String = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun b64d(s: String): ByteArray = Base64.decode(s, Base64.NO_WRAP)

    companion object {
        const val MAX_FILE = 50L * 1024 * 1024
        const val EDIT_MAX_DIM = 3000
        const val SCAN_MAX_DIM = 2600
        const val RECOVERY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    }
}
