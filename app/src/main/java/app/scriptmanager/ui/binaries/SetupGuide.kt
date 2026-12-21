package app.scriptmanager.ui.binaries

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import app.scriptmanager.ui.components.SectionCard

private val COMMANDS = """
    mkdir -p ~/.termux
    echo "allow-external-apps=true" >> ~/.termux/termux.properties
    termux-reload-settings
    termux-setup-storage
    pkg update -y
    pkg install -y python ffmpeg nodejs
    pip install -U "yt-dlp[default]"
""".trimIndent()

/** Step by step Termux setup, shown on the Tools screen. */
@Composable
fun SetupGuide() {
    var open by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    SectionCard("Termux setup") {
        TextButton(onClick = { open = !open }) { Text(if (open) "Hide instructions" else "Show instructions") }
        if (open) {
            Text("1. Install Termux from F-Droid or GitHub, then open it.")
            Text("2. Copy these commands, paste them in Termux and press Enter. Allow storage access when asked.")
            Text(COMMANDS, fontFamily = FontFamily.Monospace)
            Button(onClick = { clipboard.setText(AnnotatedString(COMMANDS + "\n")); copied = true }) {
                Text(if (copied) "Copied" else "Copy commands")
            }
            Text("3. Open app settings below. Under Permissions > Additional permissions, allow \"Run commands in Termux environment\".")
            OutlinedButton(onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
                )
            }) { Text("Open app settings") }
            Text("4. Set battery use to Unrestricted for Termux and this app.")
            Text("5. Keep Termux open in the background, come back here and tap Refresh.")
        }
    }
}
