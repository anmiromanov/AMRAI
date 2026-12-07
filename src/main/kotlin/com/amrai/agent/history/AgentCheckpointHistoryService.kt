package com.amrai.agent.history

import ai.koog.agents.snapshot.feature.AgentCheckpointData
import ai.koog.agents.snapshot.feature.isTombstone
import ai.koog.agents.snapshot.providers.file.JVMFilePersistenceStorageProvider
import ai.koog.agents.snapshot.providers.filters.AgentCheckpointPredicateFilter
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.project.Project
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path as NioPath
import kotlin.io.path.Path
import ai.koog.prompt.message.Message as PromptMessage

@Service(Service.Level.PROJECT)
class AgentCheckpointHistoryService(project: Project) {

    companion object {
        private val logger = thisLogger()
    }

    private val root = Path(project.basePath ?: "", ".proxyai")
    private val checkpointsRoot = root.resolve("checkpoints")
    internal val checkpointStorage = JVMFilePersistenceStorageProvider(root)

    private data class AgentFolderSnapshot(
        val agentId: String,
        val checkpointCount: Int,
        val latestModifiedMillis: Long
    )

    private data class CachedThreadSummary(
        val snapshot: AgentFolderSnapshot,
        val summary: AgentHistoryThreadSummary?
    )

    private val summaryCache = HashMap<String, CachedThreadSummary>()
    private val summaryLoadSemaphore = Semaphore(4)
    private val threadSummaryComparator =
        compareByDescending<AgentHistoryThreadSummary> { it.latestCreatedAt }
            .thenBy { it.agentId }

    suspend fun listThreads(limit: Int? = null): List<AgentHistoryThreadSummary> =
        withContext(Dispatchers.IO) {
            val summaries = loadThreadSummaries()

            return@withContext if (limit == null) summaries else summaries.take(limit)
        }

    suspend fun listThreadsPage(
        query: String,
        offset: Int,
        limit: Int,
    ): AgentHistoryPage = withContext(Dispatchers.IO) {
        val safeOffset = offset.coerceAtLeast(0)
        val safeLimit = limit.coerceAtLeast(1)
        val normalizedQuery = query.trim()

        if (normalizedQuery.isBlank()) {
            val snapshots = loadAgentFolders()
            pruneSummaryCache(snapshots)
            if (safeOffset >= snapshots.size) {
                return@withContext AgentHistoryPage(emptyList(), false, snapshots.size)
            }

            val endIndex = (safeOffset + safeLimit).coerceAtMost(snapshots.size)
            val pageItems = loadSummaries(snapshots.subList(safeOffset, endIndex))
                .filterNotNull()
                .sortedWith(threadSummaryComparator)

            return@withContext AgentHistoryPage(
                items = pageItems,
                hasMore = endIndex < snapshots.size,
                total = snapshots.size
            )
        }

        val filtered = filterSummaries(loadThreadSummaries(), normalizedQuery)
        if (safeOffset >= filtered.size) {
            return@withContext AgentHistoryPage(emptyList(), false, filtered.size)
        }
        val endIndex = (safeOffset + safeLimit).coerceAtMost(filtered.size)
        AgentHistoryPage(
            items = filtered.subList(safeOffset, endIndex),
            hasMore = endIndex < filtered.size,
            total = filtered.size
        )
    }

    suspend fun loadCheckpoint(ref: CheckpointRef): AgentCheckpointData? =
        withContext(Dispatchers.IO) {
            val checkpoints = getCheckpoints(ref.agentId)
            checkpoints.firstOrNull { it.checkpointId == ref.checkpointId }
        }

    suspend fun loadResumeCheckpoint(ref: CheckpointRef): AgentCheckpointData? =
        withContext(Dispatchers.IO) {
            val checkpoints = getCheckpoints(ref.agentId)
                .sortedByDescending { it.createdAt }
            if (checkpoints.isEmpty()) return@withContext null

            val preferred = checkpoints.firstOrNull { it.checkpointId == ref.checkpointId }
            if (preferred == null) {
                return@withContext checkpoints.firstOrNull { it.isSafeResumeCheckpoint() }
                    ?: checkpoints.firstOrNull { it.isResumableNode() }
            }
            if (preferred.isSafeResumeCheckpoint()) {
                return@withContext preferred
            }

            checkpoints
                .asSequence()
                .filter { it.createdAt <= preferred.createdAt }
                .firstOrNull { it.isSafeResumeCheckpoint() }
                ?: checkpoints
                    .asSequence()
                    .filter { it.createdAt <= preferred.createdAt }
                    .firstOrNull { it.isResumableNode() }
                ?: checkpoints.firstOrNull { it.isResumableNode() }
        }

    suspend fun loadLatestResumeCheckpoint(agentId: String): AgentCheckpointData? =
        withContext(Dispatchers.IO) {
            val checkpoints = getCheckpoints(agentId)
            checkpoints
                .filter { it.isSafeResumeCheckpoint() }
                .maxByOrNull { it.createdAt }
                ?: checkpoints
                    .filter { it.isResumableNode() }
                    .maxByOrNull { it.createdAt }
                ?: checkpoints.maxByOrNull { it.createdAt }
        }

    suspend fun listCheckpoints(agentId: String): List<AgentCheckpointData> =
        withContext(Dispatchers.IO) {
            getCheckpoints(agentId)
                .sortedByDescending { it.createdAt }
        }

    private suspend fun buildSummary(agentId: String): AgentHistoryThreadSummary? {
        val checkpoints = getCheckpoints(agentId)
        if (checkpoints.isEmpty()) {
            return null
        }

        val latest = checkpoints.maxBy { it.createdAt }
        val status = when (latest.nodePath.substringAfterLast('/')) {
            "__finish__" -> ThreadStatus.COMPLETED
            "__start__" -> ThreadStatus.UNKNOWN
            else -> ThreadStatus.PARTIAL
        }

        val title = extractThreadTitle(latest.messageHistory)

        val lastAssistant = latest.messageHistory
            .asReversed()
            .firstNotNullOfOrNull { msg ->
                when (msg) {
                    is PromptMessage.Assistant -> toSingleLine(msg.content).takeIf { it.isNotBlank() }
                    is PromptMessage.Reasoning -> toSingleLine(msg.content).takeIf { it.isNotBlank() }
                    else -> null
                }
            } ?: ""

        return AgentHistoryThreadSummary(
            agentId = agentId,
            latest = CheckpointRef(agentId, latest.checkpointId),
            latestCreatedAt = latest.createdAt,
            status = status,
            runCount = checkpoints.size,
            title = title.take(80),
            preview = lastAssistant.take(160)
        )
    }

    private fun extractThreadTitle(history: List<PromptMessage>): String {
        val todoWriteTitle = history
            .asReversed()
            .firstNotNullOfOrNull { message ->
                if (message !is PromptMessage.Tool.Call || !isTodoWriteTool(message.tool)) {
                    return@firstNotNullOfOrNull null
                }
                extractTodoWriteTitle(message.content)
            }

        if (!todoWriteTitle.isNullOrBlank()) {
            return toSingleLine(todoWriteTitle)
        }

        return history
            .asReversed()
            .firstNotNullOfOrNull { message ->
                val user = message as? PromptMessage.User ?: return@firstNotNullOfOrNull null
                if (shouldHideInAgentToolWindow(user)) {
                    return@firstNotNullOfOrNull null
                }
                user.content
                    .let(::toSingleLine)
                    .takeIf { it.isNotBlank() }
            } ?: "Recovered conversation"
    }

    private fun isTodoWriteTool(toolName: String): Boolean {
        return toolName.equals("TodoWrite", ignoreCase = true) ||
                toolName.equals("TodoWriteTool", ignoreCase = true)
    }

    private fun extractTodoWriteTitle(rawArgs: String): String? {
        val args = runCatching {
            Json.parseToJsonElement(rawArgs).jsonObject
        }.getOrNull() ?: return null

        return args["title"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() }
    }

    private fun toSingleLine(value: String): String {
        return value.replace("\\s+".toRegex(), " ").trim()
    }

    private fun AgentCheckpointData.isResumableNode(): Boolean {
        return nodePath.substringAfterLast('/') != "__finish__"
    }

    private fun AgentCheckpointData.isSafeResumeCheckpoint(): Boolean {
        return isResumableNode() &&
                AgentMessageHistorySanitizer.isSafeForNewUserTurn(messageHistory)
    }

    private suspend fun getCheckpoints(agentId: String): List<AgentCheckpointData> =
        checkpointStorage.getCheckpoints(agentId, object : AgentCheckpointPredicateFilter {
            override fun check(checkpointData: AgentCheckpointData) = !checkpointData.isTombstone()
        })

    private suspend fun loadThreadSummaries(): List<AgentHistoryThreadSummary> {
        val snapshots = loadAgentFolders()
        pruneSummaryCache(snapshots)
        return loadSummaries(snapshots)
            .filterNotNull()
            .sortedWith(threadSummaryComparator)
    }

    private suspend fun loadAgentFolders(): List<AgentFolderSnapshot> = withContext(Dispatchers.IO) {
        if (!Files.exists(checkpointsRoot)) {
            return@withContext emptyList()
        }

        Files.newDirectoryStream(checkpointsRoot).use { directories ->
            directories
                .asSequence()
                .filter { Files.isDirectory(it) }
                .mapNotNull { directory ->
                    runCatching { readAgentFolderSnapshot(directory) }.getOrNull()
                }
                .filter { it.checkpointCount > 0 }
                .sortedWith(
                    compareByDescending<AgentFolderSnapshot> { it.latestModifiedMillis }
                        .thenBy { it.agentId }
                )
                .toList()
        }
    }

    private fun readAgentFolderSnapshot(directory: NioPath): AgentFolderSnapshot {
        var checkpointCount = 0
        var latestModified = Long.MIN_VALUE

        Files.newDirectoryStream(directory).use { entries ->
            entries.forEach { entry ->
                if (!Files.isRegularFile(entry)) {
                    return@forEach
                }
                checkpointCount += 1
                val modified = runCatching {
                    Files.getLastModifiedTime(entry).toMillis()
                }.getOrDefault(0L)
                if (modified > latestModified) {
                    latestModified = modified
                }
            }
        }

        return AgentFolderSnapshot(
            agentId = directory.fileName.toString(),
            checkpointCount = checkpointCount,
            latestModifiedMillis = latestModified
        )
    }

    private suspend fun loadSummaries(
        snapshots: List<AgentFolderSnapshot>
    ): List<AgentHistoryThreadSummary?> {
        if (snapshots.isEmpty()) {
            return emptyList()
        }
        return coroutineScope {
            snapshots.map { snapshot ->
                async {
                    summaryLoadSemaphore.withPermit {
                        loadSummary(snapshot)
                    }
                }
            }.awaitAll()
        }
    }

    private suspend fun loadSummary(snapshot: AgentFolderSnapshot): AgentHistoryThreadSummary? {
        val cached = synchronized(summaryCache) { summaryCache[snapshot.agentId] }
        if (cached != null && cached.snapshot == snapshot) {
            return cached.summary
        }

        val summary = try {
            buildSummary(snapshot.agentId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (throwable: Throwable) {
            logger.warn("Failed to load checkpoints for agentId=${snapshot.agentId}", throwable)
            null
        }

        synchronized(summaryCache) {
            summaryCache[snapshot.agentId] = CachedThreadSummary(snapshot, summary)
        }
        return summary
    }

    private fun pruneSummaryCache(snapshots: List<AgentFolderSnapshot>) {
        val activeAgentIds = snapshots.mapTo(HashSet()) { it.agentId }
        synchronized(summaryCache) {
            summaryCache.keys.retainAll(activeAgentIds)
        }
    }

    private fun filterSummaries(
        summaries: List<AgentHistoryThreadSummary>,
        query: String
    ): List<AgentHistoryThreadSummary> {
        val normalized = query.trim()
        if (normalized.isBlank()) {
            return summaries
        }
        return summaries.filter { item ->
            item.title.contains(normalized, ignoreCase = true) ||
                    item.preview.contains(normalized, ignoreCase = true) ||
                    item.agentId.contains(normalized, ignoreCase = true)
        }
    }
}
