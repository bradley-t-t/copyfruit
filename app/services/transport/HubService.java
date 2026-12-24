package services.transport;

import constants.transport.TransportConstants;
import models.pairings.Pairing;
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
    private final Pairing pairing;
    private final SessionService session;
    private final LogService log;
    private final Semaphore seat = new Semaphore(1);
    private final Set<ChannelService> helpers = ConcurrentHashMap.newKeySet();

    public HubService(Pairing pairing, SessionService session, LogService log) {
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
            if (seat.tryAcquire()) {
                carry(channel, name);
            } else {
                help(channel, name);
            }
        } catch (IOException e) {
            log.write("lost " + name + ": " + e.getMessage());
        }
    }

    /// Tells a Mac whether it carries every copy or sends only its own files.
    private void greet(ChannelService channel, String name, boolean isSeated) throws IOException {
        channel.output().writeBoolean(isSeated);
        channel.output().flush();
        log.write("connected to " + name + (isSeated ? "" : " for its files"));
    }

    private void carry(ChannelService channel, String name) throws IOException {
        try {
            greet(channel, name, true);
            session.carry(channel);
        } finally {
            seat.release();
            Thread.ofVirtual().start(this::offerSeat);
        }
    }

    private void help(ChannelService channel, String name) throws IOException {
        helpers.add(channel);
        try {
            greet(channel, name, false);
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
