package dev.cobalt.vscode

import com.intellij.testFramework.junit5.TestApplication
import com.intellij.testFramework.junit5.fixture.projectFixture
import dev.cobalt.vscode.host.StoppedExtensions
import dev.cobalt.vscode.store.InstalledVsCodeExtension
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Path

@TestApplication
internal class StoppedExtensionsTest {
  private val projectFixture = projectFixture()

  private fun extension(id: String, main: String = "main.js") =
    InstalledVsCodeExtension(id, id, "1.0.0", main, Path.of(id), "", "cobalt", null)

  @Test
  fun `a stopped extension does not start with the project until the user starts it`() {
    val stopped = StoppedExtensions.getInstance(projectFixture.get())
    val sample = extension("cobalt.sample")
    assertThat(stopped.startsWithProject(sample)).isTrue()

    stopped.setStopped(sample.id, true)
    stopped.setStopped(sample.id, true)
    assertThat(stopped.startsWithProject(sample)).isFalse()
    assertThat(stopped.startsWithProject(extension("cobalt.other"))).isTrue()

    stopped.setStopped(sample.id, false)
    assertThat(stopped.startsWithProject(sample)).isTrue()
  }

  @Test
  fun `an extension without code does not start with the project`() {
    assertThat(StoppedExtensions.getInstance(projectFixture.get()).startsWithProject(extension("cobalt.theme", main = ""))).isFalse()
  }
}
