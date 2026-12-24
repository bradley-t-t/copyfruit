package services.transport;

import models.pairings.PairingModel;
import services.logs.LogService;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.Semaphore;

/// Runs on the Windows PC and waits for a paired Mac. One Mac carries copies at a time, because
/// Apple passes them on from there; a second one waits its turn and takes over if the first leaves.
public final class HubService {
    private final PairingModel pairing;
    private final SessionService session;
    private final LogService log;
    private final Semaphore seat = new Semaphore(1);

    public HubService(PairingModel pairing, SessionService session, LogService log) {
        this.pairing = pairing;
        this.session = session;
        this.log = log;
    }

    public void run() throws IOException {
        try (ServerSocket server = new ServerSocket(pairing.port())) {
            log.write("waiting for a Mac on port " + pairing.port());
            while (true) {
                Socket socket = server.accept();
                Thread.ofVirtual().start(() -> serve(socket));
            }
        }
    }

    private void serve(Socket socket) {
        String name = socket.getInetAddress().getHostAddress();
        try (socket; ChannelService channel = ChannelService.open(socket, pairing.secret(), true)) {
            boolean isSeated = seat.tryAcquire();
            channel.output().writeBoolean(isSeated);
            channel.output().flush();
            if (!isSeated) return;
            try {
                log.write("connected to " + name);
                session.run(channel);
            } finally {
                seat.release();
            }
        } catch (IOException e) {
            log.write("lost " + name + ": " + e.getMessage());
        }
    }
}
