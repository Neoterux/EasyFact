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

import com.neoterux.easyfact.core.di.NetworkModule
import com.neoterux.easyfact.data.remote.LookupFailure
import com.neoterux.easyfact.data.remote.LookupResult
import com.neoterux.easyfact.data.remote.ProbeFailure
import com.neoterux.easyfact.data.remote.RucLookup
import com.neoterux.easyfact.data.remote.ServerTimeResult
import com.neoterux.easyfact.data.remote.ServerTimeSource
import dagger.Module
import dagger.Provides
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import java.net.URL
import javax.inject.Singleton

/**
 * Replaces the production network bindings in every instrumented test.
 *
 * Why it exists: no test may contact the SRI, with real or synthetic data. The setup hub measures the device
 * clock when it opens, and on the production graph that is one HEAD request to an SRI host. Here the source
 * answers from memory and never opens a socket, so the rule holds by construction on every device run. The
 * taxpayer lookup is replaced the same way: no device test may reach the SRI lookup either, so it answers
 * offline.
 */
@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [NetworkModule::class])
object FakeNetworkModule {

    @Provides
    @Singleton
    fun serverTimeSource(): ServerTimeSource = NoNetworkServerTimeSource

    @Provides
    @Singleton
    fun rucLookup(): RucLookup = NoNetworkRucLookup
}

/** A clock source that reports no reading and performs no I/O. */
internal object NoNetworkServerTimeSource : ServerTimeSource {
    override suspend fun measure(url: URL): ServerTimeResult = ServerTimeResult.Unavailable(ProbeFailure.OFFLINE)
}

/** A taxpayer lookup that always reports no connection and performs no I/O. */
internal object NoNetworkRucLookup : RucLookup {
    override suspend fun lookup(ruc: String): LookupResult = LookupResult.Failed(LookupFailure.OFFLINE)
}
