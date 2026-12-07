package com.tannervoltage.minecloud.onedrive

import android.app.Activity
import android.content.Context
import com.microsoft.identity.client.AuthenticationCallback
import com.tannervoltage.minecloud.R
import com.microsoft.identity.client.IAccount
import com.microsoft.identity.client.IAuthenticationResult
import com.microsoft.identity.client.IMultipleAccountPublicClientApplication
import com.microsoft.identity.client.MsalException
import com.microsoft.identity.client.PublicClientApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class OneDriveAuth(private val context: Context) {

    private val mutex = Mutex()
    private var app: IMultipleAccountPublicClientApplication? = null

    val isConfigured: Boolean
        get() = readClientId() != PLACEHOLDER_CLIENT_ID

    private fun readClientId(): String = try {
        context.resources.openRawResource(R.raw.msal_config).bufferedReader().use {
            JSONObject(it.readText()).getString("client_id")
        }
    } catch (e: Exception) {
        PLACEHOLDER_CLIENT_ID
    }

    private suspend fun getApp(): IMultipleAccountPublicClientApplication = mutex.withLock {
        app ?: PublicClientApplication.createMultipleAccountPublicClientApplication(
            context,
            R.raw.msal_config,
        ).also { app = it }
    }

    suspend fun signedInAccount(): IAccount? = try {
        getApp().accounts.firstOrNull()
    } catch (e: MsalException) {
        null
    }

    suspend fun signIn(activity: Activity): IAccount {
        val msalApp = getApp()
        val existing = msalApp.accounts.firstOrNull()
        if (existing != null) return existing
        return interactiveToken(msalApp, activity)
    }

    suspend fun silentToken(): String {
        val msalApp = getApp()
        val account = msalApp.accounts.firstOrNull()
            ?: throw IOException("Not signed in to OneDrive")
        return try {
            msalApp.acquireTokenSilent(SCOPES, account, null).accessToken
        } catch (e: MsalException) {
            throw IOException("OneDrive session expired, sign in again", e)
        }
    }

    suspend fun signOut() {
        val msalApp = getApp()
        msalApp.accounts.firstOrNull()?.let { msalApp.removeAccount(it) }
        mutex.withLock { app = null }
    }

    private suspend fun interactiveToken(
        msalApp: IMultipleAccountPublicClientApplication,
        activity: Activity,
    ): IAccount = suspendCancellableCoroutine { cont ->
        msalApp.acquireToken(activity, SCOPES, object : AuthenticationCallback {
            override fun onSuccess(result: IAuthenticationResult) {
                if (cont.isActive) cont.resume(result.account)
            }

            override fun onError(exception: MsalException) {
                if (cont.isActive) cont.resumeWithException(IOException("OneDrive sign-in failed: ${exception.message}", exception))
            }

            override fun onCancel() {
                if (cont.isActive) cont.resumeWithException(CancellationException("OneDrive sign-in cancelled"))
            }
        })
    }

    companion object {
        private val SCOPES = listOf("Files.ReadWrite.AppFolder", "User.Read")
        const val PLACEHOLDER_CLIENT_ID = "00000000-0000-0000-0000-000000000000"
    }
}
