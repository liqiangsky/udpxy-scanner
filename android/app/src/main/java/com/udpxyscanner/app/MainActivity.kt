package com.udpxyscanner.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import com.udpxyscanner.app.data.AutoScheduler
import com.udpxyscanner.app.data.Notifier
import com.udpxyscanner.app.data.ScanEngine
import com.udpxyscanner.app.ui.AppRoot
import com.udpxyscanner.app.ui.UdpxyTheme

class MainActivity : ComponentActivity() {

    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ScanEngine.init(applicationContext)
        Notifier.init(applicationContext)
        AutoScheduler.sync(applicationContext)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            UdpxyTheme {
                AppRoot()
            }
        }
    }
}
