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

package com.neoterux.easyfact.feature.vault.platform

import android.app.KeyguardManager
import android.content.Context
import com.neoterux.easyfact.feature.vault.domain.DeviceSecurity
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether the phone has a secure lock screen, read from the platform's `KeyguardManager` (D-09).
 *
 * The answer is read on every call, never cached: the user can set or remove a lock screen while the app is open,
 * and the protection modes the vault offers must follow.
 */
@Singleton
class AndroidDeviceSecurity @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : DeviceSecurity {

    override fun isDeviceSecure(): Boolean {
        val keyguard = context.getSystemService(KeyguardManager::class.java) ?: return false
        return keyguard.isDeviceSecure
    }
}
