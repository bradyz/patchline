package dev.patchline.recorder

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.patchline.recorder.ui.PatchlineApp
import dev.patchline.recorder.ui.PatchlineTheme

class MainActivity : ComponentActivity() {
    private val permissions =
        registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions(),
        ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PatchlineTheme {
                PatchlineApp(viewModel = viewModel())
            }
        }
        val wanted =
            buildList {
                add(Manifest.permission.RECORD_AUDIO)
                // The recording notification keeps the take visible while the screen is off.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
            }.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) permissions.launch(wanted.toTypedArray())
    }
}
