/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.util.Log
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.navigation.NavigationBarView
import com.google.android.material.navigationrail.NavigationRailView
import com.google.android.material.transition.MaterialFadeThrough
import dev.bluehouse.bada.battery.BatteryOptimizationOemHelper
import dev.bluehouse.bada.battery.BatteryOptimizationPreferences
import dev.bluehouse.bada.bugreport.BugReportFlowSupport
import dev.bluehouse.bada.consent.FullScreenIntentPermission
import dev.bluehouse.bada.consent.FullScreenIntentPreferences
import dev.bluehouse.bada.onboarding.PermissionRequirements
import dev.bluehouse.bada.onboarding.PermissionsOnboardingActivity
import dev.bluehouse.bada.service.receiver.ReceiverForegroundService
import dev.bluehouse.bada.service.receiver.ReceiverMasterSwitch
import dev.bluehouse.bada.ui.CreditActivity
import dev.bluehouse.bada.ui.ElasticBottomNavigationView
import dev.bluehouse.bada.ui.SendReceiveFragment
import dev.bluehouse.bada.ui.SettingsFragment
import dev.bluehouse.bada.ui.theme.AppThemes
import dev.bluehouse.bada.ui.theme.ExpressiveMotion
import dev.bluehouse.bada.update.CenteredImageSpan
import dev.bluehouse.bada.update.CheckForUpdatesActivity
import dev.bluehouse.bada.update.UpdatePreferences
import dev.bluehouse.bada.update.UpdateRepository
import dev.bluehouse.bada.update.UpdateState
import kotlinx.coroutines.launch

/**
 * Preserves the open-source Bada local Quick Share (Wi-Fi LAN / BLE / NFC / Name Card)
 * and Settings experience inside HyperShare.
 */
class NearbyQuickShareActivity : AppCompatActivity() {
    private var onboardingLaunched: Boolean = false
    private var batteryDialogShownThisSession: Boolean = false
    private var fsiDialogShownThisSession: Boolean = false
    private lateinit var bugReportFlowSupport: BugReportFlowSupport
    private var mainToolbar: MaterialToolbar? = null
    private var toolbarWordmark: View? = null
    private var mainBottomNav: NavigationBarView? = null
    private var pendingThemePickerOffset: Int? = null
    private var tabTransitionsEnabled: Boolean = false
    private var settingsTabDotWanted: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        AppThemes.applyTo(this)
        super.onCreate(savedInstanceState)
        setContentView(AppThemes.resourceId(this, R.attr.badaMainLayout))

        bugReportFlowSupport = BugReportFlowSupport.install(this)

        (savedInstanceState ?: intent.extras)?.let {
            onboardingLaunched = it.getBoolean(STATE_ONBOARDING_LAUNCHED, false)
            batteryDialogShownThisSession = it.getBoolean(STATE_BATTERY_DIALOG_SHOWN, false)
            fsiDialogShownThisSession = it.getBoolean(STATE_FSI_DIALOG_SHOWN, false)
        }

        val toolbar = findViewById<MaterialToolbar>(R.id.main_toolbar)
        toolbar.overflowIcon = ContextCompat.getDrawable(this, AppThemes.resourceId(this, R.attr.badaOverflowIcon))
        setSupportActionBar(toolbar)
        mainToolbar = toolbar
        toolbarWordmark = findViewById(R.id.main_toolbar_wordmark)
        applyToolbarTitle(R.id.nav_send_receive)

        UpdateRepository.seedFromCache(this)
        if (UpdatePreferences.from(this).launchCheckEnabled()) {
            lifecycleScope.launch { UpdateRepository.refresh(this@NearbyQuickShareActivity) }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                UpdateRepository.state.collect { applyUpdateBadge(it) }
            }
        }

        val bottomNav = findViewById<NavigationBarView>(R.id.main_bottom_nav)
        mainBottomNav = bottomNav
        bottomNav.setOnItemSelectedListener { item ->
            val fragment =
                when (item.itemId) {
                    R.id.nav_send_receive -> SendReceiveFragment()
                    R.id.nav_settings -> SettingsFragment()
                    else -> return@setOnItemSelectedListener false
                }
            applyToolbarTitle(item.itemId)
            bottomNav.post { applySettingsTabDot(settingsTabDotWanted) }
            if (tabTransitionsEnabled && AppThemes.isExpressive(this)) {
                fragment.enterTransition = MaterialFadeThrough()
                fragment.exitTransition = MaterialFadeThrough()
            }
            supportFragmentManager
                .beginTransaction()
                .replace(R.id.main_fragment_container, fragment)
                .commit()
            true
        }

        if (savedInstanceState == null) {
            if (intent.hasExtra(EXTRA_THEME_PICKER_OFFSET)) {
                pendingThemePickerOffset = intent.getIntExtra(EXTRA_THEME_PICKER_OFFSET, 0)
            }
            bottomNav.selectedItemId =
                if (intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false)) R.id.nav_settings else R.id.nav_send_receive
        }
        tabTransitionsEnabled = true

        bottomNav.post { installItemPressAnimations(bottomNav) }

        if (AppThemes.isExpressive(this)) extendNavigationBehindSystemBars(bottomNav)

        (bottomNav as? ElasticBottomNavigationView)?.let { pill ->
            (findViewById<View>(android.R.id.content) as? ViewGroup)?.let(pill::attachBackdropBlur)
        }
    }

    private fun extendNavigationBehindSystemBars(nav: NavigationBarView) {
        val root = nav.parent as? ViewGroup ?: return
        val rail = nav is NavigationRailView
        if (!rail) nav.updateLayoutParams<ViewGroup.LayoutParams> { height = ViewGroup.LayoutParams.WRAP_CONTENT }
        val content = if (rail) root.getChildAt(root.indexOfChild(nav) + 1) else null
        root.fitsSystemWindows = false
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars =
                insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            if (rail) {
                view.updatePadding(left = bars.left, top = 0, right = bars.right, bottom = 0)
                content?.updatePadding(top = bars.top, bottom = bars.bottom)
            } else {
                view.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = 0)
            }
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    fun restartForThemeChange(themePickerOffset: Int?) {
        val restart =
            Intent(this, NearbyQuickShareActivity::class.java)
                .putExtra(EXTRA_OPEN_SETTINGS, true)
                .apply { themePickerOffset?.let { putExtra(EXTRA_THEME_PICKER_OFFSET, it) } }
                .putExtra(STATE_ONBOARDING_LAUNCHED, onboardingLaunched)
                .putExtra(STATE_BATTERY_DIALOG_SHOWN, batteryDialogShownThisSession)
                .putExtra(STATE_FSI_DIALOG_SHOWN, fsiDialogShownThisSession)
        startActivity(restart)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.theme_switch_fade_in, R.anim.theme_switch_hold)
    }

    fun consumeThemePickerOffset(): Int? = pendingThemePickerOffset.also { pendingThemePickerOffset = null }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        mainBottomNav?.let { applyToolbarTitle(it.selectedItemId) }
    }

    private fun applyToolbarTitle(selectedItemId: Int) {
        val home = selectedItemId != R.id.nav_settings
        toolbarWordmark?.isVisible = home
        supportActionBar?.apply {
            setDisplayShowTitleEnabled(!home)
            if (!home) title = getString(R.string.nav_settings_title)
        }
    }

    private fun installItemPressAnimations(bottomNav: NavigationBarView) {
        val menuView = bottomNav.getChildAt(0) as? ViewGroup ?: return
        val expressive = AppThemes.isExpressive(this)
        for (i in 0 until menuView.childCount) {
            val itemView = menuView.getChildAt(i)
            val icon =
                itemView.findViewById<ImageView>(
                    com.google.android.material.R.id.navigation_bar_item_icon_view,
                ) ?: continue
            itemView.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    if (expressive) {
                        ExpressiveMotion.popScale(icon, PRESSED_ICON_SCALE)
                    } else {
                        playIconBounce(icon)
                    }
                }
                false
            }
        }
    }

    private fun playIconBounce(icon: View) {
        icon.animate().cancel()
        icon.scaleX = RESTING_ICON_SCALE
        icon.scaleY = RESTING_ICON_SCALE
        icon
            .animate()
            .scaleX(PRESSED_ICON_SCALE)
            .scaleY(PRESSED_ICON_SCALE)
            .setDuration(ICON_PRESS_DURATION_MS)
            .withEndAction {
                icon
                    .animate()
                    .scaleX(RESTING_ICON_SCALE)
                    .scaleY(RESTING_ICON_SCALE)
                    .setDuration(ICON_PRESS_DURATION_MS)
                    .start()
            }.start()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main_overflow_menu, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        val item = menu.findItem(R.id.menu_check_updates)
        if (item != null) {
            val rawTitle = getString(R.string.menu_check_updates)
            item.title =
                if (UpdateRepository.hasPendingUpdate()) {
                    rawTitle.withTrailingBadgeOrPlain()
                } else {
                    rawTitle
                }
        }
        return super.onPrepareOptionsMenu(menu)
    }

    private fun String.withTrailingBadgeOrPlain(): CharSequence {
        val badge =
            ContextCompat
                .getDrawable(this@NearbyQuickShareActivity, R.drawable.update_badge_dot)
                ?.apply { setBounds(0, 0, intrinsicWidth, intrinsicHeight) }
                ?: return this
        return SpannableString("$this  ").apply {
            setSpan(
                CenteredImageSpan(badge),
                length - 1,
                length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean =
        when (item.itemId) {
            R.id.menu_check_updates -> {
                startActivity(Intent(this, CheckForUpdatesActivity::class.java))
                true
            }
            R.id.menu_credit -> {
                startActivity(Intent(this, CreditActivity::class.java))
                true
            }
            else -> super.onOptionsItemSelected(item)
        }

    private fun applyUpdateBadge(state: UpdateState) {
        val updateAvailable = state is UpdateState.UpdateAvailable
        val drawableRes =
            AppThemes.resourceId(
                this,
                if (updateAvailable) R.attr.badaOverflowIconWithBadge else R.attr.badaOverflowIcon,
            )
        mainToolbar?.overflowIcon = ContextCompat.getDrawable(this, drawableRes)
        applySettingsTabDot(updateAvailable)
        invalidateOptionsMenu()
    }

    private fun applySettingsTabDot(show: Boolean) {
        val nav = mainBottomNav ?: return
        settingsTabDotWanted = show
        val hiddenBySelection = AppThemes.isExpressive(this) && nav.selectedItemId == R.id.nav_settings
        if (show && !hiddenBySelection) {
            nav.getOrCreateBadge(R.id.nav_settings).isVisible = true
        } else {
            nav.removeBadge(R.id.nav_settings)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_ONBOARDING_LAUNCHED, onboardingLaunched)
        outState.putBoolean(STATE_BATTERY_DIALOG_SHOWN, batteryDialogShownThisSession)
        outState.putBoolean(STATE_FSI_DIALOG_SHOWN, fsiDialogShownThisSession)
    }

    override fun onStart() {
        super.onStart()
        if (!onboardingLaunched &&
            !PermissionRequirements.allGranted(this) &&
            !PermissionRequirements.onlyOptionalMissing(this)
        ) {
            onboardingLaunched = true
            startActivity(Intent(this, PermissionsOnboardingActivity::class.java))
            return
        }

        if (ReceiverMasterSwitch.isEnabled(this)) {
            ReceiverForegroundService.start(this)
        }

        if (!maybeShowBatteryOptimizationDialog()) {
            maybeShowFullScreenIntentDialog()
        }
    }

    @Suppress("ReturnCount")
    private fun maybeShowBatteryOptimizationDialog(): Boolean {
        if (batteryDialogShownThisSession) return false
        if (BatteryOptimizationPreferences.from(this).hasBeenDismissed()) return false
        if (BatteryOptimizationOemHelper.isAlreadyExempt(this)) return false
        if (BatteryOptimizationOemHelper.intentsForCurrentDevice(this).isEmpty()) return false

        batteryDialogShownThisSession = true
        AppThemes
            .alertDialogBuilder(this)
            .setTitle(R.string.main_battery_banner_title)
            .setMessage(R.string.main_battery_banner_body)
            .setPositiveButton(R.string.main_battery_banner_open) { _, _ ->
                openBatterySettings(this)
                BatteryOptimizationPreferences.from(this).markDismissed()
            }.setNegativeButton(R.string.main_battery_banner_skip) { _, _ ->
                BatteryOptimizationPreferences.from(this).markDismissed()
                Toast
                    .makeText(this, R.string.dialog_battery_skip_toast, Toast.LENGTH_LONG)
                    .show()
            }.setCancelable(true)
            .show()
        return true
    }

    @Suppress("ReturnCount")
    private fun maybeShowFullScreenIntentDialog(): Boolean {
        if (fsiDialogShownThisSession) return false
        if (FullScreenIntentPreferences.from(this).hasBeenDismissed()) return false
        if (!FullScreenIntentPermission.isRequestable(this)) return false

        fsiDialogShownThisSession = true
        AppThemes
            .alertDialogBuilder(this)
            .setTitle(R.string.settings_fsi_title)
            .setMessage(R.string.fsi_dialog_body)
            .setPositiveButton(R.string.settings_fsi_open) { _, _ ->
                FullScreenIntentPermission.openSettings(this)
                FullScreenIntentPreferences.from(this).markDismissed()
            }.setNegativeButton(R.string.main_battery_banner_skip) { _, _ ->
                FullScreenIntentPreferences.from(this).markDismissed()
                Toast
                    .makeText(this, R.string.fsi_dialog_skip_toast, Toast.LENGTH_LONG)
                    .show()
            }.setCancelable(true)
            .show()
        return true
    }

    internal companion object {
        private const val TAG = "NearbyQuickShare"
        private const val STATE_ONBOARDING_LAUNCHED = "bada.main.onboardingLaunched"
        private const val EXTRA_OPEN_SETTINGS = "bada.main.openSettings"
        private const val EXTRA_THEME_PICKER_OFFSET = "bada.main.themePickerOffset"
        private const val STATE_BATTERY_DIALOG_SHOWN = "bada.main.batteryDialogShown"
        private const val STATE_FSI_DIALOG_SHOWN = "bada.main.fsiDialogShown"
        private const val PRESSED_ICON_SCALE = 0.85f
        private const val RESTING_ICON_SCALE = 1.0f
        private const val ICON_PRESS_DURATION_MS = 100L

        internal fun openBatterySettings(context: Context) {
            val primaryIntent =
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val vendorIntents = BatteryOptimizationOemHelper.intentsForCurrentDevice(context)
            val candidates = listOf(primaryIntent) + vendorIntents
            for (intent in candidates) {
                try {
                    context.startActivity(intent)
                    return
                } catch (e: ActivityNotFoundException) {
                    Log.w(TAG, "Battery-exemption intent not launchable: ${intent.component}", e)
                } catch (e: SecurityException) {
                    Log.w(TAG, "Battery-exemption intent denied: ${intent.component}", e)
                }
            }
            Toast
                .makeText(context, R.string.main_battery_banner_unavailable, Toast.LENGTH_LONG)
                .show()
        }
    }
}
