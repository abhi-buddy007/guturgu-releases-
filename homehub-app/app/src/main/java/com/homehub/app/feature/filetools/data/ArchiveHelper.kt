package com.homehub.app.feature.filetools.data

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import com.homehub.app.core.util.Result
import com.homehub.app.feature.filetools.domain.model.FileToolResult
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Offline ZIP compression and extraction using built-in `java.util.zip`.
 */
class ArchiveHelper(
    private val context: Context,
    private val documentSaver: DocumentSaver = DocumentSaver(context)
) {

    fun zipFiles(uris: List<Uri>): Result<FileToolResult> {
        if (uris.isEmpty()) {
            return Result.Error("Please select at least one file to zip.")
        }

        var tempZip: File? = null
        return try {
            tempZip = File.createTempFile("zip_out_", ".zip", context.cacheDir)
            val usedNames = mutableSetOf<String>()

            java.io.BufferedOutputStream(java.io.FileOutputStream(tempZip)).use { bos ->
                ZipOutputStream(bos).use { zos ->
                    uris.forEachIndexed { index, uri ->
                        val input = context.contentResolver.openInputStream(uri) ?: return@forEachIndexed
                        val rawName = documentSaver.resolveDisplayName(uri)
                        val safeName = deduplicateName(File(rawName).name.ifBlank { "file_$index" }, usedNames)
                        usedNames.add(safeName)
                        input.use { stream ->
                            zos.putNextEntry(ZipEntry(safeName))
                            stream.copyTo(zos)
                            zos.closeEntry()
                        }
                    }
                }
            }

            if (usedNames.isEmpty()) {
                return Result.Error("Could not read any of the selected files.")
            }

            val totalBytes = tempZip.length()
            val zipName = "ARCHIVE_${System.currentTimeMillis()}.zip"
            when (val saved = documentSaver.saveFile(zipName, "application/zip", tempZip)) {
                is Result.Success -> Result.Success(
                    FileToolResult(
                        title = "ZIP Created (${usedNames.size} files)",
                        outputFileNames = listOf(saved.data),
                        locationLabel = "Documents/GuturGu/",
                        totalBytes = totalBytes
                    )
                )
                is Result.Error -> saved
                is Result.Loading -> Result.Error("Unexpected loading state.")
            }
        } catch (t: Throwable) {
            Result.Error(t.message ?: "Failed to create ZIP archive.", t)
        } finally {
            tempZip?.delete()
        }
    }

    fun unzipFile(zipUri: Uri): Result<FileToolResult> {
        return try {
            val extractedNames = mutableListOf<String>()
            var totalBytes = 0L
            val folderName = "${DocumentSaver.APP_FOLDER}/Extracted_${System.currentTimeMillis()}"

            context.contentResolver.openInputStream(zipUri)?.use { rawStream ->
                ZipInputStream(rawStream).use { zis ->
                    var entry = zis.nextEntry
                    var entryCount = 0
                    val maxEntries = 500
                    val maxEntryBytes = 50L * 1024L * 1024L
                    val maxTotalBytes = 200L * 1024L * 1024L
                    val copyBuf = ByteArray(8192)
                    while (entry != null) {
                        entryCount++
                        if (entryCount > maxEntries) {
                            return Result.Error("ZIP contains too many entries (limit $maxEntries).")
                        }
                        val rawEntryName = entry.name
                        if (!entry.isDirectory && !rawEntryName.contains("..")) {
                            val cleanName = File(rawEntryName).name
                            if (cleanName.isNotBlank()) {
                                val buffer = ByteArrayOutputStream()
                                var entryLen = 0L
                                while (true) {
                                    val r = zis.read(copyBuf)
                                    if (r <= 0) break
                                    entryLen += r
                                    if (entryLen > maxEntryBytes || totalBytes + entryLen > maxTotalBytes) {
                                        return Result.Error("ZIP archive exceeds safe extraction size limit.")
                                    }
                                    buffer.write(copyBuf, 0, r)
                                }
                                val entryBytes = buffer.toByteArray()
                                val mime = guessMimeType(cleanName)
                                when (val saved = documentSaver.saveBytes(cleanName, mime, entryBytes, folderName)) {
                                    is Result.Success -> {
                                        extractedNames.add(saved.data)
                                        totalBytes += entryBytes.size.toLong()
                                    }
                                    is Result.Error -> return saved
                                    is Result.Loading -> Unit
                                }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            } ?: return Result.Error("Unable to open selected ZIP file.")

            if (extractedNames.isEmpty()) {
                return Result.Error("ZIP archive is empty or contains no valid files.")
            }

            Result.Success(
                FileToolResult(
                    title = "Extracted ${extractedNames.size} files",
                    outputFileNames = extractedNames,
                    locationLabel = "Documents/$folderName/",
                    totalBytes = totalBytes
                )
            )
        } catch (t: Throwable) {
            Result.Error(t.message ?: "Failed to extract ZIP archive.", t)
        }
    }

    private fun deduplicateName(name: String, used: Set<String>): String {
        if (name !in used) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var counter = 1
        while ("${base}_$counter$ext" in used) {
            counter++
        }
        return "${base}_$counter$ext"
    }

    private fun guessMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }
}
