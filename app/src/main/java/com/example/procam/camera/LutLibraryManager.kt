package com.example.procam.camera

import android.content.Context
import android.net.Uri
import java.io.File

data class LutEntry(
    val fileName: String,
    val title: String,
    val isBuiltIn: Boolean = false,
)

/**
 * Manages built-in starter looks and imported user `.cube` 3D LUT files inside app-private storage
 * (`filesDir/luts`). Validates every file strictly via [CubeLutParser].
 */
class LutLibraryManager(private val context: Context) {
    private val lutDir: File = File(context.applicationContext.filesDir, "luts").apply { mkdirs() }

    private val builtInPrefix = "builtin_"

    init {
        ensureBuiltInStarterPack()
    }

    fun importFromUri(uri: Uri, displayName: String? = null): Pair<LutParseResult, String?> {
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        }.getOrNull() ?: return LutParseResult.Error("Could not read selected LUT file") to null

        val fallback = displayName?.substringBeforeLast('.') ?: "LUT_${System.currentTimeMillis()}"
        val parsed = CubeLutParser.parse(text, fallbackTitle = fallback)
        if (parsed is LutParseResult.Success) {
            val safeName = SlateInfo.sanitize(parsed.lut.title).ifEmpty { "LUT" } + ".cube"
            runCatching { File(lutDir, safeName).writeText(text) }
            return parsed to safeName
        }
        return parsed to null
    }

    fun listSavedFiles(): List<String> = lutDir.listFiles()
        ?.filter { it.isFile && it.extension.equals("cube", ignoreCase = true) }
        ?.sortedWith(compareBy({ !it.name.startsWith(builtInPrefix) }, { it.name.lowercase() }))
        ?.map { it.name }
        .orEmpty()

    fun listEntries(): List<LutEntry> = listSavedFiles().map { fileName ->
        val isBuiltIn = fileName.startsWith(builtInPrefix)
        val file = File(lutDir, fileName)
        val parsedTitle = runCatching {
            file.useLines { lines ->
                lines.take(12).firstOrNull { it.trimStart().startsWith("TITLE", ignoreCase = true) }
                    ?.substringAfter(" ", "")
                    ?.trim()
                    ?.trim('"')
                    ?.takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
        val fallback = fileName.removePrefix(builtInPrefix).removeSuffix(".cube").replace('_', ' ')
        LutEntry(fileName = fileName, title = parsedTitle ?: fallback, isBuiltIn = isBuiltIn)
    }

    fun loadSaved(fileName: String): LutParseResult {
        val file = File(lutDir, File(fileName).name)
        if (!file.exists()) return LutParseResult.Error("LUT file not found: $fileName")
        val text = runCatching { file.readText() }.getOrNull()
            ?: return LutParseResult.Error("Could not read LUT file: $fileName")
        return CubeLutParser.parse(text, fallbackTitle = file.nameWithoutExtension)
    }

    fun deleteSaved(fileName: String): Boolean {
        val safe = File(fileName).name
        if (safe.startsWith(builtInPrefix)) return false
        val file = File(lutDir, safe)
        return file.exists() && file.delete()
    }

    private fun ensureBuiltInStarterPack() {
        val starters = listOf(
            "builtin_natural_film.cube" to buildCube("Natural Film") { r, g, b ->
                // Soft filmic toe + gentle warm highlights
                fun curve(x: Float): Float = (x * x * (3f - 2f * x)) * 0.30f + x * 0.70f
                val nr = (curve(r) * 1.02f + 0.01f).coerceIn(0f, 1f)
                val ng = curve(g).coerceIn(0f, 1f)
                val nb = (curve(b) * 0.97f).coerceIn(0f, 1f)
                Triple(nr, ng, nb)
            },
            "builtin_teal_orange.cube" to buildCube("Teal & Orange") { r, g, b ->
                val luma = 0.299f * r + 0.587f * g + 0.114f * b
                val shadowW = (1f - luma).coerceIn(0f, 1f)
                val hiW = luma.coerceIn(0f, 1f)
                val nr = (r + 0.07f * hiW - 0.04f * shadowW).coerceIn(0f, 1f)
                val ng = (g + 0.01f * hiW + 0.01f * shadowW).coerceIn(0f, 1f)
                val nb = (b - 0.06f * hiW + 0.07f * shadowW).coerceIn(0f, 1f)
                Triple(nr, ng, nb)
            },
            "builtin_warm_golden.cube" to buildCube("Warm Golden") { r, g, b ->
                val nr = (r * 1.07f + 0.015f).coerceIn(0f, 1f)
                val ng = (g * 1.02f + 0.005f).coerceIn(0f, 1f)
                val nb = (b * 0.90f).coerceIn(0f, 1f)
                Triple(nr, ng, nb)
            },
            "builtin_mono_hc.cube" to buildCube("Mono High-Contrast") { r, g, b ->
                val y = (0.299f * r + 0.587f * g + 0.114f * b).coerceIn(0f, 1f)
                val s = (y * y * (3f - 2f * y)) * 0.65f + y * 0.35f
                Triple(s, s, s)
            },
        )
        starters.forEach { (name, content) ->
            val f = File(lutDir, name)
            if (!f.exists()) {
                runCatching { f.writeText(content) }
            }
        }
    }

    private fun buildCube(title: String, transform: (Float, Float, Float) -> Triple<Float, Float, Float>): String {
        val n = 9
        return buildString {
            appendLine("TITLE \"$title\"")
            appendLine("LUT_3D_SIZE $n")
            for (b in 0 until n) {
                for (g in 0 until n) {
                    for (r in 0 until n) {
                        val (nr, ng, nb) = transform(r / (n - 1f), g / (n - 1f), b / (n - 1f))
                        appendLine("%.4f %.4f %.4f".format(java.util.Locale.US, nr, ng, nb))
                    }
                }
            }
        }
    }
}
