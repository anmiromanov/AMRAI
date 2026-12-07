package com.amrai.agent.history

import ai.koog.agents.snapshot.feature.AgentCheckpointData
import ai.koog.agents.snapshot.providers.file.JVMFilePersistenceStorageProvider
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.RequestMetaInfo
import ai.koog.prompt.message.ResponseMetaInfo
import com.intellij.openapi.components.service
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.groups.Tuple.tuple
import testsupport.IntegrationTest
import java.util.*
import kotlin.io.path.Path
import kotlin.time.Clock
import kotlin.time.Instant

class AgentCheckpointHistoryServiceTest : IntegrationTest() {

    fun testListsThreadsAndPicksLatestNonTombstoneCheckpoint() {
        runBlocking {
            val storage = storage()
            val agentAId = "agent-a-${UUID.randomUUID()}"
            val agentBId = "agent-b-${UUID.randomUUID()}"

            storage.saveCheckpoint(
                agentAId,
                checkpoint(
                    checkpointId = "a-1",
                    createdAt = Instant.parse("2026-02-04T00:00:00Z"),
                    nodePath = "$agentAId/single_run/__finish__",
                    history = listOf(
                        Message.User("Initial prompt", RequestMetaInfo.Empty),
                        Message.Assistant("Initial response", ResponseMetaInfo.Empty)
                    )
                )
            )
            storage.saveCheckpoint(
                agentAId,
                checkpoint(
                    checkpointId = "a-2",
                    createdAt = Instant.parse("2026-02-04T00:05:00Z"),
                    nodePath = "$agentAId/single_run/nodeExecuteTool",
                    history = listOf(
                        Message.User("Latest prompt", RequestMetaInfo.Empty),
                        Message.Assistant("Latest response", ResponseMetaInfo.Empty)
                    )
                )
            )
            storage.saveCheckpoint(
                agentAId,
                checkpoint(
                    checkpointId = "a-3-tombstone",
                    createdAt = Instant.parse("2026-02-04T00:06:00Z"),
                    nodePath = "$agentAId/single_run/__finish__",
                    history = emptyList(),
                    tombstone = true
                )
            )
            storage.saveCheckpoint(
                agentBId,
                checkpoint(
                    checkpointId = "b-1",
                    createdAt = Instant.parse("2026-02-04T00:01:00Z"),
                    nodePath = "$agentBId/single_run/__start__",
                    history = listOf(Message.User("Thread B", RequestMetaInfo.Empty))
                )
            )

            val scopedThreads = historyService()
                .listThreads()
                .filter { it.agentId == agentAId || it.agentId == agentBId }

            assertThat(scopedThreads)
                .extracting(
                    "agentId",
                    "latest.checkpointId",
                    "status",
                    "runCount",
                    "title",
                    "preview"
                )
                .containsExactlyInAnyOrder(
                    tuple(
                        agentAId,
                        "a-2",
                        ThreadStatus.PARTIAL,
                        2,
                        "Latest prompt",
                        "Latest response"
                    ),
                    tuple(agentBId, "b-1", ThreadStatus.UNKNOWN, 1, "Thread B", "")
                )
        }
    }

    fun testLoadsCheckpointByCheckpointReference() {
        runBlocking {
            val storage = storage()
            val agentId = "agent-z-${UUID.randomUUID()}"
            val persisted = checkpoint(
                checkpointId = "a-9",
                createdAt = Instant.parse("2026-02-04T00:15:00Z"),
                nodePath = "$agentId/single_run/__finish__",
                history = listOf(Message.User("Prompt", RequestMetaInfo.Empty))
            )
            storage.saveCheckpoint(agentId, persisted)

            val loaded = historyService().loadCheckpoint(CheckpointRef(agentId, "a-9"))

            assertThat(loaded).isNotNull
            assertThat(loaded!!.checkpointId).isEqualTo("a-9")
            assertThat(loaded.messageHistory).hasSize(1)
        }
    }

    fun testLoadCheckpointKeepsMessageOrderForOlderReference() {
        runBlocking {
            val storage = storage()
            val agentId = "agent-order-${UUID.randomUUID()}"
            val expectedHistory = listOf(
                Message.User("First prompt", RequestMetaInfo.Empty),
                Message.Assistant("First answer", ResponseMetaInfo.Empty),
                Message.User("Second prompt", RequestMetaInfo.Empty),
                Message.Tool.Call(
                    id = "call-1",
                    tool = "Read",
                    content = """{"file_path":"Main.kt"}""",
                    metaInfo = ResponseMetaInfo.Empty
                ),
                Message.Tool.Result(
                    id = "call-1",
                    tool = "Read",
                    content = "file content",
                    metaInfo = RequestMetaInfo.Empty
                ),
                Message.Reasoning(
                    content = "Reasoning after tool",
                    metaInfo = ResponseMetaInfo.Empty
                ),
                Message.Assistant("Second answer", ResponseMetaInfo.Empty)
            )

            storage.saveCheckpoint(
                agentId,
                checkpoint(
                    checkpointId = "older",
                    createdAt = Instant.parse("2026-02-04T00:10:00Z"),
                    nodePath = "$agentId/single_run/nodeExecuteTool",
                    history = expectedHistory
                )
            )
            storage.saveCheckpoint(
                agentId,
                checkpoint(
                    checkpointId = "newer",
                    createdAt = Instant.parse("2026-02-04T00:20:00Z"),
                    nodePath = "$agentId/single_run/nodeExecuteTool",
                    history = listOf(
                        Message.User("Newer prompt", RequestMetaInfo.Empty),
                        Message.Assistant("Newer answer", ResponseMetaInfo.Empty)
                    )
                )
            )

            val loaded = historyService().loadCheckpoint(CheckpointRef(agentId, "older"))

            assertThat(loaded).isNotNull
            assertThat(loaded!!.checkpointId).isEqualTo("older")
            assertThat(loaded.messageHistory.map(::messageSignature))
                .containsExactly(
                    "user:First prompt",
                    "assistant:First answer",
                    "user:Second prompt",
                    "call:call-1:Read",
                    "result:call-1:Read",
                    "reasoning:Reasoning after tool",
                    "assistant:Second answer"
                )
        }
    }

    fun testListThreadsPageKeepsStableOrderAcrossPages() {
        runBlocking {
            val storage = storage()
            val runId = "agent-page-${UUID.randomUUID()}"
            val agentIds = (1..5).map { index -> "$runId-$index" }

            agentIds.forEachIndexed { index, agentId ->
                storage.saveCheckpoint(
                    agentId,
                    checkpoint(
                        checkpointId = "page-$index",
                        createdAt = Instant.parse("2099-01-0${index + 1}T00:00:00Z"),
                        nodePath = "$agentId/single_run/nodeExecuteTool",
                        history = listOf(
                            Message.User("Page prompt $index", RequestMetaInfo.Empty),
                            Message.Assistant("Page answer $index", ResponseMetaInfo.Empty)
                        )
                    )
                )
            }

            val service = historyService()
            val first = service.listThreadsPage(runId, offset = 0, limit = 2)
            val second = service.listThreadsPage(runId, offset = 2, limit = 2)
            val third = service.listThreadsPage(runId, offset = 4, limit = 2)

            assertThat(first.total).isEqualTo(5)
            assertThat(first.hasMore).isTrue()
            assertThat(second.hasMore).isTrue()
            assertThat(third.hasMore).isFalse()

            val orderedAgentIds = (first.items + second.items + third.items).map { it.agentId }
            assertThat(orderedAgentIds)
                .containsExactly(
                    "$runId-5",
                    "$runId-4",
                    "$runId-3",
                    "$runId-2",
                    "$runId-1"
                )
            assertThat(orderedAgentIds).doesNotHaveDuplicates()
        }
    }

    fun testListThreadsPageWithoutQueryReturnsNonOverlappingPages() {
        runBlocking {
            val storage = storage()
            val runId = "agent-light-page-${UUID.randomUUID()}"
            repeat(3) { index ->
                val agentId = "$runId-$index"
                storage.saveCheckpoint(
                    agentId,
                    checkpoint(
                        checkpointId = "light-$index",
                        createdAt = Instant.parse("2099-02-0${index + 1}T00:00:00Z"),
                        nodePath = "$agentId/single_run/nodeExecuteTool",
                        history = listOf(
                            Message.User("Light prompt $index", RequestMetaInfo.Empty),
                            Message.Assistant("Light answer $index", ResponseMetaInfo.Empty)
                        )
                    )
                )
            }

            val service = historyService()
            val first = service.listThreadsPage("", offset = 0, limit = 10)
            val second = service.listThreadsPage("", offset = 10, limit = 10)

            assertThat(first.total).isGreaterThanOrEqualTo(first.items.size)
            assertThat(first.items).isNotEmpty()
            assertThat((first.items + second.items).map { it.agentId }).doesNotHaveDuplicates()
        }
    }

    private fun messageSignature(message: Message): String {
        return when (message) {
            is Message.User -> "user:${message.content}"
            is Message.Assistant -> "assistant:${message.content}"
            is Message.Reasoning -> "reasoning:${message.content}"
            is Message.Tool.Call -> "call:${message.id}:${message.tool}"
            is Message.Tool.Result -> "result:${message.id}:${message.tool}"
            is Message.System -> "system:${message.content}"
            else -> "other:${message.content}"
        }
    }

    fun testLoadResumeCheckpointFallsBackWhenLatestIsFinishNode() {
        runBlocking {
            val storage = storage()
            val agentId = "agent-r-${UUID.randomUUID()}"
            storage.saveCheckpoint(
                agentId,
                checkpoint(
                    checkpointId = "r-1",
                    createdAt = Instant.parse("2026-02-04T01:00:00Z"),
                    nodePath = "$agentId/single_run/nodeExecuteTool",
                    history = listOf(Message.User("First", RequestMetaInfo.Empty))
                )
            )
            storage.saveCheckpoint(
                agentId,
                checkpoint(
                    checkpointId = "r-2",
                    createdAt = Instant.parse("2026-02-04T01:01:00Z"),
                    nodePath = "$agentId/single_run/__finish__",
                    history = listOf(Message.Assistant("Done", ResponseMetaInfo.Empty))
                )
            )

            val resume = historyService().loadResumeCheckpoint(CheckpointRef(agentId, "r-2"))

            assertThat(resume).isNotNull
            assertThat(resume!!.checkpointId).isEqualTo("r-1")
        }
    }

    fun testLoadLatestResumeCheckpointPrefersResumableNodeWhenLatestIsFinish() {
        runBlocking {
            val storage = storage()
            val agentId = "agent-latest-resume-${UUID.randomUUID()}"
            storage.saveCheckpoint(
                agentId,
                checkpoint(
                    checkpointId = "latest-resumable",
                    createdAt = Instant.parse("2026-02-04T01:00:00Z"),
                    nodePath = "$agentId/single_run/nodeExecuteTool",
                    history = listOf(Message.User("First", RequestMetaInfo.Empty))
                )
            )
            storage.saveCheckpoint(
                agentId,
                checkpoint(
                    checkpointId = "latest-finish",
                    createdAt = Instant.parse("2026-02-04T01:01:00Z"),
                    nodePath = "$agentId/single_run/__finish__",
                    history = listOf(Message.Assistant("Done", ResponseMetaInfo.Empty))
                )
            )

            val latestResume = historyService().loadLatestResumeCheckpoint(agentId)

            assertThat(latestResume).isNotNull
            assertThat(latestResume!!.checkpointId).isEqualTo("latest-resumable")
        }
    }

    fun testLoadLatestResumeCheckpointSkipsDanglingToolCallCheckpoint() {
        runBlocking {
            val storage = storage()
            val agentId = "agent-dangling-tool-${UUID.randomUUID()}"
            storage.saveCheckpoint(
                agentId,
                checkpoint(
                    checkpointId = "safe-resume",
                    createdAt = Instant.parse("2026-02-04T01:00:00Z"),
                    nodePath = "$agentId/single_run/nodeExecuteTool",
                    history = listOf(
                        Message.User("Investigate issue", RequestMetaInfo.Empty),
                        Message.Assistant("I will inspect it", ResponseMetaInfo.Empty)
                    )
                )
            )
            storage.saveCheckpoint(
                agentId,
                checkpoint(
                    checkpointId = "dangling-tool",
                    createdAt = Instant.parse("2026-02-04T01:01:00Z"),
                    nodePath = "$agentId/single_run/nodeExecuteTool",
                    history = listOf(
                        Message.User("Investigate issue", RequestMetaInfo.Empty),
                        Message.Tool.Call(
                            id = "call-1",
                            tool = "Task",
                            content = """{"prompt":"inspect"}""",
                            metaInfo = ResponseMetaInfo.Empty
                        )
                    )
                )
            )

            val latestResume = historyService().loadLatestResumeCheckpoint(agentId)

            assertThat(latestResume).isNotNull
            assertThat(latestResume!!.checkpointId).isEqualTo("safe-resume")
        }
    }

    fun testPrefersLatestTodoWriteTitleForThreadTitle() {
        runBlocking {
            val storage = storage()
            val agentId = "agent-todo-${UUID.randomUUID()}"

            storage.saveCheckpoint(
                agentId,
                checkpoint(
                    checkpointId = "todo-1",
                    createdAt = Instant.parse("2026-02-04T01:02:00Z"),
                    nodePath = "$agentId/single_run/nodeExecuteTool",
                    history = listOf(
                        Message.User("Please debug the crash", RequestMetaInfo.Empty),
                        Message.Tool.Call(
                            id = "tool-1",
                            tool = "TodoWrite",
                            content = """{"title":"Fix crash flow","todos":[]}""",
                            metaInfo = ResponseMetaInfo.Empty
                        ),
                        Message.User("Also handle retries", RequestMetaInfo.Empty)
                    )
                )
            )

            val thread = historyService().listThreads().first { it.agentId == agentId }

            assertThat(thread.title).isEqualTo("Fix crash flow")
        }
    }

    fun testFallsBackToLatestUserMessageWhenNoTodoWriteTitleExists() {
        runBlocking {
            val storage = storage()
            val agentId = "agent-user-${UUID.randomUUID()}"

            storage.saveCheckpoint(
                agentId,
                checkpoint(
                    checkpointId = "user-1",
                    createdAt = Instant.parse("2026-02-04T01:03:00Z"),
                    nodePath = "$agentId/single_run/nodeExecuteTool",
                    history = listOf(
                        Message.User("First request", RequestMetaInfo.Empty),
                        Message.Tool.Call(
                            id = "tool-2",
                            tool = "TodoWrite",
                            content = """{"title":" ","todos":[]}""",
                            metaInfo = ResponseMetaInfo.Empty
                        ),
                        Message.User("Latest request", RequestMetaInfo.Empty)
                    )
                )
            )

            val thread = historyService().listThreads().first { it.agentId == agentId }

            assertThat(thread.title).isEqualTo("Latest request")
        }
    }

    fun testSkipsCacheableUserMessagesWhenResolvingThreadTitle() {
        runBlocking {
            val storage = storage()
            val agentId = "agent-cacheable-${UUID.randomUUID()}"

            storage.saveCheckpoint(
                agentId,
                checkpoint(
                    checkpointId = "cacheable-1",
                    createdAt = Instant.parse("2026-02-04T01:04:00Z"),
                    nodePath = "$agentId/single_run/nodeExecuteTool",
                    history = listOf(
                        Message.User(
                            "Project-level instruction payload",
                            RequestMetaInfo(
                                timestamp = Clock.System.now(),
                                metadata = JsonObject(
                                    mapOf("cacheable" to JsonPrimitive(true))
                                )
                            )
                        ),
                        Message.User("Real user request", RequestMetaInfo.Empty)
                    )
                )
            )

            val thread = historyService().listThreads().first { it.agentId == agentId }

            assertThat(thread.title).isEqualTo("Real user request")
        }
    }

    private fun storage(): JVMFilePersistenceStorageProvider {
        return JVMFilePersistenceStorageProvider(Path(project.basePath ?: "", ".proxyai"))
    }

    private fun historyService(): AgentCheckpointHistoryService {
        return project.service()
    }

    private fun checkpoint(
        checkpointId: String,
        createdAt: Instant,
        nodePath: String,
        history: List<Message>,
        tombstone: Boolean = false
    ): AgentCheckpointData {
        val properties = if (tombstone) {
            JsonObject(mapOf("tombstone" to JsonPrimitive(true)))
        } else {
            null
        }

        return AgentCheckpointData(
            checkpointId = checkpointId,
            createdAt = createdAt,
            nodePath = nodePath,
            lastInput = null,
            lastOutput = buildJsonObject {
                put("history_size", JsonPrimitive(history.size))
            },
            messageHistory = history,
            version = 0L,
            properties = properties
        )
    }
}
