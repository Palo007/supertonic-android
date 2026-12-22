package com.brahmadeo.supertonic.tts.utils

import org.readium.r2.shared.publication.Link

/** All entries in reading order, each with its depth in the table of contents. */
fun List<Link>.flattenToc(level: Int = 0): List<Pair<Link, Int>> =
    flatMap { listOf(it to level) + it.children.flattenToc(level + 1) }
