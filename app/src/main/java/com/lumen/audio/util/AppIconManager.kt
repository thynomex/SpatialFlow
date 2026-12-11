package com.lumen.audio.util

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes
import com.lumen.audio.R

data class AppIconOption(
    val id: String,
    val title: String,
    val aliasName: String,
    @DrawableRes val previewResId: Int
)

object AppIconManager {

    // Alias component names are persisted by launchers and PackageManager across app upgrades.
    val availableIcons = listOf(
        AppIconOption(
            id = "default",
            title = "Classic",
            aliasName = "com.codetrio.spatialflow.MainActivityAliasDefault",
            previewResId = R.drawable.ic_preview_classic
        ),
        AppIconOption(
            id = "filled_dark",
            title = "Filled Dark",
            aliasName = "com.codetrio.spatialflow.MainActivityAliasFilledDark",
            previewResId = R.drawable.ic_filled_dark
        ),
        AppIconOption(
            id = "filled_light",
            title = "Filled Light",
            aliasName = "com.codetrio.spatialflow.MainActivityAliasFilledLight",
            previewResId = R.drawable.ic_filled_light
        ),
        AppIconOption(
            id = "nobg",
            title = "Minimalist",
            aliasName = "com.codetrio.spatialflow.MainActivityAliasNobg",
            previewResId = R.drawable.ic_nobg
        ),
        AppIconOption(
            id = "stroked_dark",
            title = "Stroked Dark",
            aliasName = "com.codetrio.spatialflow.MainActivityAliasStrokedDark",
            previewResId = R.drawable.ic_stroked_dark
        ),
        AppIconOption(
            id = "stroked_light",
            title = "Stroked Light",
            aliasName = "com.codetrio.spatialflow.MainActivityAliasStrokedLight",
            previewResId = R.drawable.ic_stroked_light
        )
    )

    fun getCurrentIconAlias(context: Context): String {
        val pm = context.packageManager
        val packageName = context.packageName
        return availableIcons.firstOrNull { icon ->
            val component = ComponentName(packageName, icon.aliasName)
            pm.getComponentEnabledSetting(component) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }?.aliasName ?: availableIcons.first().aliasName
    }

    fun setAppIcon(context: Context, targetAliasName: String) {
        val pm = context.packageManager
        val packageName = context.packageName
        require(availableIcons.any { it.aliasName == targetAliasName })
        val changes = availableIcons.sortedByDescending { it.aliasName == targetAliasName }.map { icon ->
            ComponentName(packageName, icon.aliasName) to if (icon.aliasName == targetAliasName)
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            pm.setComponentEnabledSettings(changes.map { (component, state) ->
                PackageManager.ComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
            })
        } else {
            // Enable the replacement before hiding the old entry on older launchers.
            changes.forEach { (component, state) ->
                pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
            }
        }
    }
}
