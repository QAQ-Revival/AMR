package org.qaqrevival.amr.library

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import org.qaqrevival.amr.work.LockedArchive
import java.io.File
import kotlin.coroutines.coroutineContext

/** Files from one picker entry. Loose bundles keep their original folders and sidecars. */
internal data class Staged(
    val sourceName: String, val title: String, val root: File, val batch: String,
    val fileCount: Int = 1, val archiveKeys: List<ArchiveKey> = emptyList(), val looseFiles: List<File> = emptyList(),
)

/** A password belongs to a specific file, not a display name. A retry only opens pending files. */
internal class ArchiveBatch(
    private val dir: File,
    private val log: org.qaqrevival.amr.core.OperationLog? = null,
    private val isBundle: (File) -> Boolean,
) {
    private data class Job(val unit: Staged, val label: String, val depth: Int, val archive: Boolean)
    private val waiting = linkedMapOf<Int, Job>()
    private var nextId = 0
    val skipped = mutableListOf<String>()

    suspend fun run(
        sources: List<Staged>,
        answers: Map<Int, String>?,
        progress: (String, Int, Int, Boolean) -> Unit,
        failed: (String, ExtractResult.Failed) -> Unit,
        analyze: suspend (Staged, Int, Int) -> Unit,
    ): List<LockedArchive> {
        val context = coroutineContext
        val queue = ArrayDeque<Pair<Job, String?>>()
        val prompts = mutableListOf<LockedArchive>()
        val notes = mutableMapOf<File, MutableList<File>>()
        val pickedNotes = sources.map { it.root }.filter { it.isFile && ArchiveHints.note(it.name) }
        // Split a picked folder or an expanded archive into independent archives
        // and one optional loose group. Keep extraction directories outside the
        // source tree, so a failed or retried extraction cannot leak partial files.
        suspend fun discover(unit: Staged, label: String, depth: Int): Int {
            if (depth >= 2) return 1
            var loose = 0
            var archives = false
            for (child in unit.root.walkTopDown()) {
                coroutineContext.ensureActive()
                if (!child.isFile) continue
                if (ArchiveHints.note(child.name)) notes.getOrPut(child.parentFile!!) { mutableListOf() }.add(child)
                if (ArchiveExtractor.typeOf(child) != null) {
                    val path = child.relativeTo(unit.root).invariantSeparatorsPath
                    queue.add(Job(unit.copy(root = child), "$label / $path", depth + 1, true) to null)
                    archives = true
                } else if (child.extension.equals("ab", true) || isBundle(child) || LoosePng.isColor(child)) loose++
            }
            return if (archives) loose else loose.coerceAtLeast(1)
        }

        if (answers == null) {
            for (unit in sources) {
                if (unit.root in pickedNotes && sources.size > pickedNotes.size) continue
                if (unit.root.isDirectory) {
                    val count = discover(unit, unit.sourceName, 0)
                    if (count > 0) queue.add(Job(unit.copy(fileCount = count), unit.sourceName, 0, false) to null)
                } else {
                    queue.add(Job(unit, unit.sourceName, 0, ArchiveExtractor.typeOf(unit.root) != null) to null)
                }
            }
        } else {
            for ((id, job) in waiting) {
                val password = answers[id]
                if (password.isNullOrEmpty()) {
                    skipped += job.label
                    log?.archive("Skipped", job.label)
                } else queue.add(job to password)
            }
            waiting.clear()
        }
        var total = queue.sumOf { it.first.unit.fileCount }
        var done = 0
        while (queue.isNotEmpty()) {
            coroutineContext.ensureActive()
            val (job, password) = queue.removeFirst()
            progress(job.label, done, total, job.archive)
            try {
                if (!job.archive) {
                    analyze(job.unit, done, total)
                } else {
                    val id = nextId++
                    val out = File(dir, "x/$id")
                    val source = job.unit.root
                    val supplied = if (password != null) sequenceOf(password)
                        else ArchiveHints.supplied(source, notes[source.parentFile].orEmpty() + pickedNotes)
                    when (val result = ArchiveExtractor.extract(source, out, supplied) { context.ensureActive() }) {
                        is ExtractResult.Ok -> {
                            val keys = if (result.password != null) {
                                log?.archive(if (password == null) "Hint" else "Manual", job.label, result.password)
                                job.unit.archiveKeys + ArchiveKey(job.label, result.password)
                            } else job.unit.archiveKeys
                            val expanded = job.unit.copy(root = out, archiveKeys = keys)
                            val previous = queue.size
                            val loose = discover(expanded, job.label, job.depth)
                            total += queue.size - previous
                            if (loose > 0) analyze(expanded, done, total)
                        }
                        is ExtractResult.NeedsPassword -> {
                            waiting[id] = job
                            log?.archive(if (result.wrong) "Wrong" else "Locked", job.label)
                            prompts += LockedArchive(id, job.label, password != null && result.wrong)
                        }
                        is ExtractResult.Failed -> failed(job.label, result)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed(job.label, ExtractResult.Failed(ExtractFailure.OTHER, e.message ?: e.javaClass.simpleName))
            }
            done += job.unit.fileCount
            progress(job.label, done, total, job.archive)
        }
        return prompts
    }
}
