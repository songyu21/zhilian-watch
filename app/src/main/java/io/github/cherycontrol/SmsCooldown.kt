package io.github.cherycontrol

/** Persist before sending: an interrupted request can already have delivered an SMS. */
class SmsCooldown(private val read: () -> Long, private val write: (Long) -> Unit, private val now: () -> Long = System::currentTimeMillis) {
    fun remainingSeconds(): Int = ((read()-now()+999).coerceAtLeast(0)/1000).coerceAtMost(60).toInt()
    fun begin() { check(remainingSeconds()==0); write(now()+60000) }
    fun clear() { write(0) }
}
