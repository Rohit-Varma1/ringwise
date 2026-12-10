package com.rohitvarma.ringwise.mobile.sync

import android.app.Activity
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider

data class GoogleSyncAccount(
    val userId: String,
    val email: String,
    val displayName: String?,
)

class GoogleFirebaseAuthController(
    private val auth: FirebaseAuth,
) {
    /** The first callback resolves initialization; later callbacks track sign-in/out directly. */
    fun observeAccount(onChanged: (GoogleSyncAccount?) -> Unit): () -> Unit {
        val listener = FirebaseAuth.AuthStateListener { onChanged(currentAccount()) }
        auth.addAuthStateListener(listener)
        return { auth.removeAuthStateListener(listener) }
    }

    fun currentAccount(): GoogleSyncAccount? = auth.currentUser?.let { user ->
        val email = user.email?.takeIf(String::isNotBlank) ?: return@let null
        GoogleSyncAccount(
            userId = user.uid,
            email = email,
            displayName = user.displayName?.takeIf(String::isNotBlank),
        )
    }

    suspend fun signIn(
        activity: Activity,
        webClientId: String,
    ): GoogleSyncAccount {
        require(webClientId.isNotBlank()) { "Google web client ID is missing" }
        val credentialManager = CredentialManager.create(activity)
        val credential = CloudConnectionDiagnostics.trace(CloudConnectionStep.GOOGLE_ACCOUNT_PICKER) { try {
            requestGoogleCredential(
                credentialManager = credentialManager,
                activity = activity,
                webClientId = webClientId,
                authorizedAccountsOnly = true,
            )
        } catch (_: NoCredentialException) {
            requestGoogleCredential(
                credentialManager = credentialManager,
                activity = activity,
                webClientId = webClientId,
                authorizedAccountsOnly = false,
            )
        } }
        return CloudConnectionDiagnostics.trace(CloudConnectionStep.FIREBASE_SIGN_IN) {
            require(
                credential is CustomCredential &&
                    credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL,
            ) { "Google returned an unsupported credential" }
            val googleCredential = GoogleIdTokenCredential.createFrom(credential.data)
            auth.signInWithCredential(
                GoogleAuthProvider.getCredential(googleCredential.idToken, null),
            ).awaitResult()
            requireNotNull(currentAccount()) {
                "Google sign-in completed without an account email"
            }
        }
    }

    suspend fun signOut(activity: Activity) {
        CloudConnectionDiagnostics.trace(CloudConnectionStep.USER_DISCONNECT) {
            auth.signOut()
            CredentialManager.create(activity).clearCredentialState(ClearCredentialStateRequest())
        }
    }

    private suspend fun requestGoogleCredential(
        credentialManager: CredentialManager,
        activity: Activity,
        webClientId: String,
        authorizedAccountsOnly: Boolean,
    ) = credentialManager.getCredential(
        context = activity,
        request = GetCredentialRequest.Builder()
            .addCredentialOption(
                GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(authorizedAccountsOnly)
                    .setServerClientId(webClientId)
                    .build(),
            )
            .build(),
    ).credential
}
