package com.antigravity.remote.ui.monitor

import com.antigravity.remote.data.model.SwarmBoardMessageDto
import com.antigravity.remote.data.model.SwarmDetailDto
import com.antigravity.remote.data.model.SwarmMemberDto
import com.antigravity.remote.ui.components.MessageSanitizer

data class SwarmGraphNode(
    val name: String,
    val role: String,
    val state: String,
    val isCoordinator: Boolean,
    val isActive: Boolean,
    val modelLabel: String,
    val taskDescription: String,
    val sentCount: Int,
    val receivedMentions: Int,
    val latestPost: SwarmBoardMessageDto?
)

data class SwarmGraphEdge(
    val from: String,
    val to: String,
    val count: Int,
    val isHighlighted: Boolean,
    val lastSeq: Int
)

data class SwarmGraphSnapshot(
    val nodes: List<SwarmGraphNode>,
    val edges: List<SwarmGraphEdge>,
    val currentMessage: SwarmBoardMessageDto?,
    val activeSender: String?,
    val activeRecipients: Set<String>,
    val totalMessages: Int,
    val visibleMessagesCount: Int
)

/**
 * Pure helper that computes swarm graph nodes, directed @mention edges,
 * playback-step highlights, and inactive-node filtering up to a given board seq.
 */
object SwarmGraphBuilder {

    private val mentionRegex = Regex("""(?<![A-Za-z0-9_])@([A-Za-z0-9][A-Za-z0-9_-]{0,31})""")

    fun extractMentions(message: SwarmBoardMessageDto): List<String> {
        val raw = if (message.mentions.isNotEmpty()) {
            message.mentions
        } else {
            mentionRegex.findAll(message.text).map { it.groupValues[1] }.toList()
        }
        return raw
            .map { it.trim().removePrefix("@") }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
    }

    fun build(
        swarm: SwarmDetailDto,
        maxSeq: Int? = null,
        hideInactive: Boolean = false
    ): SwarmGraphSnapshot {
        val orderedMessages = swarm.messages.sortedBy { it.seq }
        val latestSeq = orderedMessages.lastOrNull()?.seq
        val isProgressivePlayback = maxSeq != null && latestSeq != null && maxSeq < latestSeq
        val visibleMessages = if (maxSeq == null) {
            orderedMessages
        } else {
            orderedMessages.filter { it.seq <= maxSeq }
        }
        val currentMessage = visibleMessages.lastOrNull()

        // Canonical member registry (keyed by lowercase name)
        val memberByLower = linkedMapOf<String, SwarmMemberDto>()
        swarm.members.forEach { member ->
            val key = member.name.trim().lowercase()
            if (key.isNotEmpty() && key !in memberByLower) {
                memberByLower[key] = member
            }
        }

        // Ensure any agent that posted in visibleMessages exists as a node
        visibleMessages.forEach { msg ->
            val senderName = msg.agent.trim()
            val key = senderName.lowercase()
            if (key.isNotEmpty() && key !in memberByLower) {
                memberByLower[key] = SwarmMemberDto(
                    name = senderName,
                    role = if (key == "coordinator") "coordinator" else "worker",
                    state = "waiting",
                    killed = false
                )
            }
        }

        val sentCounts = mutableMapOf<String, Int>()
        val receivedCounts = mutableMapOf<String, Int>()
        val latestPostByLower = mutableMapOf<String, SwarmBoardMessageDto>()
        val participatedKeys = mutableSetOf<String>()

        data class EdgeAccum(var count: Int = 0, var lastSeq: Int = 0)
        val edgeAccums = linkedMapOf<Pair<String, String>, EdgeAccum>()

        var activeSenderCanonical: String? = null
        val activeRecipientCanonicals = linkedSetOf<String>()

        visibleMessages.forEach { msg ->
            val senderKey = msg.agent.trim().lowercase()
            val senderMember = memberByLower[senderKey] ?: return@forEach
            val senderCanonical = senderMember.name

            participatedKeys.add(senderKey)
            sentCounts[senderKey] = (sentCounts[senderKey] ?: 0) + 1
            latestPostByLower[senderKey] = msg

            val isCurrent = currentMessage != null && msg.seq == currentMessage.seq
            if (isCurrent) {
                activeSenderCanonical = senderCanonical
            }

            val mentions = extractMentions(msg)
            mentions.forEach { rawTarget ->
                val targetKey = rawTarget.lowercase()
                if (targetKey == "all") return@forEach
                val targetMember = memberByLower[targetKey] ?: return@forEach
                if (targetKey == senderKey) return@forEach

                val targetCanonical = targetMember.name
                participatedKeys.add(targetKey)
                receivedCounts[targetKey] = (receivedCounts[targetKey] ?: 0) + 1

                val pair = senderCanonical to targetCanonical
                val acc = edgeAccums.getOrPut(pair) { EdgeAccum() }
                acc.count += 1
                if (msg.seq > acc.lastSeq) acc.lastSeq = msg.seq

                if (isCurrent) {
                    activeRecipientCanonicals.add(targetCanonical)
                }
            }
        }

        val allNodes = memberByLower.values.mapNotNull { member ->
            val key = member.name.trim().lowercase()
            val isCoord = member.role.equals("coordinator", ignoreCase = true) || key == "coordinator"
            // Progressive reveal: during historical playback (maxSeq < latestSeq),
            // only show nodes that have appeared/participated up to maxSeq (plus coordinator).
            if (isProgressivePlayback && !isCoord && key !in participatedKeys) {
                return@mapNotNull null
            }
            val normalizedState = when {
                member.killed || member.state.equals("killed", ignoreCase = true) -> "killed"
                member.state.equals("working", ignoreCase = true) -> "working"
                member.state.equals("stopped", ignoreCase = true) -> "stopped"
                else -> "waiting"
            }
            val isActive = normalizedState == "working" || normalizedState == "waiting"
            SwarmGraphNode(
                name = member.name,
                role = if (isCoord) "coordinator" else "worker",
                state = normalizedState,
                isCoordinator = isCoord,
                isActive = isActive,
                modelLabel = MessageSanitizer.humanizeModelName(
                    member.modelDisplayName.ifBlank { member.model }
                ),
                taskDescription = member.taskDescription,
                sentCount = sentCounts[key] ?: 0,
                receivedMentions = receivedCounts[key] ?: 0,
                latestPost = latestPostByLower[key]
            )
        }

        val filteredNodes = if (hideInactive) {
            allNodes.filter { it.isActive || it.isCoordinator }
        } else {
            allNodes
        }.sortedWith(
            compareBy<SwarmGraphNode>(
                { if (it.isCoordinator) 0 else 1 },
                { stateSortOrder(it.state) },
                { it.name.lowercase() }
            )
        )

        val visibleNodeNames = filteredNodes.map { it.name }.toSet()

        val edges = edgeAccums.entries
            .filter { (pair, _) -> pair.first in visibleNodeNames && pair.second in visibleNodeNames }
            .map { (pair, acc) ->
                val highlighted = activeSenderCanonical == pair.first && pair.second in activeRecipientCanonicals
                SwarmGraphEdge(
                    from = pair.first,
                    to = pair.second,
                    count = acc.count,
                    isHighlighted = highlighted,
                    lastSeq = acc.lastSeq
                )
            }
            .sortedWith(compareBy<SwarmGraphEdge>({ it.isHighlighted }, { it.count }))

        return SwarmGraphSnapshot(
            nodes = filteredNodes,
            edges = edges,
            currentMessage = currentMessage,
            activeSender = activeSenderCanonical?.takeIf { it in visibleNodeNames },
            activeRecipients = activeRecipientCanonicals.filter { it in visibleNodeNames }.toSet(),
            totalMessages = orderedMessages.size,
            visibleMessagesCount = visibleMessages.size
        )
    }

    private fun stateSortOrder(state: String): Int = when (state) {
        "working" -> 0
        "waiting" -> 1
        "stopped" -> 2
        else -> 3
    }
}
