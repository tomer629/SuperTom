package com.tomer629.supertom

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.tomer629.supertom.sync.schedule
import com.tomer629.supertom.ui.SuperTom

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        schedule(this)
        setContent { SuperTom(application as SuperApp) }
    }
}
