package com.example.procam.camera

import android.os.Environment
import android.os.StatFs

fun freeBytes(): Long? = runCatching {
    StatFs(Environment.getExternalStorageDirectory().path).availableBytes
}.getOrNull()
