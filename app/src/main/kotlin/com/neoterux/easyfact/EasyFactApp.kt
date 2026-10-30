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

import android.app.Application
import com.neoterux.easyfact.core.startup.StartupTasks
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

/**
 * The application class: it hosts the Hilt component and starts the background startup tasks (REC-06). Nothing else
 * happens here, and [StartupTasks.launch] returns at once, so no work runs on the main thread.
 */
@HiltAndroidApp
class EasyFactApp : Application() {

    @Inject
    lateinit var startupTasks: StartupTasks

    override fun onCreate() {
        // The generated base class injects the fields in super.onCreate(), so the tasks are available after it.
        super.onCreate()
        startupTasks.launch()
    }
}
