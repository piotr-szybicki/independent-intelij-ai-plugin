package com.github.piotrszybicki.independentintelijaiplugin.history

import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentReturn
import com.google.gson.Gson
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

@Service(Service.Level.PROJECT)
class ChatHistoryService(
    project: Project,
) : ChatHistoryIndex,
    ChatStore {
    private val log = Logger.getInstance(ChatHistoryService::class.java)
    private val gson = Gson()
    private val lock = Any()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun addChangeListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeChangeListener(listener: () -> Unit) {
        listeners -= listener
    }

    private fun notifyChanged() {
        listeners.forEach { listener -> runCatching { listener() } }
    }

    private val directory: Path =
        Paths.get(PathManager.getSystemPath(), "aiCodingAgentChat", "chats", project.locationHash)

    private data class Index(
        var activeId: String?,
        val chats: MutableList<ChatSummary>,
        val version: Int = INDEX_VERSION,
    )

    override fun chats(): List<ChatSummary> = synchronized(lock) { readIndex().chats.toList() }

    override fun activeId(): String? = synchronized(lock) { readIndex().activeId }

    override fun setActiveId(id: String?) {
        synchronized(lock) {
            runCatching {
                val index = readIndex()
                index.activeId = id
                writeIndex(index)
            }.onFailure { log.warn("Could not record the active chat: ${it.message}") }
        }
    }

    override fun load(id: String): StoredChat? =
        synchronized(lock) {
            runCatching {
                gson
                    .fromJson(Files.readString(fileFor(id)), StoredChat::class.java)
                    .takeIf { it.id.isNotEmpty() && it.messages.isNotEmpty() && it.transcript.isNotEmpty() }
            }.onFailure { log.warn("Could not read chat $id: ${it.message}") }.getOrNull()
        }

    override fun save(
        chat: StoredChat,
        active: Boolean,
    ) {
        if (chat.messages.isEmpty() || chat.transcript.isEmpty()) return
        synchronized(lock) {
            runCatching {
                Files.createDirectories(directory)
                writeAtomically(fileFor(chat.id), gson.toJson(chat))

                val index = readIndex()
                index.chats.removeAll { it.id == chat.id }
                index.chats.add(
                    chat.toSummary(),
                )
                index.chats.sortByDescending { it.updatedAt }
                index.activeId = if (active) chat.id else index.activeId?.takeIf { it != chat.id }
                prune(index)
                writeIndex(index)
            }.onFailure { log.warn("Could not save chat ${chat.id}: ${it.message}") }
        }
        notifyChanged()
    }

    fun updateTitle(
        chatId: String,
        title: String,
        summarized: Boolean = true,
    ): Boolean {
        val cleaned = title.trim()
        if (cleaned.isEmpty()) return false
        val updated =
            synchronized(lock) {
                val chat = load(chatId) ?: return false
                val renamed = chat.copy(title = cleaned, titleSummarized = summarized)
                runCatching {
                    Files.createDirectories(directory)
                    writeAtomically(fileFor(chatId), gson.toJson(renamed))

                    val index = readIndex()
                    index.chats.removeAll { it.id == chatId }
                    index.chats.add(renamed.toSummary())
                    index.chats.sortByDescending { it.updatedAt }
                    writeIndex(index)
                    true
                }.onFailure { log.warn("Could not update title for chat $chatId: ${it.message}") }
                    .getOrDefault(false)
            }
        if (updated) notifyChanged()
        return updated
    }

    override fun addReturn(
        chatId: String,
        returned: AgentReturn,
    ): Boolean {
        synchronized(lock) {
            val chat = load(chatId) ?: return false
            save(
                chat.copy(returns = chat.returns.orEmpty() + returned, updatedAt = System.currentTimeMillis()),
                active = readIndex().activeId == chatId,
            )
            return true
        }
    }

    override fun delete(id: String) {
        synchronized(lock) {
            runCatching {
                Files.deleteIfExists(fileFor(id))
                val index = readIndex()
                index.chats.removeAll { it.id == id }
                if (index.activeId == id) index.activeId = null
                writeIndex(index)
            }.onFailure { log.warn("Could not delete chat $id: ${it.message}") }
        }
        notifyChanged()
    }

    override fun deleteAll() {
        synchronized(lock) {
            runCatching {
                chatIdsOnDisk().forEach { id -> Files.deleteIfExists(fileFor(id)) }
                writeIndex(Index(null, mutableListOf()))
            }.onFailure { log.warn("Could not delete the chat history: ${it.message}") }
        }
        notifyChanged()
    }

    private fun fileFor(id: String): Path = directory.resolve("$id.json")

    private fun readIndex(): Index {
        val parsed =
            runCatching { gson.fromJson(Files.readString(directory.resolve(INDEX_FILE)), Index::class.java) }
                .getOrNull()
        val chats = parsed?.chats ?: return rebuildIndex()
        if (parsed.version < INDEX_VERSION) return rebuildIndex(parsed.activeId)
        return Index(parsed.activeId, chats)
    }

    private fun rebuildIndex(activeId: String? = null): Index {
        val summaries =
            chatIdsOnDisk()
                .mapNotNull { id ->
                    load(id)?.let { chat ->
                        chat.toSummary()
                    }
                }.sortedByDescending { it.updatedAt }

        val retainedActiveId = activeId?.takeIf { candidate -> summaries.any { it.id == candidate } }
        val index = Index(retainedActiveId, summaries.toMutableList())
        if (summaries.isNotEmpty() || Files.exists(directory.resolve(INDEX_FILE))) runCatching { writeIndex(index) }
        return index
    }

    private fun chatIdsOnDisk(): List<String> =
        runCatching {
            Files.newDirectoryStream(directory, "*.json").use { stream ->
                stream.map { it.fileName.toString().removeSuffix(".json") }.filter { it != INDEX_ID }
            }
        }.getOrDefault(emptyList())

    private fun writeIndex(index: Index) {
        Files.createDirectories(directory)
        writeAtomically(directory.resolve(INDEX_FILE), gson.toJson(index))
    }

    private fun prune(index: Index) {
        while (index.chats.size > MAX_CHATS) {
            val oldest = index.chats.removeAt(index.chats.lastIndex)
            runCatching { Files.deleteIfExists(fileFor(oldest.id)) }
        }
    }

    private fun writeAtomically(
        target: Path,
        text: String,
    ) {
        val temp = target.resolveSibling("${target.fileName}.tmp")
        Files.writeString(temp, text)
        Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
    }

    companion object {
        private const val INDEX_ID = "index"
        private const val INDEX_FILE = "$INDEX_ID.json"
        private const val INDEX_VERSION = 3

        private const val MAX_CHATS = 50

        private const val UNTITLED = "New chat"
        internal const val MAX_TITLE_LENGTH = 60

        fun getInstance(project: Project): ChatHistoryService = project.getService(ChatHistoryService::class.java)

        fun newChatId(): String = UUID.randomUUID().toString()

        fun titleFor(transcript: List<StoredRow>): String {
            val opening = transcript.firstOrNull { it.kind == StoredRow.USER }?.text.orEmpty()
            val line =
                opening
                    .lineSequence()
                    .map {
                        it
                            .trim()
                            .trimStart('#', '>', '-', '*', ' ')
                            .replace('`', ' ')
                            .trim()
                    }.firstOrNull { it.isNotEmpty() }
                    ?: return UNTITLED
            return if (line.length > MAX_TITLE_LENGTH) line.take(MAX_TITLE_LENGTH - 1).trimEnd() + "…" else line
        }
    }
}
