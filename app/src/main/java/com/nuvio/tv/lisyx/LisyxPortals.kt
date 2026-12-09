package com.nuvio.tv.lisyx

import com.nuvio.app.features.lisy.LisyPortal
import com.nuvio.app.features.lisy.LisyServer
import com.nuvio.app.features.lisy.requiresParentalPin
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.statement.bodyAsText
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Builds Lisyx Core portal clients with the Android clock and time zone. */
object LisyxPortals {
    /** Live streams from Stalker portals expect a player user agent, as on Lisyx Desktop. */
    val streamHeaders = mapOf("User-Agent" to "VLC/3.0.21 LibVLC/3.0.21")

    private val http by lazy {
        HttpClient(OkHttp) {
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                requestTimeoutMillis = 30_000
            }
        }
    }

    fun portal(server: LisyServer): LisyPortal = LisyPortal(
        server = server,
        http = http,
        readResponse = { response, _ -> response.bodyAsText() },
        localDateAt = { epochMs ->
            runCatching { Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalDate().toString() }
                .getOrNull()
        },
        localMidnight = { isoDate ->
            runCatching {
                LocalDate.parse(isoDate).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            }.getOrNull()
        },
        today = { LocalDate.now().toString() },
        // Parental controls are not ported yet: restricted channels stay unavailable.
        canPlay = { channel -> !channel.requiresParentalPin },
    )
}
