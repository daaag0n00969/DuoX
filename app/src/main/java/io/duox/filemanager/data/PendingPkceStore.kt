package io.duox.filemanager.data

data class PendingPkce(
    val clientId: String,
    val verifier: String,
    val state: String,
    val redirectUri: String,
) {
    fun acceptsCallbackState(returned: String): Boolean = returned.isNotBlank() && state == returned
}

interface PendingPkceStore {
    fun save(session: PendingPkce)
    fun load(): PendingPkce?
    fun clear()
}

class MemoryPendingPkceStore : PendingPkceStore {
    private var session: PendingPkce? = null
    override fun save(session: PendingPkce) {
        this.session = session
    }
    override fun load(): PendingPkce? = session
    override fun clear() {
        session = null
    }
}
