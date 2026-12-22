package com.biskyt.tubelaunchersidecar.core

/** A [card] as Android's Watch Next table has it: its [row], and whether the user took it off the launcher. */
data class StoredCard(val row: Long, val card: Card, val removed: Boolean)

/** What to change in the table so that it holds the wanted cards. */
data class WatchNextPlan(val insert: List<Card>, val update: List<Pair<Long, Card>>, val delete: List<Long>)

/**
 * From the cards in the table ([stored]) to the [wanted] ones. A row that did not change stays as it is. A removed row
 * always goes: Android does not show it again, and [Library.removedInLauncher] took note of it.
 */
fun plan(stored: List<StoredCard>, wanted: List<Card>): WatchNextPlan {
    // One row for each video.
    val rows = stored.filter { !it.removed }.associateBy { it.card.id }
    val keep = wanted.mapNotNull { rows[it.id]?.row }.toSet()
    return WatchNextPlan(
        insert = wanted.filter { it.id !in rows },
        update = wanted.mapNotNull { card -> rows[card.id]?.takeIf { it.card != card }?.let { it.row to card } },
        delete = stored.map { it.row }.filter { it !in keep }
    )
}
