package app.scriptmanager.domain.script

data class ScriptTemplate(val name: String, val description: String, val content: String)

/**
 * Starter scripts. Variable values arrive as VAR_<name> environment variables and are always quoted,
 * so values with spaces or special characters are never re-interpreted by the shell.
 */
object ScriptTemplates {
    val all: List<ScriptTemplate> = listOf(
        ScriptTemplate(
            "Hello world",
            "Smallest working script.",
            """
            #!/bin/sh
            echo "Hello from Script Manager"
            echo "Working directory: $(pwd)"
            """.trimIndent() + "\n"
        ),
        ScriptTemplate(
            "FFmpeg video converter",
            "Needs variables INPUT (file_picker), OUTPUT (text), CRF (number).",
            """
            ffmpeg -y -i {{INPUT}} -c:v libx264 -crf {{CRF}} {{OUTPUT}}
            """.trimIndent() + "\n"
        ),
        ScriptTemplate(
            "Python script",
            "Needs variable NAME (text).",
            """
            python3 - <<'PY'
            import os
            print('Hello', os.environ.get('VAR_NAME', ''))
            PY
            """.trimIndent() + "\n"
        ),
        ScriptTemplate(
            "Node.js build",
            "Needs variable PROJECT (folder_picker) and Node.js in Termux.",
            """
            cd {{PROJECT}} || exit 1
            npm install && npm run build
            """.trimIndent() + "\n"
        ),
        ScriptTemplate(
            "Read profile variables",
            "Prints every VAR_ variable of the profile.",
            """
            #!/bin/sh
            # Each variable defined in the profile arrives as VAR_<name>.
            env | grep '^VAR_' | sort
            """.trimIndent() + "\n"
        ),
        ScriptTemplate(
            "Pause and resume test",
            "Counts to 60. Use it to try PUSH and END.",
            """
            #!/bin/sh
            i=1
            while [ "${'$'}i" -le 60 ]; do
              echo "tick ${'$'}i"
              sleep 1
              i=${'$'}((i + 1))
            done
            echo "done"
            """.trimIndent() + "\n"
        ),
        ScriptTemplate(
            "yt-dlp download",
            "Needs variables url (text), audio_only (checkbox). Needs yt-dlp and its runtime installed.",
            """
            #!/bin/sh
            set -eu
            if [ "${'$'}{VAR_audio_only:-false}" = "true" ]; then
              exec yt-dlp -x --audio-format mp3 -- "${'$'}VAR_url"
            fi
            exec yt-dlp -- "${'$'}VAR_url"
            """.trimIndent() + "\n"
        ),
        ScriptTemplate(
            "ffmpeg convert",
            "Needs variables input (file_picker) and output_name (text). Needs ffmpeg installed.",
            """
            #!/bin/sh
            set -eu
            ffmpeg -hide_banner -y -i "${'$'}VAR_input" "${'$'}VAR_output_name"
            """.trimIndent() + "\n"
        ),
        ScriptTemplate(
            "Check installed tools",
            "Prints the version of each managed binary.",
            """
            #!/bin/sh
            for tool in yt-dlp ffmpeg ffprobe aria2c; do
              echo "== ${'$'}tool"
              "${'$'}tool" --version 2>&1 | head -n 1 || echo "not available"
            done
            """.trimIndent() + "\n"
        )
    )
}
