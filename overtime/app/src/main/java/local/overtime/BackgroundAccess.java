package local.overtime;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AppOpsManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.os.Process;
import android.provider.Settings;

/** System settings that decide whether reminders can run while the app is closed. */
final class BackgroundAccess {
    private static final int MIUI_OP_AUTO_START = 10008;

    static boolean xiaomi() {
        return "xiaomi".equalsIgnoreCase(Build.MANUFACTURER);
    }

    /** Only the unrestricted battery setting puts the app on the exemption list. The smart setting does not. */
    static boolean restricted(Context context) {
        return !context.getSystemService(PowerManager.class)
                        .isIgnoringBatteryOptimizations(context.getPackageName())
                || Build.VERSION.SDK_INT >= 28
                && context.getSystemService(ActivityManager.class).isBackgroundRestricted();
    }

    /** False only when the phone reports that auto-start is off. */
    static boolean mayAutoStart(Context context) {
        if (!xiaomi()) {
            return true;
        }
        try {
            // MIUI has no public API for this switch.
            Object mode = AppOpsManager.class.getMethod("checkOpNoThrow", int.class, int.class, String.class)
                    .invoke(context.getSystemService(AppOpsManager.class),
                            MIUI_OP_AUTO_START, Process.myUid(), context.getPackageName());
            return !Integer.valueOf(AppOpsManager.MODE_IGNORED).equals(mode);
        } catch (ReflectiveOperationException | RuntimeException error) {
            return true;
        }
    }

    static void openBattery(Activity activity) {
        open(activity, new Intent("miui.intent.action.HIDDEN_APPS_CONFIG_ACTIVITY")
                .putExtra("package_name", activity.getPackageName())
                .putExtra("package_label", activity.getApplicationInfo().loadLabel(activity.getPackageManager())
                        .toString()));
    }

    static void openAutoStart(Activity activity) {
        open(activity, new Intent("miui.intent.action.OP_AUTO_START"));
    }

    private static void open(Activity activity, Intent vendorPage) {
        if (xiaomi()) {
            try {
                activity.startActivity(vendorPage);
                return;
            } catch (ActivityNotFoundException | SecurityException error) {
                // This system version has no such page. App details leads to the same settings.
            }
        }
        activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", activity.getPackageName(), null)));
    }
}
