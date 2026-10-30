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

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.neoterux.easyfact.R

/**
 * A field for a password or a PIN (04-UI-SPEC Shared components).
 *
 * The text is masked. A password field has a "Mostrar" / "Ocultar" button and is never trimmed or auto-corrected; a
 * [pin] field takes digits only, uses the numeric password keyboard and has no toggle, because the PIN is typed
 * twice instead. The value is a plain string held by the caller's screen state only for as long as the step is
 * shown; the caller converts it to a `CharArray` on submit and wipes that array after use.
 *
 * [initiallyShown] exists so a preview can draw the revealed state. [supportingText] is the help line, or the error when [isError] is set, in the same slot.
 */
@Composable
fun SecretField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    isError: Boolean = false,
    pin: Boolean = false,
    imeAction: ImeAction = ImeAction.Done,
    onImeAction: () -> Unit = {},
    enabled: Boolean = true,
    initiallyShown: Boolean = false,
) {
    var shown by remember { mutableStateOf(initiallyShown) }
    val masked = pin || !shown
    OutlinedTextField(
        value = value,
        onValueChange = { typed -> if (!pin || typed.all { it in '0'..'9' }) onValueChange(typed) },
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        label = { Text(label) },
        singleLine = true,
        isError = isError,
        supportingText = supportingText?.let { { Text(it) } },
        visualTransformation = if (masked) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (pin) KeyboardType.NumberPassword else KeyboardType.Password,
            autoCorrectEnabled = false,
            imeAction = imeAction,
        ),
        keyboardActions = KeyboardActions(onAny = { onImeAction() }),
        trailingIcon = if (pin) {
            null
        } else {
            {
                val description = stringResource(
                    if (shown) R.string.secret_hide_password_description else R.string.secret_show_password_description,
                )
                TextButton(
                    onClick = { shown = !shown },
                    modifier = Modifier.clearAndSetSemantics {
                        contentDescription = description
                        role = Role.Button
                        onClick {
                            shown = !shown
                            true
                        }
                    },
                ) {
                    Text(stringResource(if (shown) R.string.secret_hide else R.string.secret_show))
                }
            }
        },
    )
}

@Preview(name = "light", showBackground = true, heightDp = 420)
@Preview(name = "dark", showBackground = true, heightDp = 420, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "largest font", showBackground = true, heightDp = 800, fontScale = 2f)
private annotation class SecretFieldPreviews

@SecretFieldPreviews
@Composable
private fun SecretFieldPreview() {
    EasyFactTheme {
        Surface {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SecretField(value = "", onValueChange = {}, label = "Contraseña del certificado", supportingText = "La que le dio su proveedor.")
                SecretField(value = "not-a-real-password", onValueChange = {}, label = "Contraseña del certificado")
                SecretField(value = "not-a-real-password", onValueChange = {}, label = "Contraseña del certificado", initiallyShown = true)
                SecretField(
                    value = "12345",
                    onValueChange = {},
                    label = "PIN",
                    supportingText = "El PIN debe tener al menos 6 números.",
                    isError = true,
                    pin = true,
                )
            }
        }
    }
}
