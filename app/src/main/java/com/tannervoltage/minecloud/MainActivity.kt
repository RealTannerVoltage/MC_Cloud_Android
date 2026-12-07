package com.tannervoltage.minecloud

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.tannervoltage.minecloud.ui.MinecloudApp
import com.tannervoltage.minecloud.ui.MinecloudTheme

class MainActivity : ComponentActivity() {

    private val viewModel: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MinecloudTheme {
                MinecloudApp(viewModel)
            }
        }
    }
}
