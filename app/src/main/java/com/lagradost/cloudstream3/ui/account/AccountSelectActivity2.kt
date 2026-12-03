package com.lagradost.cloudstream3.ui.account

import android.annotation.SuppressLint
import android.os.Bundle
import android.util.Log
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import android.content.Intent
import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKeys
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lagradost.cloudstream3.CommonActivity
import com.lagradost.cloudstream3.CommonActivity.loadThemes
import com.lagradost.cloudstream3.MainActivity
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.ui.settings.Globals.PHONE
import com.lagradost.cloudstream3.ui.settings.Globals.isLayout
import com.lagradost.cloudstream3.utils.BiometricAuthenticator
import com.lagradost.cloudstream3.utils.BiometricAuthenticator.BiometricCallback
import com.lagradost.cloudstream3.utils.BiometricAuthenticator.biometricPrompt
import com.lagradost.cloudstream3.utils.BiometricAuthenticator.deviceHasPasswordPinLock
import com.lagradost.cloudstream3.utils.BiometricAuthenticator.promptInfo
import com.lagradost.cloudstream3.utils.BiometricAuthenticator.startBiometricAuthentication
import com.lagradost.cloudstream3.utils.DataStoreHelper
import com.lagradost.cloudstream3.utils.DataStoreHelper.Account
import com.lagradost.cloudstream3.utils.UIHelper.enableEdgeToEdgeCompat
import com.lagradost.cloudstream3.utils.UIHelper.openActivity
import com.lagradost.cloudstream3.utils.UIHelper.setNavigationBarColorCompat
import com.lagradost.cloudstream4.AppSettings
import com.lagradost.cloudstream4.compose.CloudStreamThemeAppSettings
import com.lagradost.cloudstream4.state.SearchableData
import com.lagradost.cloudstream4.state.sortByInt
import kotlinx.collections.immutable.persistentMapOf

class AccountSelectActivity2 : FragmentActivity(), BiometricCallback {
    companion object {
        var hasLoggedIn: Boolean = false
        const val IS_FROM_MAIN_ACTIVITY = "isFromMainActivity"
        const val IS_EDITING_FROM_MAIN_ACTIVITY = "isEditingFromMainActivity"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Are we editing and coming from MainActivity?
        val isEditingFromMainActivity = intent.getBooleanExtra(IS_EDITING_FROM_MAIN_ACTIVITY, false)

        // Are we invoked from the main activity to edit it?
        val isFromMainActivity = intent.getBooleanExtra(IS_FROM_MAIN_ACTIVITY, false)

        /**
         * Sometimes we start this activity when we have already logged in
         * For example when using cloudstreamsearch://
         *
         * In those cases we want to just go to the main activity instantly
         **/
        if (hasLoggedIn && intent.action == Intent.ACTION_VIEW && intent.data != null && !isEditingFromMainActivity && !isFromMainActivity && DataStoreHelper.getCurrentAccount() != null) {
            navigateToMainActivity()
            return
        }

        /**
         * Here we set the themes, this *can* be deferred for faster instant login,
         * but has some consequences that makes it undesirable even if it is slower
         *
         * CommonActivity.init : loads the correct locale for default_account
         * loadThemes : loads the correct color on the toast when logging in
         * */
        CommonActivity.init(this)
        loadThemes(this)
        enableEdgeToEdgeCompat()
        setNavigationBarColorCompat(R.attr.primaryBlackBackground)

        val existing = DataStoreHelper.getAccounts(this)
        // Profile 0 in old versions may be implicit. Offer an explicit recovery/name step
        // only if it has persisted data; never silently assign those data to a new profile.
        val legacy = existing.none { it.keyIndex == 0 } && getKeys("0").orEmpty().isNotEmpty()
        val initialState = AccountState(
            canEditAccount = isEditingFromMainActivity,
            lastLoginKeyIndex = DataStoreHelper.selectedKeyIndex,
            hasLegacyProfile = legacy,
            accounts = SearchableData.from(
                data = persistentMapOf<Int, Account>().puttingAll(existing.associateBy { it.keyIndex }),
                sortedBy = sortByInt { it.keyIndex }
            )
        )
        val settings = AppSettings(this)

        /**
         * If this app is locked with biometrics,
         * then require that on a startup that is not skipped!
         * */
        if (
            !isFromMainActivity &&
            !isEditingFromMainActivity &&
            isLayout(PHONE) &&
            settings.security.biometrics.get() &&
            deviceHasPasswordPinLock(this)
        ) {
            startBiometricAuthentication(
                this,
                R.string.biometric_authentication_title,
                false
            )
            promptInfo?.let { prompt ->
                biometricPrompt?.authenticate(prompt)
            }
        }

        setContent {
            val viewModel = viewModel<AccountViewModel2> {
                AccountViewModel2(
                    initialState = initialState
                )
            }
            val state by viewModel.state.collectAsState()
            LaunchedEffect(state.loggedInWith) { if (state.loggedInWith != null) navigateToMainActivity() }
            CloudStreamThemeAppSettings {
                AccountScreen.Content(state, viewModel::onAction)
            }
        }
    }

    @SuppressLint("UnsafeIntentLaunch")
    private fun navigateToMainActivity() {
        hasLoggedIn = true
        // We want to propagate any intent we get here to MainActivity since this is just an intermediary
        openActivity(MainActivity::class.java, baseIntent = intent)
        finish() // Finish the account selection activity
    }

    override fun onAuthenticationSuccess() {
        Log.i(BiometricAuthenticator.TAG, "Authentication successful in AccountSelectActivity")
    }

    override fun onAuthenticationError() {
        finish()
    }
}