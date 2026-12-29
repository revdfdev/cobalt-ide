package dev.cobalt.web.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import dev.cobalt.web.WebBundle
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

abstract class NewWebFileAction(
  private val defaultName: String,
  private val extension: String,
  private val template: (String) -> String,
) : AnAction() {
  override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

  override fun update(e: AnActionEvent) {
    e.presentation.isEnabledAndVisible = e.project != null
  }

  override fun actionPerformed(e: AnActionEvent) {
    val project = e.project ?: return
    val target = e.getData(CommonDataKeys.VIRTUAL_FILE)
    val dirPath = when {
      target != null && target.isDirectory -> target.path
      target?.parent != null -> target.parent.path
      else -> project.basePath
    } ?: return

    val rawName = Messages.showInputDialog(
      project,
      WebBundle.message("web.newfile.prompt", extension),
      WebBundle.message("web.newfile.title"),
      Messages.getQuestionIcon(),
      defaultName,
      null,
    )?.trim().orEmpty()
    if (rawName.isEmpty()) return

    val fileName = if (rawName.endsWith(".$extension", ignoreCase = true)) rawName else "$rawName.$extension"
    val baseName = fileName.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9._-]"), "").ifBlank { "Component" }
    val outPath = Path.of(dirPath, fileName)
    if (Files.exists(outPath)) {
      Messages.showErrorDialog(project, WebBundle.message("web.newfile.exists", fileName), WebBundle.message("web.newfile.title"))
      return
    }

    WriteAction.run<RuntimeException> {
      Files.createDirectories(outPath.parent)
      Files.writeString(outPath, template(baseName), StandardCharsets.UTF_8)
      LocalFileSystem.getInstance().refreshAndFindFileByNioFile(outPath)?.let { vf ->
        FileEditorManager.getInstance(project).openFile(vf, true)
      }
    }
  }
}

class NewTypeScriptFileAction : NewWebFileAction("index", "ts", { name -> "export function $name(): void {\n  \n}\n" })

class NewReactComponentAction : NewWebFileAction(
  "Component",
  "tsx",
  { name ->
    """
    export function $name() {
      return (
        <div>
          <h1>$name</h1>
        </div>
      );
    }
    """.trimIndent() + "\n"
  },
)

class NewVueComponentAction : NewWebFileAction(
  "Component",
  "vue",
  { name ->
    """
    <script setup lang="ts">
    const title = '$name';
    </script>

    <template>
      <div>
        <h1>{{ title }}</h1>
      </div>
    </template>

    <style scoped>
    </style>
    """.trimIndent() + "\n"
  },
)

class NewSvelteComponentAction : NewWebFileAction(
  "Component",
  "svelte",
  { name ->
    """
    <script lang="ts">
      let title = '$name';
    </script>

    <div>
      <h1>{title}</h1>
    </div>

    <style>
    </style>
    """.trimIndent() + "\n"
  },
)

class NewNextPageAction : NewWebFileAction(
  "page",
  "tsx",
  { name ->
    val stem = name.substringBefore('.')
    val clean = stem.replace(Regex("[^A-Za-z0-9]"), "").ifBlank { "Home" }
    val fn = clean.replaceFirstChar { it.uppercaseChar() }.let { if (it.endsWith("Page")) it else "${it}Page" }
    """
    export default function $fn() {
      return (
        <main>
          <h1>$fn</h1>
        </main>
      );
    }
    """.trimIndent() + "\n"
  },
)

class NewNestControllerAction : NewWebFileAction(
  "app.controller",
  "ts",
  { name ->
    val resource = name.substringBefore('.').replace(Regex("[^A-Za-z0-9_-]"), "").ifBlank { "app" }
    val cls = resource.split('-', '_').filter(String::isNotEmpty)
      .joinToString("") { part -> part.replaceFirstChar { it.uppercaseChar() } }
      .ifBlank { "App" }
    val route = resource.lowercase()
    """
    import { Controller, Get } from '@nestjs/common';

    @Controller('$route')
    export class ${cls}Controller {
      @Get()
      findAll() {
        return [];
      }
    }
    """.trimIndent() + "\n"
  },
)

class NewCssFileAction : NewWebFileAction("styles", "css", { _ -> "/* Cobalt stylesheet */\n" })
