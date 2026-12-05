package com.github.mytv.data.series

/**
 * 系列应用的签名证书 SHA-256（v3 §11 信任名单）。取自各应用已发布的安装包：
 * myBV 与 myDV 共用 CN=mytv 证书，mytv-android 为 CN=ldm 证书。
 */
internal object SeriesCerts {
    private const val MYTV = "0d65a406053257268ac43db34e9a3442d8376ff3a1fb2ef73032f05e49af9179"
    private const val LDM = "b142d58e6988f125c741f54b417da03979cc50d850ea1cd729820556f906fca0"

    val RELEASE: Map<String, String> = mapOf(
        "com.github.mytv.bv" to MYTV,
        "com.github.mytv.dv" to MYTV,
        "com.github.mytv.android" to LDM,
    )
}
