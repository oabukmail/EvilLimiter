package com.bigos.evillimiter

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
                val vm: EvilLimiterViewModel = viewModel()
                EvilLimiterApp(vm)
            }
        }
    }
}
