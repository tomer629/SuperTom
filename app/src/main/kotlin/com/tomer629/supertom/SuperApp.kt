package com.tomer629.supertom

import android.app.Application
import com.tomer629.supertom.data.local.SuperDatabase
import com.tomer629.supertom.data.repository.Dashboard
import com.tomer629.supertom.sync.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

class SuperApp : Application(), androidx.work.Configuration.Provider {
    override val workManagerConfiguration by lazy { androidx.work.Configuration.Builder().build() }
    val workout by lazy { com.tomer629.supertom.sensor.LiveWorkout(this) }
    val home by lazy { Dashboard(SuperDatabase.open(this)) }
    val garmin by lazy { Garmin(Vault(this)) }
    val revision = MutableStateFlow(0)
    fun changed() = revision.update { it + 1 }
    val status by lazy { getSharedPreferences("sync_status", MODE_PRIVATE) }
}
