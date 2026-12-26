package com.suitius.dlnacast

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.suitius.dlnacast.ui.template.AppAppearanceHost
import com.suitius.dlnacast.ui.template.AppListTypography
import com.suitius.dlnacast.ui.template.AppPageTheme
import com.suitius.dlnacast.ui.template.ConfigureSystemBars
import com.suitius.dlnacast.ui.template.LocalAppAppearance
import dev.liquidglass.LiquidGlassAppearancePage
import dev.liquidglass.ios27.LocalIos27ListTypography

class LiquidGlassAppearanceActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.isForceDarkAllowed = false
        setContent {
            val dark = isSystemInDarkTheme()
            AppAppearanceHost(this) {
                val appearance = LocalAppAppearance.current
                var tintDraft by rememberSaveable { mutableFloatStateOf(appearance.tintLevel) }
                CompositionLocalProvider(LocalIos27ListTypography provides AppListTypography) {
                    AppPageTheme(dark) {
                        ConfigureSystemBars(this, dark)
                        LiquidGlassAppearancePage(
                            tintLevel = tintDraft,
                            onTintLevelChange = { tintDraft = it },
                            onTintLevelChangeFinished = { snapped ->
                                tintDraft = snapped
                                appearance.onTintLevelChange(snapped)
                            },
                            onBack = ::finish,
                            dark = dark,
                            standard = appearance.material.toGlassStandard(),
                        )
                    }
                }
            }
        }
    }
}
