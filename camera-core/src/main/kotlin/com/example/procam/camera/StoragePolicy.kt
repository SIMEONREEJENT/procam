package com.example.procam.camera

enum class StorageLevel { OK, LOW, FULL, UNKNOWN }

data class StoragePolicy(
    val minPhoto: Long = 50_000_000,
    val minVideo: Long = 500_000_000,
    val warnBelow: Long = 2_000_000_000,
) {
    fun level(free: Long?, mode: Mode) = when {
        free == null -> StorageLevel.UNKNOWN
        free < if (mode == Mode.PHOTO) minPhoto else minVideo -> StorageLevel.FULL
        free < warnBelow -> StorageLevel.LOW
        else -> StorageLevel.OK
    }
}
