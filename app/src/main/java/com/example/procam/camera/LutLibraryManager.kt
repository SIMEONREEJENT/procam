package com.example.procam.camera

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * Manages imported user `.cube` 3D LUT files inside app-private storage (`filesDir/luts`).
 * Validates every file strictly via [CubeLutParser].
 */
class LutLibraryManager(private val context: Context) {
    private val lutDir: File = File(context.applicationContext.filesDir, "luts").apply { mkdirs() }

    fun importFromUri(uri: Uri, displayName: String? = null): LutParseResult {
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        }.getOrNull() ?: return LutParseResult.Error("Could not read selected LUT file")

        val fallback = displayName?.substringBeforeLast('.') ?: "LUT_${System.currentTimeMillis()}"
        val parsed = CubeLutParser.parse(text, fallbackTitle = fallback)
        if (parsed is LutParseResult.Success) {
            val safeName = SlateInfo.sanitize(parsed.lut.title).ifEmpty { "LUT" } + ".cube"
            runCatching { File(lutDir, safeName).writeText(text) }
        }
        return parsed
    }

    fun listSavedFiles(): List<String> = lutDir.listFiles()
        ?.filter { it.isFile && it.extension.equals("cube", ignoreCase = true) }
        ?.sortedBy { it.name.lowercase() }
        ?.map { it.name }
        .orEmpty()

    fun loadSaved(fileName: String): LutParseResult {
        val file = File(lutDir, File(fileName).name)
        if (!file.exists()) return LutParseResult.Error("LUT file not found: $fileName")
        val text = runCatching { file.readText() }.getOrNull()
            ?: return LutParseResult.Error("Could not read LUT file: $fileName")
        return CubeLutParser.parse(text, fallbackTitle = file.nameWithoutExtension)
    }

    fun deleteSaved(fileName: String): Boolean {
        val file = File(lutDir, File(fileName).name)
        return file.exists() && file.delete()
    }
}
