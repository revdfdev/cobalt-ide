package dev.cobalt.debug

import com.intellij.openapi.application.EDT
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.junit5.TestApplication
import com.intellij.testFramework.junit5.fixture.projectFixture
import com.intellij.testFramework.junit5.fixture.tempPathFixture
import com.intellij.xdebugger.XDebugProcess
import com.intellij.xdebugger.XDebugProcessStarter
import com.intellij.xdebugger.XDebugSession
import com.intellij.xdebugger.XDebuggerManager
import com.intellij.xdebugger.XDebuggerUtil
import com.intellij.xdebugger.breakpoints.SuspendPolicy
import com.intellij.xdebugger.breakpoints.XBreakpointType
import com.intellij.xdebugger.breakpoints.XLineBreakpoint
import com.intellij.xdebugger.evaluation.EvaluationMode
import com.intellij.xdebugger.evaluation.XDebuggerEvaluator
import com.intellij.xdebugger.frame.XValue
import com.intellij.xdebugger.frame.XValueModifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.debug.DisconnectArguments
import org.eclipse.lsp4j.debug.EvaluateArguments
import org.eclipse.lsp4j.debug.NextArguments
import org.eclipse.lsp4j.debug.SetBreakpointsArguments
import org.eclipse.lsp4j.debug.SetVariableArguments
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

@TestApplication
internal class DapDebugProcessTest {
  private val projectFixture = projectFixture(openAfterCreation = true)
  private val folderFixture = tempPathFixture()

  private fun debug(
    request: DebugRequest = DebugRequest.LAUNCH,
    prepare: (VirtualFile) -> Unit = {},
    setUp: FakeDebugAdapter.() -> Unit = {},
    test: suspend (FakeDebugAdapter, XDebugSession, VirtualFile) -> Unit,
  ) = runBlocking {
    val path = Files.writeString(folderFixture.get().resolve("main.go"), "one\ntwo\nthree\nfour\n")
    val file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path)!!
    val manager = XDebuggerManager.getInstance(projectFixture.get())
    FakeDebugAdapter(file.path, stopLine = 3).use { adapter ->
      adapter.setUp()
      val spec = DapLaunchSpec(DebugAdapterKind.DELVE, emptyList(), DapTransport.Existing(adapter.endpoint), request, mapOf("program" to "main"), path.parent.toString())
      val session = withContext(Dispatchers.EDT) {
        prepare(file)
        manager.newSessionBuilder(object : XDebugProcessStarter() {
          override fun start(session: XDebugSession): XDebugProcess = DapDebugProcess(session) { spec }
        }).sessionName("test").showTab(true).startSession().session
      }
      try {
        test(adapter, session, file)
      }
      finally {
        withContext(Dispatchers.EDT) { session.stop() }
        waitUntil { session.isStopped }
        withContext(Dispatchers.EDT) { breakpoints().forEach(manager.breakpointManager::removeBreakpoint) }
      }
    }
  }

  private fun breakpointType() = XBreakpointType.EXTENSION_POINT_NAME.findExtensionOrFail(DapLineBreakpointType::class.java)

  private fun breakpoints() = XDebuggerManager.getInstance(projectFixture.get()).breakpointManager.getBreakpoints(breakpointType()).toList()

  private fun addBreakpoint(file: VirtualFile, line: Int): XLineBreakpoint<DapBreakpointProperties> =
    XDebuggerManager.getInstance(projectFixture.get()).breakpointManager.addLineBreakpoint(breakpointType(), file.url, line, DapBreakpointProperties())

  private suspend fun waitUntil(condition: () -> Boolean) = withTimeout(REQUEST_TIMEOUT_SECONDS.seconds) {
    while (!condition()) delay(20)
  }

  @Test
  fun `sends the breakpoints with their condition and log text`() = debug(prepare = { file ->
    addBreakpoint(file, 1).conditionExpression = XDebuggerUtil.getInstance().createExpression("sum > 2", null, null, EvaluationMode.EXPRESSION)
    addBreakpoint(file, 2).apply {
      suspendPolicy = SuspendPolicy.NONE
      logExpressionObject = XDebuggerUtil.getInstance().createExpression("sum", null, null, EvaluationMode.EXPRESSION)
    }
    addBreakpoint(file, 3).isEnabled = false
  }) { adapter, _, file ->
    val arguments = adapter.request<SetBreakpointsArguments>("setBreakpoints")
    assertThat(arguments.source.path).isEqualTo(file.toNioPath().toString())
    assertThat(arguments.breakpoints.sortedBy { it.line }.map { Triple(it.line, it.condition, it.logMessage) })
      .containsExactly(Triple(2, "sum > 2", null), Triple(3, null, "{sum}"))
    adapter.request<Any?>("configurationDone")
  }

  @Test
  fun `shows the stopped line, evaluates, changes a value and steps`() = debug { adapter, session, file ->
    waitUntil { session.isSuspended }
    assertThat(session.currentPosition!!.file).isEqualTo(file)
    assertThat(session.currentPosition!!.line).isEqualTo(2)

    val process = session.debugProcess as DapDebugProcess
    val evaluated = CompletableFuture<XValue>()
    process.evaluate("1 + 2", 70, object : XDebuggerEvaluator.XEvaluationCallback {
      override fun evaluated(result: XValue) {
        evaluated.complete(result)
      }

      override fun errorOccurred(errorMessage: String) {
        evaluated.completeExceptionally(IllegalStateException(errorMessage))
      }
    })
    evaluated.get(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    assertThat(adapter.request<EvaluateArguments>("evaluate").frameId).isEqualTo(70)

    val modified = CompletableFuture<Unit>()
    process.setVariable(5, "sum", "9", object : XValueModifier.XModificationCallback {
      override fun valueModified() {
        modified.complete(Unit)
      }

      override fun errorOccurred(errorMessage: String) {
        modified.completeExceptionally(IllegalStateException(errorMessage))
      }
    })
    modified.get(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    val change = adapter.request<SetVariableArguments>("setVariable")
    assertThat(listOf(change.variablesReference, change.name, change.value)).containsExactly(5, "sum", "9")

    withContext(Dispatchers.EDT) { session.stepOver(false) }
    assertThat(adapter.request<NextArguments>("next").threadId).isEqualTo(7)
  }

  @Test
  fun `a stop ends a launched program`() = debug { adapter, session, _ ->
    waitUntil { session.isSuspended }
    withContext(Dispatchers.EDT) { session.stop() }
    assertThat(adapter.request<DisconnectArguments>("disconnect").terminateDebuggee).isTrue()
  }

  @Test
  fun `a stop does not end an attached program`() = debug(DebugRequest.ATTACH) { adapter, session, _ ->
    waitUntil { session.isSuspended }
    withContext(Dispatchers.EDT) { session.stop() }
    assertThat(adapter.request<DisconnectArguments>("disconnect").terminateDebuggee).isFalse()
  }

  @Test
  fun `a stop of a child session ends the program and its parent session`() = debug { adapter, session, _ ->
    waitUntil { session.isSuspended }
    adapter.startChildSession("worker")
    val manager = XDebuggerManager.getInstance(projectFixture.get())
    waitUntil { manager.debugSessions.any { it.sessionName == "worker" && it.isSuspended } }
    val child = manager.debugSessions.single { it.sessionName == "worker" }
    withContext(Dispatchers.EDT) { child.stop() }
    waitUntil { child.isStopped && session.isStopped }
  }

  @Test
  fun `the session ends when the debugger refuses the program`() = debug(setUp = { launchError = "no such program" }) { _, session, _ ->
    waitUntil { session.isStopped }
  }

  @Test
  fun `the session ends when the debugger closes the connection`() = debug { adapter, session, _ ->
    waitUntil { session.isSuspended }
    adapter.disconnectClient()
    waitUntil { session.isStopped }
  }
}
