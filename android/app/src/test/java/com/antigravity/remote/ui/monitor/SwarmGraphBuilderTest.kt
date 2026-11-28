package com.antigravity.remote.ui.monitor

import com.antigravity.remote.data.model.SwarmBoardMessageDto
import com.antigravity.remote.data.model.SwarmDetailDto
import com.antigravity.remote.data.model.SwarmMemberDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwarmGraphBuilderTest {

    private fun sampleSwarm(): SwarmDetailDto = SwarmDetailDto(
        id = "swarm_1",
        title = "Mobile UX Upgrade",
        status = "active",
        members = listOf(
            SwarmMemberDto(
                name = "coordinator",
                role = "coordinator",
                model = "gemini-4-neon-xhigh",
                state = "working",
                killed = false,
                taskDescription = "Coordinate mobile UX tasks"
            ),
            SwarmMemberDto(
                name = "p2-bridge",
                role = "worker",
                model = "claude-opus-5-5-high",
                state = "working",
                killed = false,
                taskDescription = "Bridge APIs"
            ),
            SwarmMemberDto(
                name = "p2-android",
                role = "worker",
                model = "gemini-4-neon-medium",
                state = "waiting",
                killed = false,
                taskDescription = "Android UI"
            ),
            SwarmMemberDto(
                name = "old-worker",
                role = "worker",
                model = "gemini-4-neon-low",
                state = "killed",
                killed = true,
                taskDescription = "Completed earlier"
            )
        ),
        messages = listOf(
            SwarmBoardMessageDto(
                seq = 1,
                agent = "coordinator",
                text = "@p2-bridge please expose swarm graph endpoints",
                mentions = listOf("p2-bridge")
            ),
            SwarmBoardMessageDto(
                seq = 2,
                agent = "coordinator",
                text = "@p2-android @old-worker start phase 1",
                mentions = listOf("p2-android", "old-worker")
            ),
            SwarmBoardMessageDto(
                seq = 3,
                agent = "p2-bridge",
                text = "@coordinator [done] bridge endpoints landed",
                isDone = true,
                mentions = listOf("coordinator")
            ),
            SwarmBoardMessageDto(
                seq = 4,
                agent = "p2-bridge",
                text = "@coordinator @p2-android ready for verification",
                mentions = emptyList() // tests fallback regex mention parsing
            )
        )
    )

    @Test
    fun buildsNodesDirectedMentionEdgesAndPlaybackHighlightsUpToMaxSeq() {
        val swarm = sampleSwarm()

        // Playback at seq 2: only messages #1 and #2 are visible
        val snapAt2 = SwarmGraphBuilder.build(swarm, maxSeq = 2, hideInactive = false)
        assertEquals(4, snapAt2.nodes.size)
        assertEquals("coordinator", snapAt2.nodes.first().name)
        assertEquals(2, snapAt2.visibleMessagesCount)
        assertEquals(4, snapAt2.totalMessages)
        assertEquals(2, snapAt2.currentMessage?.seq)
        assertEquals("coordinator", snapAt2.activeSender)
        assertEquals(setOf("p2-android", "old-worker"), snapAt2.activeRecipients)

        val coordToBridge = snapAt2.edges.find { it.from == "coordinator" && it.to == "p2-bridge" }
        assertNotNull(coordToBridge)
        assertEquals(1, coordToBridge!!.count)
        assertFalse(coordToBridge.isHighlighted)

        val coordToAndroid = snapAt2.edges.find { it.from == "coordinator" && it.to == "p2-android" }
        assertNotNull(coordToAndroid)
        assertTrue(coordToAndroid!!.isHighlighted)

        // Full playback (maxSeq = null): fallback regex parsing on #4 increments p2-bridge -> coordinator to 2
        val fullSnap = SwarmGraphBuilder.build(swarm, maxSeq = null, hideInactive = false)
        assertEquals(4, fullSnap.visibleMessagesCount)
        assertEquals("p2-bridge", fullSnap.activeSender)
        assertEquals(setOf("coordinator", "p2-android"), fullSnap.activeRecipients)

        val bridgeToCoord = fullSnap.edges.find { it.from == "p2-bridge" && it.to == "coordinator" }
        assertNotNull(bridgeToCoord)
        assertEquals(2, bridgeToCoord!!.count)
        assertTrue(bridgeToCoord.isHighlighted)
    }

    @Test
    fun hideInactiveFiltersKilledWorkersAndTheirEdges() {
        val swarm = sampleSwarm()
        val snap = SwarmGraphBuilder.build(swarm, maxSeq = null, hideInactive = true)

        val nodeNames = snap.nodes.map { it.name }.toSet()
        assertTrue("coordinator" in nodeNames)
        assertTrue("p2-bridge" in nodeNames)
        assertTrue("p2-android" in nodeNames)
        assertFalse("old-worker" in nodeNames)

        assertTrue(snap.edges.none { it.from == "old-worker" || it.to == "old-worker" })
    }

    @Test
    fun progressivePlaybackOnlyRevealsNodesParticipatingUpToMaxSeq() {
        val base = sampleSwarm()
        val futureWorker = SwarmMemberDto(
            name = "late-verifier",
            role = "worker",
            model = "gemini-4-neon-medium",
            state = "waiting",
            killed = false,
            taskDescription = "Joins at seq 5"
        )
        val swarm = base.copy(
            members = base.members + futureWorker,
            messages = base.messages + SwarmBoardMessageDto(
                seq = 5,
                agent = "coordinator",
                text = "@late-verifier run final smoke check",
                mentions = listOf("late-verifier")
            )
        )

        // At seq 1: only coordinator + p2-bridge have participated
        val snapAt1 = SwarmGraphBuilder.build(swarm, maxSeq = 1, hideInactive = false)
        assertEquals(setOf("coordinator", "p2-bridge"), snapAt1.nodes.map { it.name }.toSet())
        assertFalse(snapAt1.nodes.any { it.name == "p2-android" })
        assertFalse(snapAt1.nodes.any { it.name == "old-worker" })
        assertFalse(snapAt1.nodes.any { it.name == "late-verifier" })

        // At seq 2: p2-android and old-worker join, but late-verifier is still hidden
        val snapAt2 = SwarmGraphBuilder.build(swarm, maxSeq = 2, hideInactive = false)
        assertEquals(
            setOf("coordinator", "p2-bridge", "p2-android", "old-worker"),
            snapAt2.nodes.map { it.name }.toSet()
        )
        assertFalse(snapAt2.nodes.any { it.name == "late-verifier" })

        // At seq 5 (live head): all 5 nodes are visible
        val snapAt5 = SwarmGraphBuilder.build(swarm, maxSeq = 5, hideInactive = false)
        assertEquals(5, snapAt5.nodes.size)
        assertTrue(snapAt5.nodes.any { it.name == "late-verifier" })
    }
}
