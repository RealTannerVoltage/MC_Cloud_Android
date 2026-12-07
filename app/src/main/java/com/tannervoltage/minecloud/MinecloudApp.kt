package com.tannervoltage.minecloud

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class MinecloudApp : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}
