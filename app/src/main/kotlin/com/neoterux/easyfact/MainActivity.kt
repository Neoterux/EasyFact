/*
 * Copyright (C) 2026 the EasyFact contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.neoterux.easyfact

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.neoterux.easyfact.core.ui.AppNavigation
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.feature.vault.platform.AuthenticatorHost
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * The app's only activity: it hosts the Compose navigation shell and is the window the device prompt of the
 * certificate vault is shown over while it is started.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var authenticatorHost: AuthenticatorHost

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            EasyFactTheme {
                AppNavigation()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        authenticatorHost.attach(this)
    }

    override fun onStop() {
        // Cancels a device prompt still showing, so it never outlives the screen it was started from.
        authenticatorHost.detach()
        super.onStop()
    }
}
