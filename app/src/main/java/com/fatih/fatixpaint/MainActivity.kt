package com.fatih.fatixpaint

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.fatih.fatixpaint.ui.DashboardScreen
import com.fatih.fatixpaint.ui.EditorScreen
import com.fatih.fatixpaint.ui.FatiXTheme
import com.fatih.fatixpaint.ui.Scene3DScreen
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as FatiXApp
        setContent {
            val dark by app.settings.darkMode.collectAsState(initial = true)
            FatiXTheme(dark) {
                var openId by rememberSaveable { mutableStateOf<String?>(null) }
                var session by rememberSaveable { mutableIntStateOf(0) }
                Surface(Modifier.fillMaxSize()) {
                    val id = openId
                    if (id == null) {
                        DashboardScreen(onOpen = { openId = it; session++ })
                    } else {
                        val type by produceState<String?>(null, id) { value = app.repository.get(id)?.type ?: "Drawing" }
                        when (type) {
                            null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                            "3D" -> Scene3DScreen(projectId = id, session = session, onExit = { openId = null })
                            else -> EditorScreen(projectId = id, session = session, onExit = { openId = null })
                        }
                    }
                }
            }
        }
    }
}
