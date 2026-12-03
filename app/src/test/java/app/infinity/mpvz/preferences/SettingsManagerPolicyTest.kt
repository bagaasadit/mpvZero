/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.infinity.mpvz.preferences

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsManagerPolicyTest {

  private val sensitiveApiKeys =
    listOf(
      "betaseries_api_key",
      "jimaku_api_key",
      "subdl_api_key",
      "subsource_api_key",
      "subs_ro_api_key",
      "subx_api_key",
      "wyzie_api_key",
      "custom_provider_API_KEY",
    )

  private val dangerousConfigKeys =
    listOf(
      "mpv.conf",
      "input.conf",
      "mpv_conf_overrides",
      "enable_lua_scripts",
      "selected_lua_scripts",
      "mpv_conf_storage_location_uri",
    )

  @Test
  fun exportExcludesAllSubtitleApiKeysAndOnboardingFlag() {
    sensitiveApiKeys.forEach { key ->
      assertFalse("Export must exclude $key", SettingsManager.isExportAllowedKey(key))
    }
    assertFalse(SettingsManager.isExportAllowedKey(BrowserPreferences.ONBOARDING_COMPLETED_KEY))

    assertTrue(SettingsManager.isExportAllowedKey("dark_mode"))
    assertTrue(SettingsManager.isExportAllowedKey("sub_font_size"))
    assertTrue(SettingsManager.isExportAllowedKey("hold_for_multiple_speed"))
  }

  @Test
  fun importBlocksConfigScriptInjectionKeysAndApiKeys() {
    (sensitiveApiKeys + dangerousConfigKeys).forEach { key ->
      assertFalse("Import must block $key", SettingsManager.isImportAllowedKey(key))
    }
    assertFalse(SettingsManager.isImportAllowedKey(BrowserPreferences.ONBOARDING_COMPLETED_KEY))
    assertFalse(SettingsManager.isImportAllowedKey(""))
    assertFalse(SettingsManager.isImportAllowedKey("   "))

    assertTrue(SettingsManager.isImportAllowedKey("dark_mode"))
    assertTrue(SettingsManager.isImportAllowedKey("sub_font_size"))
    assertTrue(SettingsManager.isImportAllowedKey("top_left_controls"))
  }
}
