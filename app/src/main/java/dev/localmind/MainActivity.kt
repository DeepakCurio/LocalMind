package dev.localmind

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.ui.Modifier
import dev.localmind.ui.nav.AppRoot
import dev.localmind.ui.theme.LM
import dev.localmind.ui.theme.LocalMindTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as LocalMindApp).container

        setContent {
            LocalMindTheme {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(LM.colors.canvas)
                        .systemBarsPadding(),
                ) {
                    AppRoot(container)
                }
            }
        }
    }
}
