package com.necrosed.noesis.ai

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.necrosed.noesis.data.model.CompositionSection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/** Where a compose request currently is — surfaced to the UI as progress. */
enum class ComposeStage { QUEUED, LOADING_MODEL, GENERATING }

/**
 * Owns the on-device model.
 *
 *  - The Engine is created ONCE and reused. Loading a ~2.5 GB model is by far the most
 *    expensive step; before, it happened on every compose.
 *  - A mutex guarantees only one inference runs at a time (parallel loads would exhaust RAM).
 *  - The engine is released after [IDLE_RELEASE_MS] of inactivity and on memory pressure.
 *  - If the GPU backend fails once, we stop retrying it for this process.
 *  - Callers can cancel: the caller returns immediately and the result is discarded.
 *    (A native generation already in progress finishes in the background — it can't be interrupted.)
 */
class GemmaCompositionEngine(context: Context) {
    private val appContext = context.applicationContext
    val modelManager = OnDeviceModelManager(appContext)

    private val lock = Mutex()
    private var engine: Engine? = null
    private var gpuFailed = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var idleJob: Job? = null

    val isLoaded: Boolean get() = engine != null


    suspend fun compose(
        rawThought: String,
        role: AiRole = AiRole.SYNTHESIS,
        promptSuffix: String = "",
        onStage: (ComposeStage) -> Unit = {}
    ): CompositionResult {
        check(modelManager.isInstalled()) { "The on-device model is not installed." }

        val work = scope.async(Dispatchers.IO) {
            lock.withLock {
                idleJob?.cancel()
                try {
                    val e = engine ?: run {
                        onStage(ComposeStage.LOADING_MODEL)
                        createEngine().also { engine = it }
                    }
                    onStage(ComposeStage.GENERATING)
                    runConversation(e, rawThought, role, promptSuffix)
                } catch (t: Throwable) {
                    closeQuietly() // a failed engine may be in a bad state; start clean next time
                    throw t
                } finally {
                    scheduleIdleRelease()
                }
            }
        }
        return try {
            work.await()
        } catch (ce: CancellationException) {
            work.cancel() // stops waiting for the lock if we never started
            throw ce
        }
    }

    suspend fun executeRole(rawThought: String, role: AiRole): Result<String> = try {
        Result.success(compose(rawThought, role = role).rawJson)
    } catch (e: CancellationException) { throw e
    } catch (e: Exception) { Result.failure(e) }

    /** Free the model now (waits for any running inference). */
    suspend fun release() = lock.withLock { closeQuietly() }

    /** Non-blocking: frees the model only if nothing is running. For onTrimMemory. */
    fun releaseIfIdle() {
        if (lock.tryLock()) try { closeQuietly() } finally { lock.unlock() }
    }

    private fun scheduleIdleRelease() {
        idleJob?.cancel()
        val minutes = AiSettings.idleMinutes(appContext)
        if (minutes <= 0) return                       // keep loaded until the system asks for memory
        idleJob = scope.launch { delay(minutes * 60_000L); release() }
    }

    private fun closeQuietly() {
        try { engine?.close() } catch (_: Throwable) {}
        engine = null
    }

    private fun createEngine(): Engine {
        fun build(backend: Backend): Engine {
            val e = Engine(EngineConfig(
                modelPath = modelManager.modelFile().absolutePath,
                backend = backend,
                cacheDir = appContext.cacheDir.absolutePath
            ))
            try { e.initialize() } catch (t: Throwable) { try { e.close() } catch (_: Throwable) {}; throw t }
            return e
        }
        if (!gpuFailed && !AiSettings.cpuOnly(appContext)) {
            try { return build(Backend.GPU()) } catch (_: Throwable) {
                // GPU availability is device-dependent. Fall back to CPU without
                // sending the thought anywhere — and don't pay for a failed GPU init again.
                gpuFailed = true
            }
        }
        return build(Backend.CPU())
    }

    private fun runConversation(
        engine: Engine,
        rawThought: String,
        role: AiRole,
        promptSuffix: String
    ): CompositionResult {
        val systemInstruction = "You are NOESIS COMPOSE, an advanced cognitive archivist and intellectual assistant. Output strictly valid JSON matching the requested schema."
        val conversationConfig = ConversationConfig(
            systemInstruction = Contents.of(systemInstruction),
            samplerConfig = SamplerConfig(topK = 32, topP = 0.9, temperature = 0.35)
        )
        engine.createConversation(conversationConfig).use { conversation ->
            val prompt = RolePromptFactory.buildPrompt(role, rawThought, promptSuffix)
            val response = conversation.sendMessage(prompt)
            val text = response.contents.contents
                .filterIsInstance<Content.Text>()
                .joinToString("") { it.text }
            return parse(text.ifBlank { response.toString() }, role)
        }
    }

    private fun parse(text: String, role: AiRole): CompositionResult {
        val cleaned = JsonSanitizer.cleanAndExtractJson(text)
        return try {
            val obj = JSONObject(cleaned)
            val sectionsJson = obj.optJSONArray("sections") ?: JSONArray()
            val sections = buildList<CompositionSection> {
                for (i in 0 until sectionsJson.length()) {
                    val s = sectionsJson.getJSONObject(i)
                    val fragmentsJson = s.optJSONArray("sourceFragments") ?: JSONArray()
                    val fragments = buildList<String> { for (j in 0 until fragmentsJson.length()) add(fragmentsJson.optString(j)) }
                    
                    var sectionContent = s.optString("content").trim()
                    
                    // Sanitize nested raw JSON if model encoded it into content string
                    if (sectionContent.startsWith("{") && sectionContent.endsWith("}") && sectionContent.contains("\"title\"")) {
                        try {
                            val innerObj = JSONObject(sectionContent)
                            sectionContent = innerObj.optString("content", innerObj.optString("text", sectionContent))
                        } catch (_: Exception) {}
                    }

                    val sectionTitle = s.optString("title").trim()
                        .takeIf { it.isNotBlank() } ?: "KEY POINT ${i + 1}"

                    add(CompositionSection(
                        type = s.optString("type", "OBSERVATION"),
                        title = sectionTitle,
                        content = sectionContent,
                        interpretation = s.optString("interpretation").trim().takeIf { it.isNotBlank() && it != "null" },
                        epistemicStatus = s.optString("epistemicStatus").takeIf { it.isNotBlank() && it != "null" },
                        sourceFragments = fragments
                    ))
                }
            }.filter { it.content.isNotBlank() }

            val questionsJson = obj.optJSONArray("openQuestions") ?: JSONArray()
            val questions = buildList { for (i in 0 until questionsJson.length()) add(questionsJson.optString(i).trim()) }
                .filter { it.isNotBlank() && it != "null" }

            val parsedTitle = obj.optString("title").trim()
                .takeIf { it.isNotBlank() && it != "null" && it != "UNTITLED THOUGHT" }
                ?: "${role.displayName.uppercase()} ANALYSIS"

            CompositionResult(
                title = parsedTitle,
                subtitle = obj.optString("subtitle").takeIf { it.isNotBlank() && it != "null" },
                sections = if (sections.isNotEmpty()) sections else listOf(
                    CompositionSection(
                        type = "OBSERVATION",
                        title = role.displayName.uppercase(),
                        content = text.replace(Regex("```json|```"), "").trim()
                    )
                ),
                keyInsight = obj.optString("keyInsight").takeIf { it.isNotBlank() && it != "null" },
                openQuestions = questions,
                rawJson = cleaned
            )
        } catch (_: Exception) {
            // Robust fallback if JSON parsing fails completely
            val fallbackProse = text.replace(Regex("```json|```"), "").trim()
            CompositionResult(
                title = "${role.displayName.uppercase()} THOUGHT",
                subtitle = null,
                sections = listOf(
                    CompositionSection(
                        type = "OBSERVATION",
                        title = role.displayName.uppercase(),
                        content = if (fallbackProse.isNotBlank()) fallbackProse else "No response generated."
                    )
                ),
                keyInsight = null,
                openQuestions = emptyList(),
                rawJson = "{}"
            )
        }
    }
}

object JsonSanitizer {
    fun cleanAndExtractJson(rawOutput: String): String {
        var cleaned = rawOutput.trim()

        // Strip markdown backticks
        cleaned = cleaned
            .replace(Regex("^```json\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^```\\s*"), "")
            .replace(Regex("\\s*```$"), "")
            .trim()

        // Extract substring between first '{' and last '}'
        val firstBrace = cleaned.indexOf('{')
        val lastBrace = cleaned.lastIndexOf('}')

        return if (firstBrace != -1 && lastBrace != -1 && lastBrace > firstBrace) {
            cleaned.substring(firstBrace, lastBrace + 1)
        } else {
            cleaned
        }
    }
}
