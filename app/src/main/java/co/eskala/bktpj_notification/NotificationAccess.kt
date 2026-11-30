package co.eskala.bktpj_notification

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat

/** Estado del permiso "Acceso a notificaciones" que necesita NuNotificationService. */
object NotificationAccess {

    // Spur QA no lee notificaciones (no tiene el servicio): no pide el permiso ni avisa "Sin acceso".
    fun isGranted(ctx: Context): Boolean = BuildConfig.IS_QA ||
        NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

    fun settingsIntent() = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
}
