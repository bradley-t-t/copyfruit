package services.links;

import android.content.Context;
import android.os.Build;
import android.provider.Settings;
import constants.transport.TransportConstants;
import models.clips.Clip;
import models.pairings.Hello;
import models.pairings.Pairing;
import models.platforms.Platform;
import services.clipboards.ClipSyncService;
import services.clipboards.PhoneClipboardService;
import services.files.ReceivedFileService;
import services.logs.LogService;
import services.pairings.PairingGuestService;
import services.pairings.PairingService;
import services.status.StatusService;
import services.transport.ClipTransferService;
import services.transport.SessionService;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/// The one connection of this app, shared by its screens and the service that keeps it running.
public final class ConnectionService {
    /// The longest the connection may be silent, so a sleeping phone is woken only a few times an hour.
    private static final int SILENCE = TransportConstants.LONGEST_SILENCE;
    private static ConnectionService only;
    private final String name;
    private final LogService log;
    private final PairingService pairings;
    private final ReceivedFileService received;
    private final PhoneClipboardService clipboard;
    private final SessionService session;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private PhoneLinkService link;
    private boolean isOnNetwork;
    private boolean isAwake = true;

    private ConnectionService(Context context) {
        Path folder = context.getFilesDir().toPath();
        String given = Settings.Global.getString(context.getContentResolver(), Settings.Global.DEVICE_NAME);
        name = given == null || given.isBlank() ? Build.MODEL : given;
        log = new LogService(folder);
        pairings = new PairingService(folder);
        received = new ReceivedFileService(folder);
        clipboard = new PhoneClipboardService(context, received);
        ClipSyncService sync = new ClipSyncService(clipboard, log, false, Platform.ANDROID);
        sync.start();
        session = new SessionService(sync, new ClipTransferService(received), log, new StatusService(folder), () -> { });
    }

    public static synchronized ConnectionService of(Context context) {
        if (only == null) only = new ConnectionService(context.getApplicationContext());
        return only;
    }

    public ReceivedFileService received() {
        return received;
    }

    public boolean isPaired() {
        try {
            return pairings.load().isPresent();
        } catch (IOException | RuntimeException e) {
            log.write("the pairing cannot be read: " + e.getMessage());
            return false;
        }
    }

    public synchronized boolean isConnected() {
        return link != null && link.isConnected();
    }

    /// Whether the computer runs another version of Copyfruit, which this one cannot talk to.
    public synchronized boolean isOutdated() {
        return link != null && link.isOutdated();
    }

    /// Joins the group of the computer that shows this code. The address may be empty.
    public void join(String code, String address) throws PairingGuestService.PairingException, IOException {
        Pairing pairing = PairingGuestService.pair(code, address, name);
        synchronized (this) {
            pairings.save(pairing);
            if (link != null) link.stop();
            link = null;
        }
        start();
    }

    /// Does nothing when the phone is not paired or the connection already runs.
    public synchronized void start() throws IOException {
        if (link != null) return;
        Pairing pairing = pairings.load().orElse(null);
        if (pairing == null) return;
        link = new PhoneLinkService(pairing, pairings, session, log, new Hello(pairings.hello(name).id(), Platform.ANDROID, name, SILENCE), this::announce);
        link.setOnNetwork(isOnNetwork);
        link.setAwake(isAwake);
        link.start();
    }

    /// Makes sure of the connection before a copy is ready to go over it.
    public synchronized void prepare() {
        if (link != null) link.hurry();
    }

    /// Sends a copy to the other devices. Returns false when there is no connection, and then it
    /// goes out if one comes up within two minutes.
    public boolean send(Clip clip) throws InterruptedException {
        PhoneLinkService current;
        synchronized (this) {
            current = link;
        }
        if (current != null) current.hurry();
        boolean isConnected = current != null && current.settle();
        clipboard.offer(clip);
        return isConnected;
    }

    public synchronized void setOnNetwork(boolean isOnNetwork) {
        this.isOnNetwork = isOnNetwork;
        if (link != null) link.setOnNetwork(isOnNetwork);
    }

    public synchronized void setAwake(boolean isAwake) {
        this.isAwake = isAwake;
        if (link != null) link.setAwake(isAwake);
    }

    /// Calls the listener from other threads when the connection comes up or goes away.
    public void listen(Runnable listener) {
        listeners.add(listener);
    }

    public void ignore(Runnable listener) {
        listeners.remove(listener);
    }

    private void announce() {
        listeners.forEach(Runnable::run);
    }
}
