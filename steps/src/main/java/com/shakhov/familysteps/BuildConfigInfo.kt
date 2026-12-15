package com.shakhov.familysteps

import android.content.Context

object BuildConfigInfo {
    fun version(c: Context): String =
        runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull() ?: "?"
}
