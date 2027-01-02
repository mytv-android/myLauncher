package com.github.mytv.core.update

import android.os.Build

object UpdateSupport {
    fun isSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        sdkInt >= Build.VERSION_CODES.N
}
