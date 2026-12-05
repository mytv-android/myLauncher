package com.github.mytv.data.series

/** debug 在正式名单之外加入夹具证书（CONTRACT §7）。 */
internal object SeriesTrustEntries {
    val trusted: Map<String, String> = SeriesCerts.RELEASE + mapOf(
        "com.github.mytv.mlfixture.series" to
            "9168ea28aebc901cb78f79776dbc415233e7f8a231ca13b70a27958fd79bf49c",
    )
}
