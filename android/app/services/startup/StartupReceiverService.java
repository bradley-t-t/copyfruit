package services.startup;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import services.links.BackgroundService;
import services.links.ConnectionService;

/// Starts the connection again after the phone restarts or the app is updated.
public final class StartupReceiverService extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (ConnectionService.of(context).isPaired()) BackgroundService.start(context);
    }
}
