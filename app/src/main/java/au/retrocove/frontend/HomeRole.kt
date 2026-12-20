package au.retrocove.frontend

import android.app.Activity
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * Orbit as Android's default home app. Android only lets the user choose this, so Orbit asks with the system's
 * own dialog once (on first start) and offers it again from Settings → General.
 */
internal object HomeRole {
    const val REQUEST_CODE = 109
    private const val ASKED_KEY = "homeRoleAsked"

    fun isDefault(context: Context): Boolean {
        val roles = context.getSystemService(RoleManager::class.java)
        if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME)) return roles.isRoleHeld(RoleManager.ROLE_HOME)
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return context.packageManager.resolveActivity(home, 0)?.activityInfo?.packageName == context.packageName
    }

    /** Whether the player made Orbit their home app (it holds Android's home role). */
    fun holdsRole(context: Context): Boolean {
        val roles = context.getSystemService(RoleManager::class.java) ?: return false
        return roles.isRoleAvailable(RoleManager.ROLE_HOME) && roles.isRoleHeld(RoleManager.ROLE_HOME)
    }

    /** Whether the Home button opens Orbit straight away, rather than Android's box asking which home app to use. */
    fun homeOpensOrbit(context: Context): Boolean {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return context.packageManager.resolveActivity(home, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName == context.packageName
    }

    /** Shows Android's "set as home app" dialog, or the Home settings page where that is not available. */
    fun request(activity: Activity) {
        val roles = activity.getSystemService(RoleManager::class.java)
        runCatching {
            if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME) && !roles.isRoleHeld(RoleManager.ROLE_HOME))
                activity.startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), REQUEST_CODE)
            else activity.startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        }
    }

    /** Asks once, on the first start where Orbit is not the home app; later changes are the user's choice. */
    fun askOnce(activity: Activity) {
        if (isDefault(activity) || UserDataStore.int(activity, ASKED_KEY, 0) != 0) return
        runCatching { UserDataStore.put(activity, "settings", ASKED_KEY, 1) }
        request(activity)
    }
}
