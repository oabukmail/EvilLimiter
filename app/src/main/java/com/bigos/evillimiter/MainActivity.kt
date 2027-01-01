package com.bigos.evillimiter

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bigos.evillimiter.core.EvilLimiterViewModel
import com.bigos.evillimiter.ui.EvilLimiterApp
import com.bigos.evillimiter.ui.theme.EvilLimiterTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            EvilLimiterTheme {
                val context = LocalContext.current
                // Android 16+ "Local Network Protection": without this granted,
                // every socket send/recv to LAN-local or multicast addresses
                // (the ARP scan, NetBIOS, mDNS name resolution) fails with
                // EPERM, silently breaking scanning and hostname lookups.
                val localNetworkLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission(),
                ) { /* result ignored; engine/scan calls just keep failing until granted */ }
                LaunchedEffect(Unit) {
                    if (Build.VERSION.SDK_INT >= 37 &&
                        ContextCompat.checkSelfPermission(
                            context, Manifest.permission.ACCESS_LOCAL_NETWORK,
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        localNetworkLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
                    }
                }

                val vm: EvilLimiterViewModel = viewModel()
                EvilLimiterApp(vm)
            }
        }
    }
}
