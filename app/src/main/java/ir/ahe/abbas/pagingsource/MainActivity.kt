package ir.ahe.abbas.pagingsource

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import ir.ahe.abbas.pagingsource.presentation.ChatViewModel
import ir.ahe.abbas.pagingsource.ui.ChatRoute
import ir.ahe.abbas.pagingsource.ui.theme.ChatDemoTheme

class MainActivity : ComponentActivity() {

    private val viewModel: ChatViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ChatDemoTheme {
                ChatRoute(viewModel = viewModel)
            }
        }
    }
}
