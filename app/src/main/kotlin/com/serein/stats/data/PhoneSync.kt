package com.serein.stats.data

import android.content.Context
import android.content.pm.PackageManager
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import com.serein.stats.worker.SyncWorker
import com.serein.sync.DriveFolder
import com.serein.sync.GoogleAccount
import com.serein.sync.Secrets
import com.serein.sync.SignInNeeded
import com.serein.sync.SyncControl
import com.serein.sync.SyncState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Sync on a phone or tablet. Google's own library signs in, so Serein never sees a password or keeps a sign-in. */
object PhoneSync {
    /** Goes on when the screen is left. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var control: SyncControl? = null

    fun control(context: Context): SyncControl = control ?: synchronized(this) {
        val ctx = context.applicationContext
        control ?: OtherDevices.store(ctx).let { store ->
            SyncControl(store, object : Secrets {
                // In the folder that only Serein can read and that Android never backs up, next to the history itself.
                override fun get(name: String) = store.self("secret:$name")
                override fun set(name: String, value: String?) = store.setSelf("secret:$name", value)
            }, DriveFolder(PhoneAccount(ctx)), histories = {
                try { if (UsageHelper.hasPermission(ctx)) UsageHelper.sync(ctx) } catch (e: Exception) { /* send what is saved */ }
                listOfNotNull(UsageHelper.getHistory(ctx, store.ownId))
            })
        }.also { control = it }
    }

    /** Why this device can't sync, or null. A Fire TV, for one, has no Google services. */
    fun unavailable(ctx: Context): String? =
        if (GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(ctx) == ConnectionResult.SUCCESS) null
        else "Sync needs Google Play services, which this device doesn't have or has to update."

    /** Waits for Google. The answer can be that it wants to ask the person first. */
    fun authorize(ctx: Context): AuthorizationResult {
        val request = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.appdata"))).build()
        return try {
            Tasks.await(Identity.getAuthorizationClient(ctx).authorize(request), 60, TimeUnit.SECONDS)
        } catch (e: ExecutionException) {
            throw (e.cause as? Exception)?.let { explained(ctx, it) } ?: e
        } catch (e: TimeoutException) {
            throw IOException("Google didn't answer.")
        }
    }

    /** A build that the Google Cloud project doesn't know gets an error that says nothing, so this says what to do. */
    fun explained(ctx: Context, e: Exception): Exception = when ((e as? ApiException)?.statusCode) {
        null -> e
        CommonStatusCodes.NETWORK_ERROR, CommonStatusCodes.TIMEOUT -> IOException(e)
        CommonStatusCodes.DEVELOPER_ERROR -> Exception("Google doesn't know this build of Serein. Its Google Cloud project needs an Android client with this SHA-1: ${fingerprint(ctx)}")
        CommonStatusCodes.CANCELED -> Exception("Google didn't connect Serein to your Drive, so sync is still off.")
        else -> Exception("Google couldn't sign in (${CommonStatusCodes.getStatusCodeString(e.statusCode)}). Try again.")
    }

    /** Of the key this build is signed with, as Google Cloud wants it. */
    @Suppress("DEPRECATION")
    private fun fingerprint(ctx: Context): String = try {
        val signature = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNATURES).signatures!!.first()
        MessageDigest.getInstance("SHA-1").digest(signature.toByteArray()).joinToString(":") { "%02X".format(it) }
    } catch (e: Exception) {
        "unknown"
    }

    /** When All devices is opened, unless it was just done. */
    fun syncIfOld(ctx: Context) {
        val control = control(ctx)
        if (control.isOn && System.currentTimeMillis() - (control.state.value.lastSync ?: 0) > 60_000) scope.launch { control.sync() }
    }

    /** A device was removed here. With sync, it's removed everywhere. */
    fun removed(ctx: Context, id: String) {
        val control = control(ctx)
        if (!control.isPaired) return
        OtherDevices.store(ctx).noteRemoval(id)
        scope.launch { control.sync() }
    }

    /** Syncs in the background from now on, or stops that. */
    fun schedule(ctx: Context) = SyncWorker.schedule(ctx, control(ctx).state.value.mode == SyncState.Mode.ON)

    /** For tests, which each start with their own database. */
    @androidx.annotation.VisibleForTesting
    fun close() = synchronized(this) { control = null }
}

/** Google keeps the access on the phone and renews it by itself. */
private class PhoneAccount(private val ctx: Context) : GoogleAccount {
    override fun token(rejected: String?): String {
        if (rejected != null) try { GoogleAuthUtil.clearToken(ctx, rejected) } catch (e: Exception) { /* then the next one is refused too */ }
        val result = try { PhoneSync.authorize(ctx) } catch (e: IOException) { throw e } catch (e: Exception) { throw IOException(e) }
        return if (result.hasResolution()) throw SignInNeeded() else result.accessToken ?: throw SignInNeeded()
    }
}
