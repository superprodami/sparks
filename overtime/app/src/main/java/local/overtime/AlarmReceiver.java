package local.overtime;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import androidx.work.Operation;

/** Runs when an alarm fires, and restores the alarms after a reboot, an update or a clock change. */
public final class AlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Operation refresh = ReminderWorker.ensureScheduled(context.getApplicationContext(), false);
        if (refresh != null) {
            // Keep the process alive until the work request is stored.
            PendingResult pending = goAsync();
            refresh.getResult().addListener(pending::finish, Runnable::run);
        }
    }
}
