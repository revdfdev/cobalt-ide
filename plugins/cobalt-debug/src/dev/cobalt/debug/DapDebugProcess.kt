package dev.cobalt.debug

import com.intellij.diagnostic.rethrowControlFlowException
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.execution.ui.ExecutionConsole
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.ui.MessageType
import com.intellij.openapi.util.io.FileUtil
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.xdebugger.XDebugProcess
import com.intellij.xdebugger.XDebugProcessStarter
import com.intellij.xdebugger.XDebugSession
import com.intellij.xdebugger.XDebuggerManager
import com.intellij.xdebugger.XDebuggerUtil
import com.intellij.xdebugger.XSourcePosition
import com.intellij.xdebugger.breakpoints.SuspendPolicy
import com.intellij.xdebugger.breakpoints.XBreakpoint
import com.intellij.xdebugger.breakpoints.XBreakpointHandler
import com.intellij.xdebugger.breakpoints.XLineBreakpoint
import com.intellij.xdebugger.evaluation.XDebuggerEditorsProvider
import com.intellij.xdebugger.evaluation.XDebuggerEvaluator
import com.intellij.xdebugger.frame.XCompositeNode
import com.intellij.xdebugger.frame.XSuspendContext
import com.intellij.xdebugger.frame.XValueChildrenList
import com.intellij.xdebugger.frame.XValueModifier
import org.eclipse.lsp4j.debug.BreakpointEventArguments
import org.eclipse.lsp4j.debug.Capabilities
import org.eclipse.lsp4j.debug.CompletionsArguments
import org.eclipse.lsp4j.debug.ConfigurationDoneArguments
import org.eclipse.lsp4j.debug.ContinueArguments
import org.eclipse.lsp4j.debug.ContinuedEventArguments
import org.eclipse.lsp4j.debug.DisconnectArguments
import org.eclipse.lsp4j.debug.EvaluateArguments
import org.eclipse.lsp4j.debug.EvaluateResponse
import org.eclipse.lsp4j.debug.ExceptionInfoArguments
import org.eclipse.lsp4j.debug.ExitedEventArguments
import org.eclipse.lsp4j.debug.FunctionBreakpoint
import org.eclipse.lsp4j.debug.InitializeRequestArguments
import org.eclipse.lsp4j.debug.NextArguments
import org.eclipse.lsp4j.debug.OutputEventArguments
import org.eclipse.lsp4j.debug.PauseArguments
import org.eclipse.lsp4j.debug.ScopesArguments
import org.eclipse.lsp4j.debug.SetBreakpointsArguments
import org.eclipse.lsp4j.debug.SetBreakpointsResponse
import org.eclipse.lsp4j.debug.SetExceptionBreakpointsArguments
import org.eclipse.lsp4j.debug.SetFunctionBreakpointsArguments
import org.eclipse.lsp4j.debug.SetVariableArguments
import org.eclipse.lsp4j.debug.Source
import org.eclipse.lsp4j.debug.SourceBreakpoint
import org.eclipse.lsp4j.debug.StackTraceArguments
import org.eclipse.lsp4j.debug.StartDebuggingRequestArguments
import org.eclipse.lsp4j.debug.StartDebuggingRequestArgumentsType
import org.eclipse.lsp4j.debug.StepInArguments
import org.eclipse.lsp4j.debug.StepOutArguments
import org.eclipse.lsp4j.debug.StoppedEventArguments
import org.eclipse.lsp4j.debug.TerminatedEventArguments
import org.eclipse.lsp4j.debug.VariablesArguments
import org.eclipse.lsp4j.debug.VariablesArgumentsFilter
import org.eclipse.lsp4j.debug.services.IDebugProtocolClient
import org.eclipse.lsp4j.debug.services.IDebugProtocolServer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.eclipse.lsp4j.debug.Thread as DapThread

private val LOG = logger<DapDebugProcess>()

private const val INITIALIZE_TIMEOUT_SECONDS = 30L
private const val DISCONNECT_TIMEOUT_SECONDS = 5L
private const val FRAME_PAGE = 100
private const val VARIABLE_PAGE = XCompositeNode.MAX_CHILDREN_TO_SHOW

private typealias DapLineBreakpoint = XLineBreakpoint<DapBreakpointProperties>
private typealias DapFunctionBreakpoint = XBreakpoint<DapFunctionBreakpointProperties>

/**
 * One debug session over the Debug Adapter Protocol.
 *
 * The session starts the adapter on a pooled thread, sends `initialize` and then the launch or attach request.
 * When the adapter sends `initialized`, the session sends the breakpoints and `configurationDone`.
 * A child session of js-debug has a [parent].
 * The adapter calls [Client] on the reader thread of lsp4j, so no event handler blocks.
 */
internal class DapDebugProcess(
  session: XDebugSession,
  private val parent: DapDebugProcess? = null,
  private val specProvider: () -> DapLaunchSpec,
) : XDebugProcess(session) {
  private val handler = DapProcessHandler(onTerminate = { endSession(detach = false) }, onDetach = { endSession(detach = true) })
  private val client = Client()
  private val breakpointHandler = LineBreakpointHandler()
  private val exceptionHandler = ExceptionBreakpointHandler()
  private val functionHandler = FunctionBreakpointHandler()

  private val lock = Any()
  private val breakpointsByPath = LinkedHashMap<String, MutableList<DapLineBreakpoint>>()
  private var runToCursor: Pair<String, Int>? = null
  private val breakpointsById = ConcurrentHashMap<Int, DapLineBreakpoint>()
  private val functionBreakpoints = LinkedHashSet<DapFunctionBreakpoint>()

  private val configured = AtomicBoolean()
  private val requestSent = CompletableFuture<Unit>()
  private val finished = AtomicBoolean()

  @Volatile
  private var connection: DapConnection? = null

  @Volatile
  private var spec: DapLaunchSpec? = null

  @Volatile
  private var lastThreadId: Int? = null

  @Volatile
  private var exitCode: Int? = null

  @Volatile
  var capabilities: Capabilities = Capabilities()
    private set

  private val server: IDebugProtocolServer?
    get() = connection?.server

  override fun getEditorsProvider(): XDebuggerEditorsProvider = DapEditorsProvider

  override fun getBreakpointHandlers(): Array<XBreakpointHandler<*>> = arrayOf(breakpointHandler, exceptionHandler, functionHandler)

  override fun doGetProcessHandler(): ProcessHandler = handler

  override fun createConsole(): ExecutionConsole = DapConsole(session.project, this, handler)

  override fun sessionInitialized() {
    AppExecutorUtil.getAppExecutorService().execute { startAdapter() }
  }

  private fun startAdapter() {
    try {
      val spec = specProvider()
      this.spec = spec
      val connection = DapConnection.start(spec, client, handler::print)
      this.connection = connection
      connection.whenClosed { finish(detached = false) }
      capabilities = connection.server.initialize(initializeArguments(spec)).get(INITIALIZE_TIMEOUT_SECONDS, TimeUnit.SECONDS) ?: Capabilities()
      addExceptionBreakpoints(spec.kind)
      val request = when (spec.request) {
        DebugRequest.LAUNCH -> connection.server.launch(spec.arguments)
        DebugRequest.ATTACH -> connection.server.attach(spec.arguments)
      }
      requestSent.complete(Unit)
      request.whenComplete { _, error ->
        if (error != null) {
          fail(error)
        }
      }
    }
    catch (e: Throwable) {
      rethrowControlFlowException(e)
      fail(e)
    }
  }

  private fun initializeArguments(spec: DapLaunchSpec): InitializeRequestArguments = InitializeRequestArguments().apply {
    clientID = "cobalt"
    clientName = "Cobalt"
    adapterID = spec.kind.adapterId
    locale = "en"
    linesStartAt1 = true
    columnsStartAt1 = true
    pathFormat = "path"
    supportsVariableType = true
    supportsRunInTerminalRequest = false
    supportsVariablePaging = true
    supportsStartDebuggingRequest = spec.kind == DebugAdapterKind.JS_DEBUG
  }

  private fun configure() {
    val server = server ?: return
    configured.set(true)
    val paths = synchronized(lock) { breakpointsByPath.keys.toList() }
    for (path in paths) {
      sendBreakpoints(server, path)
    }
    sendExceptionFilters(server)
    sendFunctionBreakpoints(server)
    if (capabilities.supportsConfigurationDoneRequest == true) {
      server.configurationDone(ConfigurationDoneArguments()).reportFailure()
    }
  }

  // region Breakpoints

  private inner class LineBreakpointHandler : XBreakpointHandler<DapLineBreakpoint>(DapLineBreakpointType::class.java) {
    override fun registerBreakpoint(breakpoint: DapLineBreakpoint) {
      updateBreakpoint(breakpoint, register = true)
    }

    override fun unregisterBreakpoint(breakpoint: DapLineBreakpoint, temporary: Boolean) {
      updateBreakpoint(breakpoint, register = false)
    }
  }

  private fun updateBreakpoint(breakpoint: DapLineBreakpoint, register: Boolean) {
    val path = breakpoint.sourcePosition?.file?.path ?: return
    synchronized(lock) {
      val breakpoints = breakpointsByPath.getOrPut(path) { mutableListOf() }
      breakpoints.remove(breakpoint)
      if (register) {
        breakpoints.add(breakpoint)
      }
    }
    val server = server
    if (server != null && configured.get()) {
      sendBreakpoints(server, path)
    }
  }

  /** Sends all breakpoints of the file [path]. DAP replaces the breakpoints of a file as a whole. */
  private fun sendBreakpoints(server: IDebugProtocolServer, path: String): CompletableFuture<SetBreakpointsResponse> {
    val (breakpoints, cursorLine) = synchronized(lock) {
      breakpointsByPath[path].orEmpty().filter { it.isEnabled } to runToCursor?.takeIf { it.first == path }?.second
    }
    val sent = mutableListOf<DapLineBreakpoint>()
    val sourceBreakpoints = mutableListOf<SourceBreakpoint>()
    for (breakpoint in breakpoints) {
      val unsupported = unsupportedReason(breakpoint)
      if (unsupported != null) {
        session.setBreakpointInvalid(breakpoint, unsupported)
      }
      else {
        sent.add(breakpoint)
        sourceBreakpoints.add(toSourceBreakpoint(breakpoint, path))
      }
    }
    if (cursorLine != null && sourceBreakpoints.none { it.line == cursorLine }) {
      sourceBreakpoints.add(SourceBreakpoint().apply { line = cursorLine })
    }
    val arguments = SetBreakpointsArguments().apply {
      source = Source().apply {
        this.path = FileUtil.toSystemDependentName(path)
        name = path.substringAfterLast('/')
      }
      this.breakpoints = sourceBreakpoints.toTypedArray()
    }
    return server.setBreakpoints(arguments).whenComplete { response, error ->
      if (error != null) {
        val message = errorMessage(error)
        sent.forEach { session.setBreakpointInvalid(it, message) }
        return@whenComplete
      }
      val results = response?.breakpoints.orEmpty()
      sent.forEachIndexed { index, breakpoint ->
        val result = results.getOrNull(index)
        result?.id?.let { breakpointsById[it] = breakpoint }
        when {
          result == null || result.isVerified -> session.setBreakpointVerified(breakpoint)
          result.message != null -> session.setBreakpointInvalid(breakpoint, result.message)
        }
      }
    }
  }

  /** The reason why the adapter cannot take [breakpoint], or null when it can. */
  private fun unsupportedReason(breakpoint: DapLineBreakpoint): String? = when {
    breakpoint.suspendPolicy == SuspendPolicy.NONE && capabilities.supportsLogPoints != true ->
      CobaltDebugBundle.message("breakpoint.logpoint.unsupported")
    hitConditionOf(breakpoint) != null && capabilities.supportsHitConditionalBreakpoints != true ->
      CobaltDebugBundle.message("breakpoint.hit.count.unsupported")
    else -> null
  }

  private fun hitConditionOf(breakpoint: DapLineBreakpoint): String? = breakpoint.properties?.hitCondition?.takeIf { it.isNotBlank() }

  private fun toSourceBreakpoint(breakpoint: DapLineBreakpoint, path: String): SourceBreakpoint {
    val sourceBreakpoint = SourceBreakpoint().apply { line = breakpoint.line + 1 }
    val condition = breakpoint.conditionExpression?.expression?.takeIf { it.isNotBlank() }
    if (condition != null && capabilities.supportsConditionalBreakpoints == true) {
      sourceBreakpoint.condition = condition
    }
    sourceBreakpoint.hitCondition = hitConditionOf(breakpoint)
    when (breakpoint.suspendPolicy) {
      SuspendPolicy.NONE -> {
        val expression = breakpoint.logExpressionObject?.expression?.takeIf { it.isNotBlank() }
        sourceBreakpoint.logMessage = if (expression != null) "{$expression}"
        else CobaltDebugBundle.message("breakpoint.log.hit", path.substringAfterLast('/'), breakpoint.line + 1)
      }
      SuspendPolicy.ALL, SuspendPolicy.THREAD -> Unit
    }
    return sourceBreakpoint
  }

  private inner class ExceptionBreakpointHandler : XBreakpointHandler<XBreakpoint<DapExceptionBreakpointProperties>>(DapExceptionBreakpointType::class.java) {
    override fun registerBreakpoint(breakpoint: XBreakpoint<DapExceptionBreakpointProperties>) = exceptionBreakpointChanged()

    override fun unregisterBreakpoint(breakpoint: XBreakpoint<DapExceptionBreakpointProperties>, temporary: Boolean) = exceptionBreakpointChanged()
  }

  /**
   * Sends the filters in a later EDT task. [addExceptionBreakpoints] adds a breakpoint enabled and can then disable it.
   * The later task reads the final state, so a filter that is off by default never reaches the adapter.
   */
  private fun exceptionBreakpointChanged() {
    ApplicationManager.getApplication().invokeLater({
      val server = server
      if (server != null && configured.get() && !finished.get()) {
        sendExceptionFilters(server)
      }
    }, session.project.disposed)
  }

  /**
   * Adds one exception breakpoint for each filter of the adapter that has none yet, enabled as the adapter's default.
   * The Breakpoints section and the Breakpoints dialog show them with a check box.
   */
  private fun addExceptionBreakpoints(kind: DebugAdapterKind) {
    val filters = capabilities.exceptionBreakpointFilters.orEmpty()
    if (filters.isEmpty()) return
    val project = session.project
    ApplicationManager.getApplication().invokeLater({
      val type = XDebuggerUtil.getInstance().findBreakpointType(DapExceptionBreakpointType::class.java)
      val manager = XDebuggerManager.getInstance(project).breakpointManager
      val existing = manager.getBreakpoints(type).filter { it.properties.adapter == kind.name }
      for (filter in filters) {
        val label = filter.label ?: filter.filter
        val breakpoint = existing.firstOrNull { it.properties.filter == filter.filter }
        if (breakpoint != null) {
          breakpoint.properties.label = label
          continue
        }
        val properties = DapExceptionBreakpointProperties().apply {
          adapter = kind.name
          this.filter = filter.filter
          this.label = label
        }
        manager.addBreakpoint(type, properties).isEnabled = filter.default_ == true
      }
    }, project.disposed)
  }

  /** Sends the filters whose breakpoint is enabled. A filter with no breakpoint yet uses the default of the adapter. */
  private fun sendExceptionFilters(server: IDebugProtocolServer) {
    val filters = capabilities.exceptionBreakpointFilters ?: return
    val adapter = spec?.kind?.name ?: return
    val breakpoints = XDebuggerManager.getInstance(session.project).breakpointManager
      .getBreakpoints(DapExceptionBreakpointType::class.java)
      .filter { it.properties.adapter == adapter }
    val enabled = filters.filter { filter ->
      breakpoints.firstOrNull { it.properties.filter == filter.filter }?.isEnabled ?: (filter.default_ == true)
    }.map { it.filter }
    server.setExceptionBreakpoints(SetExceptionBreakpointsArguments().apply { this.filters = enabled.toTypedArray() }).reportFailure()
  }

  private inner class FunctionBreakpointHandler : XBreakpointHandler<DapFunctionBreakpoint>(DapFunctionBreakpointType::class.java) {
    override fun registerBreakpoint(breakpoint: DapFunctionBreakpoint) = updateFunctionBreakpoint(breakpoint, register = true)

    override fun unregisterBreakpoint(breakpoint: DapFunctionBreakpoint, temporary: Boolean) = updateFunctionBreakpoint(breakpoint, register = false)
  }

  private fun updateFunctionBreakpoint(breakpoint: DapFunctionBreakpoint, register: Boolean) {
    synchronized(lock) {
      functionBreakpoints.remove(breakpoint)
      if (register) {
        functionBreakpoints.add(breakpoint)
      }
    }
    val server = server
    if (server != null && configured.get()) {
      sendFunctionBreakpoints(server)
    }
  }

  /** Sends all function breakpoints. DAP replaces them as a whole. */
  private fun sendFunctionBreakpoints(server: IDebugProtocolServer) {
    val breakpoints = synchronized(lock) { functionBreakpoints.filter { it.isEnabled } }
    if (capabilities.supportsFunctionBreakpoints != true) {
      if (breakpoints.isNotEmpty()) {
        session.reportMessage(CobaltDebugBundle.message("breakpoint.function.unsupported"), MessageType.WARNING)
      }
      return
    }
    val arguments = SetFunctionBreakpointsArguments().apply {
      this.breakpoints = breakpoints.map { breakpoint ->
        FunctionBreakpoint().apply {
          name = breakpoint.properties.function
          val condition = breakpoint.conditionExpression?.expression?.takeIf { it.isNotBlank() }
          if (condition != null && capabilities.supportsConditionalBreakpoints == true) {
            this.condition = condition
          }
        }
      }.toTypedArray()
    }
    server.setFunctionBreakpoints(arguments).whenComplete { response, error ->
      if (error != null) {
        session.reportError(errorMessage(error))
        return@whenComplete
      }
      response?.breakpoints.orEmpty().forEachIndexed { index, result ->
        val breakpoint = breakpoints.getOrNull(index) ?: return@forEachIndexed
        if (!result.isVerified) {
          val reason = result.message ?: CobaltDebugBundle.message("breakpoint.function.not.found")
          session.reportMessage(CobaltDebugBundle.message("breakpoint.function.failed", breakpoint.properties.function, reason), MessageType.WARNING)
        }
      }
    }
  }

  private fun clearRunToCursor(server: IDebugProtocolServer) {
    val path = synchronized(lock) {
      val target = runToCursor ?: return
      runToCursor = null
      target.first
    }
    sendBreakpoints(server, path)
  }

  // endregion

  // region Execution control

  private fun activeThread(context: XSuspendContext?): Int? = (context as? DapSuspendContext)?.activeThreadId ?: lastThreadId

  override fun startStepOver(context: XSuspendContext?) {
    val thread = activeThread(context) ?: return
    server?.next(NextArguments().apply { threadId = thread }).reportFailure()
  }

  override fun startStepInto(context: XSuspendContext?) {
    val thread = activeThread(context) ?: return
    server?.stepIn(StepInArguments().apply { threadId = thread }).reportFailure()
  }

  override fun startStepOut(context: XSuspendContext?) {
    val thread = activeThread(context) ?: return
    server?.stepOut(StepOutArguments().apply { threadId = thread }).reportFailure()
  }

  override fun resume(context: XSuspendContext?) {
    val thread = activeThread(context) ?: return
    server?.continue_(ContinueArguments().apply { threadId = thread }).reportFailure()
  }

  override fun startPausing() {
    val server = server ?: return
    server.threads().thenCompose { response ->
      val thread = lastThreadId ?: response?.threads?.firstOrNull()?.id ?: 0
      server.pause(PauseArguments().apply { threadId = thread })
    }.reportFailure()
  }

  override fun runToPosition(position: XSourcePosition, context: XSuspendContext?) {
    val server = server ?: return
    val path = position.file.path
    synchronized(lock) {
      runToCursor = path to position.line + 1
    }
    sendBreakpoints(server, path).whenComplete { _, _ -> resume(context) }
  }

  override fun stop() {
    endSession(detach = false)
  }

  /**
   * Sends `disconnect` and ends the session. A launched program stops; an attached process keeps running.
   * js-debug stops the program only when its parent session ends, so a child session ends the parent too.
   */
  private fun endSession(detach: Boolean) {
    parent?.endSession(detach)
    val connection = connection
    if (connection == null || finished.get()) {
      finish(detach)
      return
    }
    val terminateDebuggee = !detach && spec?.request == DebugRequest.LAUNCH
    connection.server.disconnect(DisconnectArguments().apply { this.terminateDebuggee = terminateDebuggee })
      .orTimeout(DISCONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
      .whenComplete { _, _ -> finish(detach) }
  }

  private fun finish(detached: Boolean) {
    if (!finished.compareAndSet(false, true)) {
      return
    }
    val connection = connection
    if (connection != null) {
      AppExecutorUtil.getAppExecutorService().execute { connection.close() }
    }
    if (detached) {
      handler.detached()
    }
    else {
      handler.terminated(exitCode ?: 0)
    }
  }

  private fun fail(error: Throwable) {
    val message = errorMessage(error)
    LOG.info("Debug session failed: $message")
    handler.print(CobaltDebugBundle.message("session.error", message) + "\n", ProcessOutputTypes.STDERR)
    session.reportError(message)
    finish(detached = false)
  }

  // endregion

  // region Frames and values

  /**
   * Loads frames from [startFrame]. An adapter without `supportsDelayedStackTraceLoading` gets one request for all frames,
   * because it can ignore `startFrame` and send the top frames again.
   */
  fun loadFrames(threadId: Int, startFrame: Int = 0): CompletableFuture<DapFramePage> {
    val server = server ?: return notConnected()
    val paged = capabilities.supportsDelayedStackTraceLoading == true
    if (!paged && startFrame > 0) {
      return CompletableFuture.completedFuture(DapFramePage(emptyList(), true))
    }
    val arguments = StackTraceArguments().apply {
      this.threadId = threadId
      this.startFrame = startFrame
      levels = if (paged) FRAME_PAGE else 0
    }
    return server.stackTrace(arguments).thenApply { response ->
      val frames = response?.stackFrames.orEmpty().map { DapStackFrame(this, it) }
      val total = response?.totalFrames
      val complete = !paged || frames.size < FRAME_PAGE || (total != null && startFrame + frames.size >= total)
      DapFramePage(frames, complete)
    }
  }

  /** Loads the first scope of [frame] as its variables, and each other scope as a group. The first scope has the inline values. */
  fun loadScopes(frame: DapStackFrame, node: XCompositeNode) {
    val server = server ?: return node.setErrorMessage(CobaltDebugBundle.message("session.not.connected"))
    server.scopes(ScopesArguments().apply { this.frameId = frame.frameId })
      .thenCompose { response ->
        val scopes = response?.scopes.orEmpty().toList()
        val first = scopes.firstOrNull() ?: return@thenCompose CompletableFuture.completedFuture(XValueChildrenList())
        loadValues(VariablesArguments().apply { variablesReference = first.variablesReference }, frame).thenApply { children ->
          for (scope in scopes.drop(1)) {
            children.addBottomGroup(DapScopeGroup(this, scope))
          }
          children
        }
      }
      .whenComplete { children, error ->
        if (error != null) node.setErrorMessage(errorMessage(error)) else node.addChildren(children, true)
      }
  }

  /**
   * Loads the children of [variablesReference]. With more than [VARIABLE_PAGE] indexed children, it loads the named
   * children first and then the indexed ones in pages. The user opens the next page from the "..." node.
   */
  fun loadChildren(variablesReference: Int, indexedVariables: Int?, node: XCompositeNode) {
    val indexed = indexedVariables ?: 0
    if (indexed <= VARIABLE_PAGE) {
      loadValues(VariablesArguments().apply { this.variablesReference = variablesReference }).whenComplete { children, error ->
        if (error != null) node.setErrorMessage(errorMessage(error)) else node.addChildren(children, true)
      }
      return
    }
    val named = VariablesArguments().apply {
      this.variablesReference = variablesReference
      filter = VariablesArgumentsFilter.NAMED
    }
    loadValues(named).whenComplete { children, error ->
      if (error != null) {
        node.setErrorMessage(errorMessage(error))
        return@whenComplete
      }
      node.addChildren(children, false)
      loadIndexedPage(variablesReference, indexed, 0, node)
    }
  }

  private fun loadIndexedPage(variablesReference: Int, total: Int, start: Int, node: XCompositeNode) {
    if (node.isObsolete) return
    val count = minOf(VARIABLE_PAGE, total - start)
    val arguments = VariablesArguments().apply {
      this.variablesReference = variablesReference
      filter = VariablesArgumentsFilter.INDEXED
      this.start = start
      this.count = count
    }
    loadValues(arguments).whenComplete { children, error ->
      if (error != null) {
        node.setErrorMessage(errorMessage(error))
        return@whenComplete
      }
      val end = start + count
      if (end >= total) {
        node.addChildren(children, true)
      }
      else {
        node.addChildren(children, false)
        node.tooManyChildren(total - end) { loadIndexedPage(variablesReference, total, end, node) }
      }
    }
  }

  private fun loadValues(arguments: VariablesArguments, frame: DapStackFrame? = null): CompletableFuture<XValueChildrenList> {
    val server = server ?: return notConnected()
    val container = arguments.variablesReference
    return server.variables(arguments).thenApply { response ->
      val children = XValueChildrenList()
      for (variable in response?.variables.orEmpty()) {
        children.add(DapValue(
          this, variable.name.orEmpty(), variable.value.orEmpty(), variable.type,
          variable.variablesReference, variable.indexedVariables, variable.evaluateName, container, frame,
        ))
      }
      children
    }
  }

  fun evaluate(expression: String, frameId: Int?, callback: XDebuggerEvaluator.XEvaluationCallback) {
    val server = server ?: return callback.errorOccurred(CobaltDebugBundle.message("session.not.connected"))
    val arguments = EvaluateArguments().apply {
      this.expression = expression
      this.frameId = frameId
      context = "watch"
    }
    server.evaluate(arguments).whenComplete { response, error ->
      when {
        error != null -> callback.errorOccurred(errorMessage(error))
        response == null -> callback.errorOccurred(CobaltDebugBundle.message("evaluate.no.result"))
        else -> callback.evaluated(DapValue(
          this, expression, response.result.orEmpty(), response.type, response.variablesReference, response.indexedVariables, expression, null,
        ))
      }
    }
  }

  /** Evaluates an expression of the debug console in the current frame, with the `repl` context of VS Code. */
  fun evaluateInConsole(expression: String): CompletableFuture<EvaluateResponse> {
    val server = server ?: return notConnected()
    val arguments = EvaluateArguments().apply {
      this.expression = expression
      frameId = currentFrameId()
      context = "repl"
    }
    return server.evaluate(arguments)
  }

  /** The completions of the adapter for [text] at the 0-based [offset]. An adapter without completions gives none. */
  fun completions(text: String, offset: Int): CompletableFuture<List<String>> {
    val server = server
    if (server == null || capabilities.supportsCompletionsRequest != true) {
      return CompletableFuture.completedFuture(emptyList())
    }
    val arguments = CompletionsArguments().apply {
      this.text = text
      column = offset + 1
      frameId = currentFrameId()
    }
    return server.completions(arguments).thenApply { response ->
      response?.targets.orEmpty().mapNotNull { it.text ?: it.label }.distinct()
    }
  }

  private fun currentFrameId(): Int? = (session.currentStackFrame as? DapStackFrame)?.frameId

  fun setVariable(containerReference: Int, name: String, value: String, callback: XValueModifier.XModificationCallback) {
    val server = server ?: return callback.errorOccurred(CobaltDebugBundle.message("session.not.connected"))
    val arguments = SetVariableArguments().apply {
      variablesReference = containerReference
      this.name = name
      this.value = value
    }
    server.setVariable(arguments).whenComplete { _, error ->
      if (error != null) callback.errorOccurred(errorMessage(error)) else callback.valueModified()
    }
  }

  // endregion

  // region Events

  private fun onStopped(arguments: StoppedEventArguments?) {
    val server = server ?: return
    clearRunToCursor(server)
    val requestedThread = arguments?.threadId
    server.threads()
      .thenCompose<DapSuspendContext?> { response ->
        val threads = response?.threads.orEmpty().toList()
        val activeThread = threads.firstOrNull { it.id == requestedThread } ?: threads.firstOrNull()
                           ?: return@thenCompose CompletableFuture.completedFuture(null)
        loadFrames(activeThread.id).thenApply<DapSuspendContext?> { page ->
          val active = DapExecutionStack(this, activeThread.id, threadName(activeThread), page)
          val stacks = threads.map { if (it.id == activeThread.id) active else DapExecutionStack(this, it.id, threadName(it), null) }
          DapSuspendContext(active, stacks)
        }
      }
      .whenComplete { context, error ->
        when {
          error != null -> session.reportError(errorMessage(error))
          context != null -> {
            lastThreadId = context.activeThreadId
            session.positionReached(context)
            if (arguments?.reason == "exception") {
              reportException(server, context.activeThreadId, arguments)
            }
          }
        }
      }
  }

  /** Shows the type and message of the exception that stopped the thread, from `exceptionInfo` when the adapter has it. */
  private fun reportException(server: IDebugProtocolServer, threadId: Int, arguments: StoppedEventArguments) {
    val fallback = arguments.text ?: arguments.description
    if (capabilities.supportsExceptionInfoRequest != true) {
      fallback?.let(::showException)
      return
    }
    server.exceptionInfo(ExceptionInfoArguments().apply { this.threadId = threadId }).whenComplete { info, error ->
      val text = if (error != null || info == null) fallback
      else listOfNotNull(info.exceptionId?.takeIf { it.isNotBlank() }, (info.description ?: info.details?.message)?.takeIf { it.isNotBlank() })
        .joinToString(": ").ifEmpty { fallback }
      text?.let(::showException)
    }
  }

  private fun showException(text: String) {
    handler.print(CobaltDebugBundle.message("session.exception", text) + "\n", ProcessOutputTypes.STDERR)
    session.reportMessage(CobaltDebugBundle.message("session.exception", text), MessageType.WARNING)
  }

  private fun onOutput(arguments: OutputEventArguments?) {
    val text = arguments?.output ?: return
    val type = when (arguments.category) {
      "stdout" -> ProcessOutputTypes.STDOUT
      "stderr" -> ProcessOutputTypes.STDERR
      "telemetry" -> return
      else -> ProcessOutputTypes.SYSTEM
    }
    handler.print(text, type)
  }

  private fun onBreakpointEvent(arguments: BreakpointEventArguments?) {
    val result = arguments?.breakpoint ?: return
    val breakpoint = result.id?.let { breakpointsById[it] } ?: return
    if (result.isVerified) {
      session.setBreakpointVerified(breakpoint)
    }
    else {
      result.message?.let { session.setBreakpointInvalid(breakpoint, it) }
    }
  }

  /** Opens a child session in a new tab. js-debug asks for one for each Node.js process and worker. */
  private fun startChildSession(arguments: StartDebuggingRequestArguments?): CompletableFuture<Void> {
    val parent = spec
    val endpoint = connection?.endpoint
    if (arguments == null || parent == null || endpoint == null) {
      return CompletableFuture.failedFuture(UnsupportedOperationException("startDebugging"))
    }
    val request = when (arguments.request) {
      StartDebuggingRequestArgumentsType.ATTACH -> DebugRequest.ATTACH
      StartDebuggingRequestArgumentsType.LAUNCH, null -> DebugRequest.LAUNCH
    }
    val configuration: Map<String, Any?> = LinkedHashMap(arguments.configuration.orEmpty())
    val childSpec = parent.child(endpoint, request, configuration)
    val name = jsonString(configuration["name"]) ?: session.sessionName
    val project = session.project
    ApplicationManager.getApplication().invokeLater {
      try {
        val starter = object : XDebugProcessStarter() {
          override fun start(session: XDebugSession): XDebugProcess = DapDebugProcess(session, this@DapDebugProcess) { childSpec }
        }
        XDebuggerManager.getInstance(project).newSessionBuilder(starter).sessionName(name).showTab(true).startSession()
      }
      catch (e: Throwable) {
        rethrowControlFlowException(e)
        LOG.warn(e)
      }
    }
    return CompletableFuture.completedFuture(null)
  }

  internal inner class Client : IDebugProtocolClient {
    override fun initialized() {
      requestSent.thenRunAsync({ configure() }, AppExecutorUtil.getAppExecutorService())
    }

    override fun stopped(args: StoppedEventArguments?) {
      onStopped(args)
    }

    /** `allThreadsContinued` false means that only [ContinuedEventArguments.threadId] runs. The others stay stopped. */
    override fun continued(args: ContinuedEventArguments?) {
      if (!session.isSuspended) return
      val activeThread = (session.suspendContext as? DapSuspendContext)?.activeThreadId
      if (args == null || args.allThreadsContinued != false || args.threadId == activeThread) {
        session.sessionResumed()
      }
    }

    override fun exited(args: ExitedEventArguments?) {
      exitCode = args?.exitCode
    }

    override fun terminated(args: TerminatedEventArguments?) {
      finish(detached = false)
    }

    override fun output(args: OutputEventArguments?) {
      onOutput(args)
    }

    override fun breakpoint(args: BreakpointEventArguments?) {
      onBreakpointEvent(args)
    }

    override fun startDebugging(args: StartDebuggingRequestArguments?): CompletableFuture<Void> = startChildSession(args)
  }

  // endregion

  private fun threadName(thread: DapThread): String = thread.name ?: CobaltDebugBundle.message("thread.name", thread.id.toString())

  private fun <T> notConnected(): CompletableFuture<T> =
    CompletableFuture.failedFuture(IllegalStateException(CobaltDebugBundle.message("session.not.connected")))

  private fun <T> CompletableFuture<T>?.reportFailure() {
    this?.whenComplete { _, error ->
      if (error != null) {
        session.reportError(errorMessage(error))
      }
    }
  }
}

/** The message of the deepest cause, without the wrappers of [CompletableFuture]. */
internal fun errorMessage(error: Throwable): String {
  var cause = error
  while ((cause is CompletionException || cause is java.util.concurrent.ExecutionException) && cause.cause != null) {
    cause = cause.cause!!
  }
  return cause.message ?: cause.javaClass.simpleName
}

/**
 * Reads a string value of a `startDebugging` configuration.
 * lsp4j can give the value as a Java string or as a Gson element, and the element prints as quoted JSON text.
 */
internal fun jsonString(value: Any?): String? {
  if (value == null) return null
  if (value is String) return value
  val text = value.toString()
  if (text.length < 2 || text.first() != '"' || text.last() != '"') return null
  val end = text.length - 1
  val result = StringBuilder(end)
  var index = 1
  while (index < end) {
    val char = text[index]
    if (char != '\\') {
      result.append(char)
      index++
      continue
    }
    if (index + 1 >= end) return null
    when (val escaped = text[index + 1]) {
      '"', '\\', '/' -> result.append(escaped)
      'b' -> result.append('\b')
      'f' -> result.append('\u000C')
      'n' -> result.append('\n')
      'r' -> result.append('\r')
      't' -> result.append('\t')
      'u' -> {
        if (index + 6 > end) return null
        val code = text.substring(index + 2, index + 6).toIntOrNull(16) ?: return null
        result.append(code.toChar())
        index += 4
      }
      else -> return null
    }
    index += 2
  }
  return result.toString()
}
