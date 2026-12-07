package com.novavm.app.engine

import java.io.IOException
import kotlinx.serialization.json.jsonPrimitive

/**
 * One line of the QMP/HMP console: the command the user asked for and the
 * rendered reply.
 *
 * [timestampMs] is epoch millis so the UI can format it with the user's
 * locale. [isError] is true for rejected/empty commands and for QMP `error`
 * payloads — never for the offline-console diagnostic, which is a normal reply.
 */
data class QmpConsoleEntry(
    val timestampMs: Long,
    val command: String,
    val response: String,
    val isError: Boolean
) {

    /** Echo line suitable for a monospace console pane. */
    fun echoLine(): String = if (command.isEmpty()) "(empty command)" else "(qemu) $command"
}

/**
 * Bridge between the VM detail console UI and [QmpClient].
 *
 * Two modes share one entry point:
 *  - **live**: the VM is running under QEMU and a QMP listener answers on
 *    `127.0.0.1:qmpPort`; the command goes out as `human-monitor-command`.
 *  - **offline**: no QEMU process is listening yet. Instead of failing, the
 *    controller returns a diagnostic that names the exact JSON that *would* be
 *    sent plus a clearly-labelled synthetic reply, so the terminal is usable
 *    (and testable) before the first boot.
 */
object QmpTerminalController {

    /** Marks every offline reply so a synthetic payload is never mistaken for real. */
    const val OFFLINE_MARKER: String = "[Console Mode]"

    /** Shown when the user submits an empty line. */
    const val EMPTY_COMMAND_HINT: String =
        "Command is empty: please enter an HMP command (e.g. info status / info block / info network), " +
            "or tap a quick command button above. Nothing was sent to QMP."

    /** One-tap HMP commands, ordered for the console chip row. */
    val quickCommands: List<Pair<String, String>> = listOf(
        "Status" to "info status",
        "KVM Status" to "info kvm",
        "Block Devices" to "info block",
        "Network Info" to "info network",
        "System Reset" to "system_reset",
        "Power Down" to "system_powerdown"
    )

    /**
     * Synthetic replies for the offline console. Deliberately generic and
     * labelled in the output — a stale or invented guest state would be worse
     * than an obvious placeholder.
     */
    private val syntheticReplies: Map<String, String> = mapOf(
        "info status" to "VM status: paused",
        "info kvm" to "kvm support: enabled",
        "info block" to "drive0 (#block0): qcow2 (disk.qcow2)",
        "info network" to "net0: type=user"
    )

    /**
     * Runs [rawCommand] as an HMP command.
     *
     * Empty/blank input is rejected without touching the socket. When
     * [isVmRunningWithQemu] is true the command is sent for real; if the socket
     * is unreachable or the command is rejected the reply still explains what
     * happened on `127.0.0.1:[qmpPort]`.
     */
    fun executeCommand(
        qmpPort: Int,
        rawCommand: String,
        isVmRunningWithQemu: Boolean
    ): QmpConsoleEntry {
        val command = rawCommand.trim()
        val now = System.currentTimeMillis()

        if (command.isEmpty()) {
            return QmpConsoleEntry(
                timestampMs = now,
                command = "",
                response = EMPTY_COMMAND_HINT,
                isError = true
            )
        }

        if (!isVmRunningWithQemu) {
            return QmpConsoleEntry(
                timestampMs = now,
                command = command,
                response = offlineResponse(qmpPort, command, null),
                isError = false
            )
        }

        return runCatching { executeLive(qmpPort, command) }.getOrElse { error ->
            QmpConsoleEntry(
                timestampMs = now,
                command = command,
                response = offlineResponse(qmpPort, command, error),
                isError = true
            )
        }
    }

    /** Sends the command over a real QMP socket and formats the HMP text. */
    private fun executeLive(qmpPort: Int, command: String): QmpConsoleEntry =
        QmpClient(port = qmpPort).use { client ->
            // connect() performs the greeting + qmp_capabilities handshake and
            // throws QmpException when either step fails.
            client.connect()
            val response = client.humanMonitorCommand(command)
            val now = System.currentTimeMillis()

            if (response.isError) {
                val detail = response.errorMessage ?: response.raw
                return@use QmpConsoleEntry(
                    timestampMs = now,
                    command = command,
                    response = "QMP error: $detail",
                    isError = true
                )
            }

            QmpConsoleEntry(
                timestampMs = now,
                command = command,
                response = humanMonitorText(response),
                isError = false
            )
        }

    /**
     * `human-monitor-command` returns the HMP output as a JSON string, so the
     * primitive's content already has the CR/LF escapes decoded.
     */
    private fun humanMonitorText(response: QmpResponse): String {
        val element = response.returnValue
            ?: return "(Command executed; QEMU returned no output)"
        val text = runCatching { element.jsonPrimitive.content }.getOrNull()
            ?: element.toString()
        return text.trim().ifEmpty { "(Command executed; no output)" }
    }

    /**
     * Builds the offline diagnostic: what would be sent, where, why it was not,
     * and a synthetic body for the four informational queries.
     */
    private fun offlineResponse(qmpPort: Int, command: String, error: Throwable?): String =
        buildString {
            appendLine("$OFFLINE_MARKER No running QEMU process detected; switched to offline console.")
            appendLine("Target channel: 127.0.0.1:$qmpPort (QMP over TCP)")
            appendLine("Pending command: ${QmpCommands.humanMonitor(command)}")
            if (error != null) {
                appendLine("Connection/execution failed: ${describeFailure(error)}")
            }
            appendLine("Note: Once this VM is started, this terminal will automatically switch to the live QMP channel and return actual QEMU output.")

            val synthetic = syntheticReplies[command]
            if (synthetic != null) {
                appendLine()
                appendLine("-- Synthetic output (offline example, not live QEMU data) --")
                appendLine(synthetic)
            }
        }

    private fun describeFailure(error: Throwable): String = when (error) {
        is QmpException -> error.message ?: error.javaClass.simpleName
        is IOException -> error.message ?: "Network I/O error"
        else -> error.message ?: error.javaClass.simpleName
    }
}
