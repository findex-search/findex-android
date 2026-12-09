package dev.findex.agent

/** A query handed to the Search tab by an automation app (Automation.SEARCH). */
object PendingQuery {
    @Volatile
    private var query: String? = null

    fun set(q: String) {
        query = q
    }

    fun take(): String? = query.also { query = null }
}
