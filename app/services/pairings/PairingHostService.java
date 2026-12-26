package services.pairings;

import constants.transport.TransportConstants;
import models.pairings.Pairing;
import services.network.DiscoveryService;
import services.transport.ChannelService;
import utils.pairings.PasscodeUtility;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.function.Consumer;

/// Runs while a setup window shows a code, and gives the pairing to a device where that code is
/// typed. A device that is not the hub hands over the hub's address with it. A code is replaced after a few tries, so it cannot be guessed.
public final class PairingHostService implements AutoCloseable {
    public static final int TRIES = 5;
    private final Pairing pairing;
    private final Consumer<String> onCode;
    private final Consumer<String> onPaired;
    private final ServerSocket server;
    private final DatagramSocket finder;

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
    }

    private void answer(String name) {
        try {
            DiscoveryService.answer(finder, DiscoveryService.SETUP_KEY, name);
        } catch (IOException e) {
            // The window closed. A device can still be given this one's address by hand.
        }
    }

    /// Takes one device at a time, so tries cannot run side by side and outrun the limit.
    private void serve() {
        while (!server.isClosed()) {
            String code = PasscodeUtility.create();
            onCode.accept(code);
            for (int tries = 0; tries < TRIES && !server.isClosed(); tries++) {
                String device = pair(code);
                if (device == null) continue;
                onPaired.accept(device);
                break;
            }
        }
    }

    /// Returns the device's name, or null when it had another code or went away.
    private String pair(String code) {
        try (Socket socket = server.accept()) {
            socket.setSoTimeout(TransportConstants.CONNECT_TIMEOUT);
            byte[] key = PasscodeUtility.agree(socket, code, true);
            try (ChannelService channel = ChannelService.open(socket, key, true)) {
                String device = channel.input().readUTF();
                // Empty means the address the device has just connected to.
                channel.output().writeUTF(pairing.isHub() ? "" : pairing.host());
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
