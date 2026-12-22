package com.brahmadeo.supertonic.tts

import android.content.ClipData
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.core.content.FileProvider
import com.brahmadeo.supertonic.tts.ui.SavedAudioScreen
import com.brahmadeo.supertonic.tts.ui.theme.SupertonicTheme
import java.io.File

class SavedAudioActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            SupertonicTheme {
                SavedAudioScreen(
                    onBackClick = { finish() },
                    onPlayAudio = { file -> playAudio(file) },
                    onShareAudio = { files -> shareAudio(files) }
                )
            }
        }
    }

    private fun playAudio(file: File) {
        try {
            val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW)
            intent.setDataAndType(uri, "audio/*")
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

            val chooser = Intent.createChooser(intent, "Play with...")
            startActivity(chooser)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun shareAudio(files: List<File>) {
        try {
            if (files.isEmpty()) return

            val uris = files.map { FileProvider.getUriForFile(this, "$packageName.fileprovider", it) }
            val single = uris.size == 1
            val intent = Intent(if (single) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
                type = "audio/*"
                if (single) putExtra(Intent.EXTRA_STREAM, uris[0])
                else putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                // The read permission only covers URIs in the clip data
                clipData = ClipData.newRawUri("", uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            val chooser = Intent.createChooser(intent, getString(if (single) R.string.share_audio_file else R.string.share_audio_files))
            startActivity(chooser)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
