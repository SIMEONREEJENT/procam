package com.example.procam.camera

import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import java.io.File

/** Enumerates internal and removable SD / USB SSD storage volumes with real free space. */
class ExternalStorageManager(private val context: Context) {
    fun listVolumes(): List<ExternalVolumeInfo> {
        val sm = context.applicationContext.getSystemService(Context.STORAGE_SERVICE) as StorageManager
        val dirs = context.applicationContext.getExternalFilesDirs(null)
        return dirs.filterNotNull().mapIndexed { idx, dir ->
            val vol = runCatching { sm.getStorageVolume(dir) }.getOrNull()
            val stats = runCatching { StatFs(dir.path) }.getOrNull()
            val label = vol?.getDescription(context)?.takeIf { it.isNotBlank() }
                ?: if (idx == 0) "Internal storage" else "External volume $idx"
            ExternalVolumeInfo(
                id = vol?.uuid ?: if (idx == 0) "primary" else "vol_$idx",
                label = label,
                path = dir.absolutePath,
                isRemovable = vol?.isRemovable ?: (idx > 0),
                isPrimary = vol?.isPrimary ?: (idx == 0),
                freeBytes = stats?.availableBytes,
                totalBytes = stats?.totalBytes,
            )
        }
    }

    fun removableVolumes(): List<ExternalVolumeInfo> = listVolumes().filter { it.isRemovable }
}

/** Persists custom user [CameraProfile]s in SharedPreferences (zero JSON dependency). */
class ProfileRepository(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadAll(): List<CameraProfile> {
        val raw = prefs.getString(KEY_PROFILES, null) ?: return emptyList()
        return ProfileCodec.decode(raw)
    }

    fun save(profile: CameraProfile) {
        val existing = loadAll().filterNot { it.name.equals(profile.name, ignoreCase = true) }
        prefs.edit().putString(KEY_PROFILES, ProfileCodec.encode(existing + profile)).apply()
    }

    fun delete(name: String) {
        val remaining = loadAll().filterNot { it.name.equals(name, ignoreCase = true) }
        prefs.edit().putString(KEY_PROFILES, ProfileCodec.encode(remaining)).apply()
    }

    companion object {
        private const val PREFS_NAME = "procam_profiles"
        private const val KEY_PROFILES = "profiles"
    }
}

/** Stores real camera-side metadata (slate, ISO, shutter, WB, LUT, codec) per saved media URI. */
class ClipSidecarStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun put(meta: ClipSidecarMetadata) {
        val line = listOf(
            meta.slate.project,
            meta.slate.reel,
            meta.slate.scene,
            meta.slate.take.toString(),
            meta.cameraId.orEmpty(),
            meta.isFront.toString(),
            meta.iso?.toString().orEmpty(),
            meta.shutterNs?.toString().orEmpty(),
            meta.wbMode.name,
            meta.kelvin?.toString().orEmpty(),
            meta.tint?.toString().orEmpty(),
            meta.fps?.toString().orEmpty(),
            meta.colorProfile.name,
            meta.lutTitle.orEmpty(),
            meta.codecLabel.orEmpty(),
        ).joinToString("|")
        prefs.edit().putString(meta.uri, line).apply()
    }

    fun get(uri: String): ClipSidecarMetadata? {
        val raw = prefs.getString(uri, null) ?: return null
        val f = raw.split("|")
        if (f.size < 15) return null
        return ClipSidecarMetadata(
            uri = uri,
            slate = SlateInfo(f[0], f[1], f[2], f[3].toIntOrNull() ?: 1),
            cameraId = f[4].takeIf { it.isNotEmpty() },
            isFront = f[5].toBooleanStrictOrNull() ?: false,
            iso = f[6].toIntOrNull(),
            shutterNs = f[7].toLongOrNull(),
            wbMode = WhiteBalanceMode.entries.firstOrNull { it.name == f[8] } ?: WhiteBalanceMode.AUTO,
            kelvin = f[9].toIntOrNull(),
            tint = f[10].toFloatOrNull(),
            fps = f[11].toFloatOrNull(),
            colorProfile = ColorProfile.entries.firstOrNull { it.name == f[12] } ?: ColorProfile.SDR_STANDARD,
            lutTitle = f[13].takeIf { it.isNotEmpty() },
            codecLabel = f[14].takeIf { it.isNotEmpty() },
        )
    }

    companion object {
        private const val PREFS_NAME = "procam_clip_sidecars"
    }
}

/** Ensures target output directory exists when saving directly to an external volume app directory. */
fun ensureExternalMediaDir(volumePath: String, subfolder: String): File? = runCatching {
    File(volumePath, subfolder).apply { mkdirs() }.takeIf { it.isDirectory && it.canWrite() }
}.getOrNull()

fun defaultExternalStorageFreeBytes(): Long? = runCatching {
    StatFs(Environment.getExternalStorageDirectory().path).availableBytes
}.getOrNull()
