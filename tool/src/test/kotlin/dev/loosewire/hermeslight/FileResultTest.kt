package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.TranscriptMessage
import dev.loosewire.hermeslight.ui.FileResult
import dev.loosewire.hermeslight.ui.ThreadMessageKind
import dev.loosewire.hermeslight.ui.detectFileResult
import dev.loosewire.hermeslight.ui.formatFileSize
import dev.loosewire.hermeslight.ui.toolSummary
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FileResultTest {
    private val writeContent =
        """
        {"bytes_written":8213,"dirs_created":true,"verified":true,
        "resolved_path":"/home/gav/Projects/light/hermes-light/SOUL.md"}
        """.trimIndent()

    private val readContent =
        """
        {"name":"SOUL.md","path":"/home/gav/Projects/light/hermes-light/SOUL.md","size":9231,
        "mime_type":"text/markdown","data_url":"data:text/markdown;base64,U09VTA=="}
        """.trimIndent()

    @Test
    fun `write result exposes the resolved file and its formatted size`() {
        val file = assertNotNull(detectFileResult(writeContent))
        assertEquals("/home/gav/Projects/light/hermes-light/SOUL.md", file.path)
        assertEquals(8213L, file.size)
        assertEquals("SOUL.md", file.name)
        assertEquals("md", file.extension)
        assertEquals("8.0 KB", formatFileSize(file.size))
    }

    @Test
    fun `read result exposes the file path and size`() {
        val file = assertNotNull(detectFileResult(readContent))
        assertEquals("/home/gav/Projects/light/hermes-light/SOUL.md", file.path)
        assertEquals(9231L, file.size)
        assertEquals("SOUL.md", file.name)
        assertEquals("md", file.extension)
        assertEquals("9.0 KB", formatFileSize(file.size))
    }

    @Test
    fun `unrelated or malformed tool content is not a file result`() {
        val ignored =
            listOf(
                """{"ok":true}""",
                """{"name":"SOUL.md","size":9231}""",
                """{"path":"relative/SOUL.md","size":10}""",
                """{"path":"/home/gav/SOUL.md"}""",
                """{"resolved_path":"/home/gav/SOUL.md"}""",
                """{"path":"/home/gav/SOUL.md","size":-1}""",
                """{"path":"/home/gav/SOUL.md","size":1.5}""",
                """{"resolved_path":"","bytes_written":10}""",
                """{"resolved_path":"/home/gav/","bytes_written":10}""",
                """{"resolved_path":true,"bytes_written":10}""",
                """{"path":["/home/gav/SOUL.md"],"size":10}""",
                """[{"path":"/home/gav/SOUL.md","size":10}]""",
                """not json""",
                """{"path":"/home/gav/SOUL.md","size":10""",
                "",
                "null",
            )
        ignored.forEach { content ->
            assertNull(detectFileResult(content), content)
        }
    }

    @Test
    fun `file paths preserve significant whitespace`() {
        assertEquals(
            "/tmp/notes.md ",
            assertNotNull(detectFileResult("""{"path":"/tmp/notes.md ","size":4}""")).path,
        )
    }

    @Test
    fun `extension is lowercase and falls back when the name has none`() {
        val uppercase = assertNotNull(detectFileResult("""{"path":"/home/gav/README.MD","size":4}"""))
        assertEquals("README.MD", uppercase.name)
        assertEquals("md", uppercase.extension)

        val bare = assertNotNull(detectFileResult("""{"path":"/home/gav/LICENSE","size":4}"""))
        assertEquals("LICENSE", bare.name)
        assertEquals("file", bare.extension)

        val dotfile = assertNotNull(detectFileResult("""{"path":"/home/gav/.env","size":4}"""))
        assertEquals(".env", dotfile.name)
        assertEquals("file", dotfile.extension)

        val trailingDot = assertNotNull(detectFileResult("""{"path":"/home/gav/notes.","size":4}"""))
        assertEquals("notes.", trailingDot.name)
        assertEquals("file", trailingDot.extension)

        val empty = assertNotNull(detectFileResult("""{"path":"/home/gav/empty.txt","size":0}"""))
        assertEquals("empty.txt", empty.name)
        assertEquals("txt", empty.extension)
        assertEquals(0L, empty.size)
    }

    @Test
    fun `file size uses binary units at each boundary`() {
        assertEquals("0 B", formatFileSize(0))
        assertEquals("1 B", formatFileSize(1))
        assertEquals("1023 B", formatFileSize(1023))
        assertEquals("1.0 KB", formatFileSize(1024))
        assertEquals("1.5 KB", formatFileSize(1536))
        assertEquals("8.0 KB", formatFileSize(8213))
        assertEquals("1.0 MB", formatFileSize(1024L * 1024))
        assertEquals("10.0 MB", formatFileSize(10L * 1024 * 1024))
        assertEquals("1.0 GB", formatFileSize(1024L * 1024 * 1024))
        assertEquals("1.0 TB", formatFileSize(1024L * 1024 * 1024 * 1024))
    }

    @Test
    fun `thread mapping attaches file results to tool rows only`() {
        val messages =
            AppState(
                messages =
                    listOf(
                        toolMessage(1, writeContent),
                        toolMessage(2, readContent),
                    ),
            ).threadUi().messages
        assertEquals(ThreadMessageKind.Tool, messages[0].kind)
        assertEquals(FileResult("/home/gav/Projects/light/hermes-light/SOUL.md", 8213), messages[0].file)
        assertEquals("· write_file — ok", messages[0].toolSummary())
        assertEquals(writeContent, messages[0].body)
        assertEquals(FileResult("/home/gav/Projects/light/hermes-light/SOUL.md", 9231), messages[1].file)
    }

    @Test
    fun `thread mapping leaves unrelated tool content and non-tool rows untouched`() {
        val unrelated = """{"ok":true}"""
        val tool = AppState(messages = listOf(toolMessage(1, unrelated))).threadUi().messages.single()
        assertNull(tool.file)
        assertEquals(unrelated, tool.body)
        assertEquals("· write_file — ok", tool.toolSummary())

        val user =
            AppState(messages = listOf(toolMessage(2, writeContent, role = "user"))).threadUi().messages.single()
        assertNull(user.file)
        assertEquals(writeContent, user.body)
    }

    private fun toolMessage(
        rowId: Int,
        content: String,
        role: String = "tool",
    ): TranscriptMessage =
        TranscriptMessage(
            rowId = rowId,
            role = role,
            text = content,
            reasoning = null,
            type = if (role == "tool") "tool" else null,
            toolCallId = null,
            timestampEpochMs = null,
            displayKind = null,
            toolName = if (role == "tool") "write_file" else null,
            toolOutcome = if (role == "tool") "ok" else null,
        )
}
