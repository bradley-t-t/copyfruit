package services.links;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.IBinder;
import android.os.PowerManager;
import io.github.bradleytt.copyfruit.R;
import services.logs.LogService;
import views.sends.SendView;
import views.setups.SetupView;

import java.io.IOException;

/// Keeps the app running, so copies arrive while it is closed. Android asks for a notification in
/// return, and that one carries the button that sends the clipboard.
public final class BackgroundService extends Service {
    private static final String CHANNEL = "connection";
    private static final int NOTIFICATION = 1;
    private final Runnable onChange = this::show;
    private final BroadcastReceiver power = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            connection.setAwake(getSystemService(PowerManager.class).isInteractive());
        }
    };
    private final ConnectivityManager.NetworkCallback network = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(Network network) {
            connection.setOnNetwork(true);
        }

        @Override
        public void onLost(Network network) {
            connection.setOnNetwork(false);
        }
    };
    private ConnectionService connection;

    public static void start(Context context) {
        context.startForegroundService(new Intent(context, BackgroundService.class));
    }

    @Override
    public void onCreate() {
        connection = ConnectionService.of(this);
        NotificationChannel channel = new NotificationChannel(CHANNEL, getString(R.string.channel), NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        startForeground(NOTIFICATION, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        connection.listen(onChange);
        IntentFilter changes = new IntentFilter(Intent.ACTION_SCREEN_ON);
        changes.addAction(Intent.ACTION_SCREEN_OFF);
        registerReceiver(power, changes, Context.RECEIVER_NOT_EXPORTED);
        connection.setAwake(getSystemService(PowerManager.class).isInteractive());
        getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(network);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        try {
            connection.start();
        } catch (IOException e) {
            new LogService(getFilesDir().toPath()).write("could not start: " + e.getMessage());
        }
        // Android drops a notification posted before the user allowed them, so each start posts it again.
        show();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        getSystemService(ConnectivityManager.class).unregisterNetworkCallback(network);
        unregisterReceiver(power);
        connection.ignore(onChange);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void show() {
        getSystemService(NotificationManager.class).notify(NOTIFICATION, notification());
    }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, SetupView.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent send = PendingIntent.getActivity(this, 1, SendView.sendingClipboard(this), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.mark)
                .setColor(getColor(R.color.logo_orange))
                .setContentTitle(getString(connection.isConnected() ? R.string.connected : R.string.not_connected))
                .setContentIntent(open)
                .setOngoing(true)
                .setShowWhen(false)
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(new Notification.Action.Builder(null, getString(R.string.send_clipboard), send).build())
                .build();
    }
}
