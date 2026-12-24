package services.transport;

import constants.transport.TransportConstants;
import models.pairings.PairingModel;
import services.logs.LogService;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/// Runs on the Windows PC and waits for paired Macs. One Mac carries every copy, because Apple
/// passes them on from there. Any other sends only its own files, and one of them takes over when
/// the first stays away.
public final class HubService {
    private final PairingModel pairing;
    private final SessionService session;
    private final LogService log;
    private final Semaphore seat = new Semaphore(1);
    private final Set<ChannelService> helpers = ConcurrentHashMap.newKeySet();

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
            log.write("connected to " + name + (isSeated ? "" : " for its files"));
            if (isSeated) {
                carry(channel);
            } else {
                help(channel);
            }
        } catch (IOException e) {
            log.write("lost " + name + ": " + e.getMessage());
        }
    }

    private void carry(ChannelService channel) throws IOException {
        try {
            session.carry(channel);
        } finally {
            seat.release();
            Thread.ofVirtual().start(this::offerSeat);
        }
    }

    private void help(ChannelService channel) throws IOException {
        helpers.add(channel);
        try {
            session.receive(channel);
        } finally {
            helpers.remove(channel);
        }
    }

    /// Gives the first Mac time to return, then drops the others so that they join again and one
    /// of them takes the seat.
    private void offerSeat() {
        try {
            Thread.sleep(TransportConstants.SILENCE_LIMIT);
        } catch (InterruptedException e) {
            return;
        }
        if (seat.availablePermits() == 0) return;
        for (ChannelService helper : helpers) {
            try {
                helper.close();
            } catch (IOException e) {
                log.write("could not drop a Mac: " + e.getMessage());
            }
        }
    }
}
