package __PKG__.worldcup

/** Pure random pick. Repeats allowed (per spec). Skips blank bodies; null on empty pool. */
object WorldCupMessagePicker {

    fun pick(messages: List<WorldCupMessage>): WorldCupMessage? =
        messages.filter { it.body.isNotBlank() }.randomOrNull()
}
