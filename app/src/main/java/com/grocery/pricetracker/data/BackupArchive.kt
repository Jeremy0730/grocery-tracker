package com.grocery.pricetracker.data

import com.grocery.pricetracker.DatePrefs
import com.grocery.pricetracker.R
import com.grocery.pricetracker.str
import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Backup file = ZIP with backup.json plus the app's own pictures (product_images/, receipts/).
 * Paths inside backup.json are relative to filesDir, so a backup restores on another phone.
 * A plain JSON backup from older versions can still be imported (without pictures).
 */
object BackupArchive {
    private const val JSON_ENTRY = "backup.json"
    private val MEDIA_DIRS = listOf("product_images", "receipts")
    private val ENTRY_NAME = Regex("^(product_images|receipts)/[A-Za-z0-9._-]+$")

    data class ExportResult(val products: Int, val orders: Int, val images: Int)

    suspend fun export(context: Context, repo: Repository, out: OutputStream): ExportResult {
        val root = context.filesDir
        val data = repo.exportData()
        fun rel(path: String?): String? {
            if (path.isNullOrBlank()) return null
            val file = File(path)
            val name = file.relativeToOrNull(root)?.invariantSeparatorsPath ?: return null
            return name.takeIf { ENTRY_NAME.matches(it) && file.isFile }
        }
        val relative = data.copy(
            products = data.products.map { it.copy(imagePath = rel(it.imagePath)) },
            purchases = data.purchases.map { p ->
                p.copy(imagePaths = p.imagePaths.split('\n').mapNotNull { rel(it) }.joinToString("\n"))
            },
        )
        val files = (relative.products.mapNotNull { it.imagePath } +
            relative.purchases.flatMap { it.imagePaths.split('\n') }.filter { it.isNotBlank() }).toSortedSet()
        ZipOutputStream(out.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(JSON_ENTRY))
            zip.write(Backup.export(relative).toByteArray())
            zip.closeEntry()
            for (name in files) {
                zip.putNextEntry(ZipEntry(name))
                File(root, name).inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return ExportResult(data.products.size, data.purchases.size, files.size)
    }

    /** Replaces all data with the backup. Returns the number of products imported. */
    suspend fun import(context: Context, repo: Repository, input: InputStream): Int {
        val stream = BufferedInputStream(input)
        stream.mark(4)
        val magic = ByteArray(2).also { stream.read(it) }
        stream.reset()
        if (!(magic[0] == 'P'.code.toByte() && magic[1] == 'K'.code.toByte())) {
            // Old plain-JSON backup: no pictures.
            val data = Backup.parse(stream.readBytes().decodeToString())
            val count = repo.importData(data.copy(products = data.products.map { it.copy(imagePath = null) }))
            DatePrefs.apply(context, data.dateOrder, data.dateSeparator)
            return count
        }

        val root = context.filesDir
        val staging = File(root, "restore_tmp").apply { deleteRecursively(); mkdirs() }
        try {
            var json: String? = null
            ZipInputStream(stream).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    when {
                        entry.isDirectory -> Unit
                        entry.name == JSON_ENTRY -> json = zip.readBytes().decodeToString()
                        ENTRY_NAME.matches(entry.name) -> {
                            val target = File(staging, entry.name).apply { parentFile?.mkdirs() }
                            target.outputStream().use { zip.copyTo(it) }
                        }
                    }
                }
            }
            val data = Backup.parse(json ?: error(str(R.string.err_backup_no_json)))
            fun abs(rel: String?): String? {
                if (rel.isNullOrBlank() || !ENTRY_NAME.matches(rel)) return null
                return if (File(staging, rel).isFile) File(root, rel).absolutePath else null
            }
            val restored = data.copy(
                products = data.products.map { it.copy(imagePath = abs(it.imagePath)) },
                purchases = data.purchases.map { p ->
                    p.copy(imagePaths = p.imagePaths.split('\n').mapNotNull { abs(it) }.joinToString("\n"))
                },
            )
            val count = repo.importData(restored)
            DatePrefs.apply(context, data.dateOrder, data.dateSeparator)
            // Database replaced: swap in the backup's pictures.
            for (dir in MEDIA_DIRS) {
                val live = File(root, dir)
                live.deleteRecursively()
                val fresh = File(staging, dir)
                if (fresh.isDirectory && !fresh.renameTo(live)) {
                    fresh.copyRecursively(live, overwrite = true)
                }
                live.mkdirs()
            }
            return count
        } finally {
            staging.deleteRecursively()
        }
    }
}
