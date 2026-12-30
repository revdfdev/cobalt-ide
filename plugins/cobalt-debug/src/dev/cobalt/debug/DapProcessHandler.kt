package dev.cobalt.debug

import com.intellij.execution.process.ProcessHandler
import com.intellij.openapi.util.Key
import java.io.OutputStream

/**
 * The process of a debug session in the IDE. It stands for the debuggee, which the adapter starts.
 *
 * A stop or a detach in the IDE calls [onTerminate] or [onDetach]. The session then reports the end with [terminated] or [detached].
 */
internal class DapProcessHandler(
  private val onTerminate: () -> Unit,
  private val onDetach: () -> Unit,
) : ProcessHandler() {
  override fun destroyProcessImpl() {
    onTerminate()
  }

  override fun detachProcessImpl() {
    onDetach()
  }

  override fun detachIsDefault(): Boolean = false

  override fun getProcessInput(): OutputStream? = null

  fun print(text: String, type: Key<*>) {
    notifyTextAvailable(text, type)
  }

  fun terminated(exitCode: Int) {
    if (!isProcessTerminated) {
      notifyProcessTerminated(exitCode)
    }
  }

  fun detached() {
    if (!isProcessTerminated) {
      notifyProcessDetached()
    }
  }
}
