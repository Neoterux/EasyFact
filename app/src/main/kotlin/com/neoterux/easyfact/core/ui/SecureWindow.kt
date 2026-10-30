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

package com.neoterux.easyfact.core.ui

import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect

/**
 * Keeps the host window out of screenshots, screen recordings and the recents thumbnail while a full-screen step
 * that shows a password or a PIN is composed (T-04-32, research Pitfall 8). The flag is set when the call enters
 * the composition and cleared when it leaves.
 *
 * A dialog is a window of its own that the activity flag does not cover; a dialog that asks for a secret sets its
 * own secure policy. Every step that shows a secret must call this with no arguments, once. Calls are counted, so a
 * step replacing another in one frame never leaves the window unprotected in between.
 */
@Composable
fun SecureWindowEffect() {
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        if (window != null) SecureWindowHolders.acquire(window)
        onDispose { if (window != null) SecureWindowHolders.release(window) }
    }
}

/** Counts the composables asking for a secure window; touched on the main thread only. */
private object SecureWindowHolders {
    private var holders = 0

    fun acquire(window: Window) {
        if (holders++ == 0) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    fun release(window: Window) {
        if (holders > 0 && --holders == 0) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}
