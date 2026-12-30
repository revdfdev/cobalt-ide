package dev.cobalt.debug

import com.intellij.execution.configurations.RunProfile
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RunnerSettings
import com.intellij.execution.executors.DefaultDebugExecutor
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.GenericProgramRunner
import com.intellij.execution.ui.RunContentDescriptor
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.xdebugger.XDebugProcess
import com.intellij.xdebugger.XDebugProcessStarter
import com.intellij.xdebugger.XDebugSession
import com.intellij.xdebugger.XDebuggerManager

/** Starts a [DapDebugProcess] for the Debug executor. The adapter starts later on a pooled thread. */
internal class CobaltDebugRunner : GenericProgramRunner<RunnerSettings>() {
  override fun getRunnerId(): String = "CobaltDapDebugRunner"

  override fun canRun(executorId: String, profile: RunProfile): Boolean =
    executorId == DefaultDebugExecutor.EXECUTOR_ID && profile is CobaltDebugConfiguration

  override fun doExecute(state: RunProfileState, environment: ExecutionEnvironment): RunContentDescriptor? {
    FileDocumentManager.getInstance().saveAllDocuments()
    val configuration = environment.runProfile as CobaltDebugConfiguration
    val project = environment.project
    val options = configuration.getOptions()
    val sessionName = configuration.name
    val starter = object : XDebugProcessStarter() {
      override fun start(session: XDebugSession): XDebugProcess =
        DapDebugProcess(session) { DapLaunchSpecs.create(project, options, sessionName) }
    }
    return XDebuggerManager.getInstance(project).newSessionBuilder(starter).environment(environment).startSession().runContentDescriptor
  }
}
