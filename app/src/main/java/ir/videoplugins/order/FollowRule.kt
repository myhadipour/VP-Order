package ir.videoplugins.order

// who gets the follow-up message and when; plain Kotlin, no Android, so it can be tested on its own
object FollowRule {
  // +98912..., 0098912..., 0912... and Persian or Arabic digits are all the same number
  fun phoneKey(p: String) = p.mapNotNull { c -> Character.digit(c, 10).takeIf { it >= 0 } }.joinToString("").takeLast(10)

  // true when this unfinished order must not be messaged
  fun skip(o: Order, list: List<Order>): Boolean {
    val others = list.filter { it.id != o.id && it.sameCustomer(o) }
    // paid an order placed after this one
    if (others.any { it.done && it.created >= o.created - 60_000L }) return true
    // went back and paid a slightly earlier try for the same product
    if (others.any { it.done && it.items == o.items && it.created >= o.created - 30 * 60_000L }) return true
    // tried again later: only the newest try is followed up, so the waiting time starts over from it
    return others.any { it.unfinished && it.phone.isNotEmpty() && (it.created > o.created || (it.created == o.created && it.id > o.id)) }
  }
}
