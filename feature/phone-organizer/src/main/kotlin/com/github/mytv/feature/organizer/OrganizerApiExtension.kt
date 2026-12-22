package com.github.mytv.feature.organizer

import fi.iki.elonen.NanoHTTPD

/** Extra authenticated API routes supplied by the host application. */
fun interface OrganizerApiExtension {
    fun handle(
        session: NanoHTTPD.IHTTPSession,
        uri: String,
        method: NanoHTTPD.Method,
        sessionId: String,
    ): NanoHTTPD.Response?
}
