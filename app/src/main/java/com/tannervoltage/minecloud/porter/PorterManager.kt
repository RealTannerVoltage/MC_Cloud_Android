package com.tannervoltage.minecloud.porter

import android.content.Context
import eu.darken.porter.sdk.PermissionState
import eu.darken.porter.sdk.Porter
import eu.darken.porter.sdk.PorterAvailability
import eu.darken.porter.sdk.PorterConnection
import eu.darken.porter.sdk.PorterConnectionLostException
import eu.darken.porter.sdk.PorterConnectionState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

class OpsException(message: String, cause: Throwable? = null) : Exception(message, cause)

sealed interface PorterUi {
    data object Disconnected : PorterUi
    data class Incompatible(val serverTooOld: Boolean) : PorterUi
    data class Connected(val isRoot: Boolean, val granted: Boolean, val permanentlyDenied: Boolean) : PorterUi
}

class PorterManager(context: Context, scope: kotlinx.coroutines.CoroutineScope) {

    private val appContext = context.applicationContext

    @OptIn(ExperimentalCoroutinesApi::class)
    val ui: StateFlow<PorterUi> = Porter.state
        .flatMapLatest { connectionState ->
            when (connectionState) {
                is PorterConnectionState.Connected -> connectionState.connection.permission
                    .map { permission ->
                        PorterUi.Connected(
                            isRoot = connectionState.connection.uid == 0,
                            granted = permission is PermissionState.Granted,
                            permanentlyDenied = (permission as? PermissionState.Denied)?.permanentlyDenied == true,
                        )
                    }

                is PorterConnectionState.Incompatible ->
                    flowOf(PorterUi.Incompatible(serverTooOld = connectionState.incompatibility.serverTooOld))

                PorterConnectionState.Disconnected -> flowOf(PorterUi.Disconnected)
            }
        }
        .stateIn(scope, SharingStarted.Eagerly, PorterUi.Disconnected)

    val connection: Flow<PorterConnection?> = Porter.connection

    val currentConnection: PorterConnection?
        get() = Porter.connection.value

    suspend fun requestPermission(): Boolean {
        val connection = Porter.connection.value ?: return false
        return try {
            connection.requestPermission() is PermissionState.Granted
        } catch (e: PorterConnectionLostException) {
            false
        }
    }

    suspend fun checkAvailability(): PorterAvailability = Porter.availability(appContext)
}
