/*
 * Copyright 2026 HyperShare & Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.bluehouse.bada.hypershare.share.ShareLinkGenerator
import dev.bluehouse.bada.hypershare.ui.HyperShareRoot

/**
 * Top-level HyperShare launcher activity.
 * Hosts auth-gated HyperShare Compose UI, handles incoming share deep links
 * cleanly (without passing large payloads in Intents/Bundles), and lets users
 * launch the open-source fork's offline Nearby Quick Share & Name Card flows.
 */
class MainActivity : ComponentActivity() {
    private var pendingDeepLinkShareInput by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        handleIncomingIntent(intent)

        setContent {
            HyperShareRoot(
                initialReceiveLinkOrCode = pendingDeepLinkShareInput,
                onConsumedInitialReceive = { pendingDeepLinkShareInput = null },
                onOpenNearbyQuickShare = {
                    startActivity(Intent(this, NearbyQuickShareActivity::class.java))
                },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val dataString = intent?.dataString ?: return
        val shareId = ShareLinkGenerator.extractShareId(dataString)
        if (!shareId.isNullOrBlank()) {
            pendingDeepLinkShareInput = dataString
        }
    }

    internal companion object {
        internal fun openBatterySettings(context: Context) {
            NearbyQuickShareActivity.openBatterySettings(context)
        }
    }
}
