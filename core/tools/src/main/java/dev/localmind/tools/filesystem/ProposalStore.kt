package dev.localmind.tools.filesystem

/**
 * Patches proposed during this session, keyed by id.
 *
 * In memory on purpose: a proposal is only valid for the file content it was
 * generated from, and that content may be gone after a restart. Losing
 * proposals on process death is the safe failure.
 */
class ProposalStore(private val maxEntries: Int = 12) {

    private val proposals = LinkedHashMap<String, PatchEngine.Proposal>()

    @Synchronized
    fun put(proposal: PatchEngine.Proposal) {
        proposals[proposal.id] = proposal
        while (proposals.size > maxEntries) {
            val oldest = proposals.keys.firstOrNull() ?: break
            proposals.remove(oldest)
        }
    }

    @Synchronized
    fun get(id: String): PatchEngine.Proposal? = proposals[id]

    @Synchronized
    fun remove(id: String) {
        proposals.remove(id)
    }

    @Synchronized
    fun all(): List<PatchEngine.Proposal> = proposals.values.toList()

    @Synchronized
    fun clear() = proposals.clear()
}
