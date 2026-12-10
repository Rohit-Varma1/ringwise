package com.rohitvarma.ringwise.mobile.tasks

import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.rohitvarma.ringwise.mobile.sync.awaitResult

sealed interface GoogleTasksAuthorization {
    data class Granted(val accessToken: String) : GoogleTasksAuthorization
    data class ConsentRequired(val pendingIntent: PendingIntent) : GoogleTasksAuthorization
}

class GoogleTasksAuthorizationController {
    suspend fun authorize(
        context: Context,
        accountEmail: String,
    ): GoogleTasksAuthorization {
        val client = Identity.getAuthorizationClient(context)
        val result = client.authorize(request(accountEmail)).awaitResult()
        Log.i(TAG, "Authorization response: consentRequired=${result.hasResolution()}")
        return result.accessToken?.takeIf(String::isNotBlank)?.let {
            GoogleTasksAuthorization.Granted(it)
        } ?: GoogleTasksAuthorization.ConsentRequired(
            requireNotNull(result.pendingIntent) {
                "Google Tasks permission did not return a token or consent screen"
            },
        )
    }

    fun completeConsent(context: Context, data: Intent): GoogleTasksAuthorization.Granted {
        val result = try {
            Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
        } catch (error: ApiException) {
            // Status codes diagnose sign-in without logging accounts or credentials.
            Log.w(TAG, "Consent failed: statusCode=${error.statusCode}")
            throw error
        }
        val token = requireNotNull(result.accessToken?.takeIf(String::isNotBlank)) {
            "Google Tasks permission completed without an access token"
        }
        return GoogleTasksAuthorization.Granted(token)
    }

    suspend fun revoke(context: Context, accountEmail: String) {
        require(accountEmail.isNotBlank())
        Identity.getAuthorizationClient(context).revokeAccess(
            RevokeAccessRequest.builder()
                .setAccount(Account(accountEmail, GOOGLE_ACCOUNT_TYPE))
                .setScopes(listOf(Scope(TASKS_SCOPE)))
                .build(),
        ).awaitResult()
    }

    private fun request(accountEmail: String): AuthorizationRequest {
        require(accountEmail.isNotBlank())
        return AuthorizationRequest.builder()
            .setAccount(Account(accountEmail, GOOGLE_ACCOUNT_TYPE))
            .setRequestedScopes(listOf(Scope(TASKS_SCOPE)))
            .build()
    }

    companion object {
        private const val TAG = "RingwiseGoogleTasks"
        const val TASKS_SCOPE = "https://www.googleapis.com/auth/tasks"
        private const val GOOGLE_ACCOUNT_TYPE = "com.google"
    }
}
