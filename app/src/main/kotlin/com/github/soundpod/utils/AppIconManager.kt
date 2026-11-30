package com.github.soundpod.utils

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import com.github.soundpod.enums.AppIconColor

object AppIconManager : Application.ActivityLifecycleCallbacks {
    private const val ALIAS_SYSTEM = "com.github.soundpod.MainActivitySystem"
    private const val ALIAS_LIGHT = "com.github.soundpod.MainActivityLight"
    private const val ALIAS_DARK = "com.github.soundpod.MainActivityDark"

    private var startedActivityCount = 0

    @Volatile
    private var pendingIconColor: AppIconColor? = null

    fun init(application: Application) {
        application.registerActivityLifecycleCallbacks(this)
        val savedColor = application.preferences.getEnum(appIconColorKey, AppIconColor.System)
        if (!isIconApplied(application, savedColor)) {
            pendingIconColor = savedColor
        }
    }

    fun scheduleApply(iconColor: AppIconColor) {
        pendingIconColor = iconColor
    }

    private fun isIconApplied(context: Context, iconColor: AppIconColor): Boolean {
        val packageManager = context.packageManager
        val packageName = context.packageName
        val systemComponent = ComponentName(packageName, ALIAS_SYSTEM)
        val targetComponent = when (iconColor) {
            AppIconColor.System -> systemComponent
            AppIconColor.Light -> ComponentName(packageName, ALIAS_LIGHT)
            AppIconColor.Dark -> ComponentName(packageName, ALIAS_DARK)
        }
        val state = packageManager.getComponentEnabledSetting(targetComponent)
        return (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) ||
            (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && targetComponent == systemComponent)
    }

    fun apply(context: Context, iconColor: AppIconColor) {
        val packageManager = context.packageManager
        val packageName = context.packageName

        val systemComponent = ComponentName(packageName, ALIAS_SYSTEM)
        val lightComponent = ComponentName(packageName, ALIAS_LIGHT)
        val darkComponent = ComponentName(packageName, ALIAS_DARK)

        val targetComponent = when (iconColor) {
            AppIconColor.System -> systemComponent
            AppIconColor.Light -> lightComponent
            AppIconColor.Dark -> darkComponent
        }

        val targetState = packageManager.getComponentEnabledSetting(targetComponent)
        val isTargetAlreadyEnabled =
            (targetState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) ||
                (targetState == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && targetComponent == systemComponent)

        if (!isTargetAlreadyEnabled) {
            packageManager.setComponentEnabledSetting(
                targetComponent,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
        }

        listOf(systemComponent, lightComponent, darkComponent)
            .filter { it != targetComponent }
            .forEach { component ->
                val state = packageManager.getComponentEnabledSetting(component)
                val isAlreadyDisabled =
                    (state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) ||
                        (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && component != systemComponent)

                if (!isAlreadyDisabled) {
                    packageManager.setComponentEnabledSetting(
                        component,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP,
                    )
                }
            }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

    override fun onActivityStarted(activity: Activity) {
        startedActivityCount++
    }

    override fun onActivityResumed(activity: Activity) = Unit

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivityStopped(activity: Activity) {
        startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
        if (startedActivityCount == 0 && !activity.isChangingConfigurations) {
            val colorToApply = pendingIconColor ?: return
            pendingIconColor = null
            apply(activity.applicationContext, colorToApply)
        }
    }

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    override fun onActivityDestroyed(activity: Activity) = Unit
}
