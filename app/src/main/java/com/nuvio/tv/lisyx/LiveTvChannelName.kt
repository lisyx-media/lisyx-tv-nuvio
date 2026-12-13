package com.nuvio.tv.lisyx

import com.nuvio.app.features.lisy.LiveTvChannel
import com.nuvio.app.features.lisy.liveTvCountryFlag

/** The channel's name behind its country's flag, as on Lisyx Desktop. */
val LiveTvChannel.displayName: String
    get() = liveTvCountryFlag(country)?.let { "$it  $name" } ?: name
