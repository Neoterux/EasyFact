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

package com.neoterux.easyfact.shared.environment

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.Notice
import com.neoterux.easyfact.core.ui.NoticeTone

/** From this reminder tier down (14 and 7 days) the sentence asks for the renewal now instead of suggesting it. */
private const val URGENT_TIER_LIMIT = 14

/**
 * The in-app reminder that the certificate is close to its last day (04-UI-SPEC S9, SETUP-09, D-16): a full-width
 * attention [Notice] with the triangle glyph, no close control and no action. Every tier (60, 30, 14 and 7) uses the
 * same attention colours, never the error ones, because a reminder does not block issuing; the urgency of the last two
 * tiers is carried by the sentence. [tier] is the reminder band the evaluator reached; [daysLeft] is whole calendar
 * days, so the last day reads "vence hoy" and the day before reads "vence mañana".
 */
@Composable
fun ExpiryBanner(daysLeft: Long, tier: Int, modifier: Modifier = Modifier) {
    Notice(
        tone = NoticeTone.ATTENTION,
        text = expiryBannerText(daysLeft, tier),
        modifier = modifier.heightIn(min = 48.dp),
    )
}

@Composable
private fun expiryBannerText(daysLeft: Long, tier: Int): String = when {
    daysLeft <= 0L -> stringResource(R.string.expiry_banner_today)
    daysLeft == 1L -> stringResource(R.string.expiry_banner_tomorrow)
    tier <= URGENT_TIER_LIMIT -> pluralStringResource(R.plurals.expiry_banner_urgent, daysLeft.toInt(), daysLeft.toInt())
    else -> pluralStringResource(R.plurals.expiry_banner_early, daysLeft.toInt(), daysLeft.toInt())
}

@Preview(name = "light", showBackground = true, heightDp = 760)
@Preview(name = "dark", showBackground = true, heightDp = 760, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "largest font", showBackground = true, heightDp = 1800, fontScale = 2f)
private annotation class ExpiryBannerPreviews

/** The four tiers, then the day before and the last day. */
@ExpiryBannerPreviews
@Composable
private fun ExpiryBannerTiersPreview() {
    EasyFactTheme {
        Surface {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ExpiryBanner(daysLeft = 60, tier = 60)
                ExpiryBanner(daysLeft = 30, tier = 30)
                ExpiryBanner(daysLeft = 14, tier = 14)
                ExpiryBanner(daysLeft = 7, tier = 7)
                ExpiryBanner(daysLeft = 1, tier = 7)
                ExpiryBanner(daysLeft = 0, tier = 7)
            }
        }
    }
}
