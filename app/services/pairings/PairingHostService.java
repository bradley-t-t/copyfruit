package services.pairings;

import constants.transport.RelayConstants;
import constants.transport.TransportConstants;
import models.pairings.Pairing;
import services.network.DiscoveryService;
import services.relays.RelayService;
import services.transport.ChannelService;
import utils.pairings.PasscodeUtility;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Optional;
import java.util.function.Consumer;

/// Runs while a setup window shows a code, and gives the pairing to a device where that code is
/// typed, on this network or through the relay. A device that is not the hub hands over the hub's
/// address with it. A code is replaced after a few tries, so it cannot be guessed.
public final class PairingHostService implements AutoCloseable {
    public static final int TRIES = 5;
    /// Anyone on the internet can try a code through the relay, so it closes for good after this many
    /// wrong ones. The window then shows a code for this network alone.
    private static final int RELAYED_TRIES = 15;
    private static final int ROOM_ATTEMPTS = 5;
    /// How long the first code may wait for the relay, in milliseconds, so that it does not change while it is read.
    private static final int ROOM_WAIT = 4_000;
    private final Pairing pairing;
    private final Consumer<String> onCode;
    private final Consumer<String> onPaired;
    private final ServerSocket server;
    private final DatagramSocket finder;
    private String code = PasscodeUtility.create();
    private int tries;
    private int relayedTries;
    private String room = "";
    private RelayService.Host relay;
    private boolean isShown;
    private boolean isClosed;

    /// Calls onCode with each new code and onPaired with the name of each device that joins, both from
    /// other threads.
    public PairingHostService(Pairing pairing, String name, Consumer<String> onCode, Consumer<String> onPaired) throws IOException {
        this.pairing = pairing;
        this.onCode = onCode;
        this.onPaired = onPaired;
        this.server = new ServerSocket(TransportConstants.PAIRING_PORT);
        try {
            this.finder = new DatagramSocket(TransportConstants.PAIRING_PORT);
        } catch (IOException e) {
            server.close();
            throw e;
        }
        start("pairing answers", () -> answer(name));
        start("pairing", this::serve);
        start("pairing relay", this::serveAway);
        start("pairing code", this::showInTime);
    }

    private static void start(String name, Runnable work) {
        Thread thread = new Thread(work, name);
        thread.setDaemon(true);
        thread.start();
    }

    @Override
    public void close() throws IOException {
        finder.close();
        server.close();
        synchronized (onCode) {
            isClosed = true;
            if (relay != null) relay.close();
        }
    }

    private void answer(String name) {
        try {
            DiscoveryService.answer(finder, DiscoveryService.SETUP_KEY, name);
        } catch (IOException e) {
            // The window closed. A device can still be given this one's address by hand.
        }
    }

    private void showInTime() {
        try {
            Thread.sleep(ROOM_WAIT);
        } catch (InterruptedException e) {
            return;
        }
        synchronized (onCode) {
            if (!isShown) show();
        }
    }

    /// Call with onCode locked.
    private void show() {
        isShown = true;
        if (!isClosed) onCode.accept(room + code);
    }

    private void serve() {
        while (!server.isClosed()) {
            try (Socket socket = server.accept()) {
                pair(socket, false);
            } catch (IOException e) {
                // The device went away, or the window closed.
            }
        }
    }

    /// Waits at the relay until the window closes, and comes back when the connection drops.
    private void serveAway() {
        while (true) {
            try (RelayService.Host host = openRoom()) {
                if (host == null) return;
                while (true) {
                    String ticket = host.next();
                    try (Socket socket = host.answer(ticket)) {
                        pair(socket, true);
                    } catch (IOException e) {
                        // That device went away. The next one may still come.
                    }
                }
            } catch (IOException e) {
                leaveRoom();
            }
            try {
                Thread.sleep(TransportConstants.SEARCH_INTERVAL);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /// Takes a room no other window has. Returns null when this window should have none.
    private RelayService.Host openRoom() throws IOException {
        for (int attempt = 0; attempt < ROOM_ATTEMPTS; attempt++) {
            String digits = PasscodeUtility.createRoom();
            synchronized (onCode) {
                if (isClosed || relayedTries >= RELAYED_TRIES) return null;
            }
            Optional<RelayService.Host> found = RelayService.hostNew(RelayService.codeRoom(digits));
            if (found.isEmpty()) continue;
            synchronized (onCode) {
                if (isClosed) {
                    found.get().close();
                    return null;
                }
                relay = found.get();
                room = digits;
                show();
            }
            return found.get();
        }
        throw new IOException("No free room");
    }

    private void leaveRoom() {
        synchronized (onCode) {
            relay = null;
            if (room.isEmpty()) return;
            room = "";
            show();
        }
    }

    /// Takes one device at a time, so tries cannot run side by side and outrun the limit.
    private synchronized void pair(Socket socket, boolean isRelayed) {
        String device = hand(socket, isRelayed);
        boolean isSpent = device != null || ++tries >= TRIES;
        if (isSpent) tries = 0;
        synchronized (onCode) {
            if (isSpent) code = PasscodeUtility.create();
            if (isRelayed && device == null && ++relayedTries >= RELAYED_TRIES && relay != null) relay.close();
            if (isSpent) show();
        }
        if (device != null) onPaired.accept(device);
    }

    /// Returns the device's name, or null when it had another code or went away.
    private String hand(Socket socket, boolean isRelayed) {
        try {
            socket.setSoTimeout(isRelayed ? RelayConstants.CONNECT_TIMEOUT : TransportConstants.CONNECT_TIMEOUT);
            byte[] key = PasscodeUtility.agree(socket, code, true);
            try (ChannelService channel = ChannelService.open(socket, key, true)) {
                String device = channel.input().readUTF();
                // Empty means the address the device has just connected to, which the relay's is not.
                channel.output().writeUTF(pairing.isHub() && !isRelayed ? "" : pairing.host());
                channel.output().writeInt(pairing.port());
                channel.output().write(pairing.secret());
                channel.output().flush();
                return channel.input().readBoolean() ? device : null;
            }
        } catch (IOException e) {
            return null;
        }
    }
}
