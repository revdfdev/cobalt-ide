package dev.cobalt.debug

import org.jetbrains.annotations.Nls

/**
 * A debug adapter that Cobalt starts.
 *
 * [factoryId] is the stable ID of the run configuration factory. [adapterId] goes to the `initialize` request.
 */
enum class DebugAdapterKind(val factoryId: String, val adapterId: String, private val nameKey: String) {
  DELVE("CobaltDebugGo", "go", "adapter.delve"),
  LLDB("CobaltDebugLldb", "lldb-dap", "adapter.lldb"),
  GDB("CobaltDebugGdb", "gdb", "adapter.gdb"),
  JS_DEBUG("CobaltDebugNode", "pwa-node", "adapter.jsDebug");

  val displayName: @Nls String
    get() = CobaltDebugBundle.message(nameKey)
}

/** The DAP request that starts a session. */
enum class DebugRequest(private val nameKey: String) {
  LAUNCH("request.launch"),
  ATTACH("request.attach");

  val displayName: @Nls String
    get() = CobaltDebugBundle.message(nameKey)
}

/** The `mode` of a Delve launch. [dapValue] is the value that Delve reads. */
enum class GoMode(val dapValue: String, private val nameKey: String) {
  DEBUG("debug", "go.mode.debug"),
  TEST("test", "go.mode.test"),
  EXEC("exec", "go.mode.exec");

  val displayName: @Nls String
    get() = CobaltDebugBundle.message(nameKey)
}
