package com.example.service

import android.os.Build
import com.example.model.GenerationProgress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DiagnosticLogBuffer {

    private const val MAX_ENTRIES = 120
    private val lock = Any()
    private val entries = ArrayDeque<String>(MAX_ENTRIES)

    private val SECRET_PATTERNS = listOf(
        Regex("""\bsk_[A-Za-z0-9_\-]{10,}\b"""),
        Regex("""(?i)(xi-api-key\s*[:=]\s*)([^\s,;]+)"""),
        Regex("""(?i)(bearer\s+)([^\s,;]+)"""),
        Regex("""(?i)((?:api[_-]?key|token|secret)\s*[:=]\s*)([^\s,;]+)""")
    )

    fun record(
        step: String,
        message: String,
        sceneNumber: Int? = null,
        isError: Boolean = false
    ) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val sceneTag = sceneNumber?.takeIf { it > 0 }?.let { " [Scene $it]" }.orEmpty()
        val level = if (isError) "ERR" else "INF"
        val cleanMsg = redactSecrets(message.replace('\n', ' ').trim())
        val line = "[$ts][$level][$step]$sceneTag $cleanMsg"
        synchronized(lock) {
            if (entries.size >= MAX_ENTRIES) {
                entries.removeFirst()
            }
            entries.addLast(line)
        }
    }

    fun snapshotEntries(knownSecrets: Collection<String> = emptyList()): List<String> {
        synchronized(lock) {
            return entries.map { redactSecrets(it, knownSecrets) }
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
        }
    }

    fun redactSecrets(
        text: String,
        knownSecrets: Collection<String> = emptyList()
    ): String {
        if (text.isEmpty()) return text
        var masked = text
        for (secret in knownSecrets) {
            val clean = secret.trim()
            if (clean.length >= 6 && masked.contains(clean)) {
                masked = masked.replace(clean, "[REDACTED_KEY]")
            }
        }
        masked = SECRET_PATTERNS[0].replace(masked, "[REDACTED_KEY]")
        for (idx in 1 until SECRET_PATTERNS.size) {
            masked = SECRET_PATTERNS[idx].replace(masked) { m ->
                "${m.groupValues[1]}[REDACTED_KEY]"
            }
        }
        return masked
    }

    fun buildDiagnosticReport(
        progress: GenerationProgress,
        providerName: String,
        knownSecrets: Collection<String> = emptyList(),
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        model: String = Build.MODEL.orEmpty(),
        androidRelease: String = Build.VERSION.RELEASE.orEmpty(),
        sdkInt: Int = Build.VERSION.SDK_INT
    ): String {
        val safeDevice = "$manufacturer $model".trim().ifBlank { "Unknown Android Device" }
        val safeError = progress.errorMessage?.let { redactSecrets(it, knownSecrets) }.orEmpty()
        val safeStatus = redactSecrets(progress.statusMessage, knownSecrets)
        val safeProvider = redactSecrets(providerName, knownSecrets)
        val recent = snapshotEntries(knownSecrets)

        return buildString {
            appendLine("=== TWIS Diagnostic Report ===")
            appendLine("Device: $safeDevice")
            appendLine("Android: $androidRelease (API $sdkInt)")
            appendLine("Provider: $safeProvider")
            appendLine("Step: ${progress.step.label} (${progress.step.name})")
            if (progress.currentSceneIndex > 0 || progress.sceneCount > 0) {
                appendLine("Scene: ${progress.currentSceneIndex}/${progress.sceneCount}")
            }
            if (progress.providerInfo.isNotBlank()) {
                appendLine("Pipeline Info: ${redactSecrets(progress.providerInfo, knownSecrets)}")
            }
            appendLine("Status: $safeStatus")
            if (safeError.isNotBlank()) {
                appendLine("Error: $safeError")
            }
            if (progress.warnings.isNotEmpty()) {
                appendLine("Warnings:")
                progress.warnings.forEach { w ->
                    appendLine("  - ${redactSecrets(w, knownSecrets)}")
                }
            }
            appendLine("--- Recent Events (${recent.size}) ---")
            if (recent.isEmpty()) {
                appendLine("(no events recorded yet)")
            } else {
                recent.forEach { appendLine(it) }
            }
        }.trim()
    }
}
