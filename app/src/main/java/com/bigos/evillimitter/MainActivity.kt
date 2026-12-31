package com.bigos.evillimitter

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bigos.evillimitter.core.EvilLimiterViewModel
import com.bigos.evillimitter.ui.EvilLimiterApp
import com.bigos.evillimitter.ui.theme.EvilLimitterTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            EvilLimitterTheme {
                val vm: EvilLimiterViewModel = viewModel()
                EvilLimiterApp(vm)
            }
        }
    }
}
