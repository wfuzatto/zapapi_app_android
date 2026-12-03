package br.com.prodatastelecom.zapapi

/** Matches a local send placeholder with the backend row created for that send. */
internal object PendingMessageReconciliation {
    fun matchedPendingIds(
        pendingMessages: List<ChatMessage>,
        remoteMessages: List<ChatMessage>
    ): Set<String> {
        val remaining = pendingMessages
            .filter { it.isPending && it.direction.equals("outbound", ignoreCase = true) }
            .toMutableList()
        if (remaining.isEmpty()) return emptySet()

        val matchedPending = linkedSetOf<String>()
        val matchedRemote = mutableSetOf<String>()

        // Prefer exact Meta ID or local database ID when the backend provides either.
        remoteMessages.asSequence()
            .filter { it.direction.equals("outbound", ignoreCase = true) }
            .forEach { remote ->
                val candidate = remaining.firstOrNull { local ->
                    local.serverMessageId.isNotBlank() &&
                        (local.serverMessageId == remote.id ||
                            (remote.serverMessageId.isNotBlank() && local.serverMessageId == remote.serverMessageId))
                }
                if (candidate != null) {
                    matchedPending += candidate.id
                    matchedRemote += remote.id
                    remaining.remove(candidate)
                }
            }

        // Older backend responses do not expose the Meta message ID. A successful send receipt
        // proves the local send completed, so match its exact text/template against rows returned
        // for either a new-message poll or a status refresh of the loaded window.
        val semanticTypes = setOf("text", "template")
        val pendingGroups = remaining
            .filter { it.serverMessageId.isNotBlank() && it.type.lowercase() in semanticTypes }
            .groupBy { it.type.lowercase() to normalizedBody(it.text) }

        pendingGroups.forEach { (signature, locals) ->
            val remotes = remoteMessages.asSequence()
                .filter { it.id !in matchedRemote }
                .filter { it.direction.equals("outbound", ignoreCase = true) }
                .filter { it.type.lowercase() == signature.first }
                .filter { normalizedBody(it.text) == signature.second }
                .sortedBy { it.id.toLongOrNull() ?: Long.MAX_VALUE }
                .toList()

            // Repeated identical sends are paired with the newest matching rows, one per send.
            remotes.takeLast(locals.size).forEachIndexed { index, remote ->
                val local = locals[index]
                matchedPending += local.id
                matchedRemote += remote.id
            }
        }

        return matchedPending
    }

    private fun normalizedBody(value: String): String = value.trim().replace(Regex("\\s+"), " ")
}
