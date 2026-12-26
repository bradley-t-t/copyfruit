package services.transport;

import constants.transport.TransportConstants;

import java.io.DataOutputStream;
import java.io.IOException;
import java.util.concurrent.locks.ReentrantLock;

/// Keeps the messages on one connection whole and in turn, and gives a sign of life when there is
/// nothing else to say.
final class WireService {
    /// What a message is, sent as its place in this list.
    enum Kind { HEARTBEAT, CLIP, RECEIVED }

    interface Message {
        void write(DataOutputStream output) throws IOException;
    }

    private final ChannelService channel;
    private final int interval;
    private final ReentrantLock writing = new ReentrantLock();
    private final Thread pulse = new Thread(this::beat, "heartbeat");
    private int owed;

    WireService(ChannelService channel, int silence) {
        this.channel = channel;
        this.interval = silence / TransportConstants.HEARTBEATS;
        pulse.setDaemon(true);
        pulse.start();
    }

    Kind next() throws IOException {
        int kind = channel.input().readUnsignedByte();
        if (kind >= Kind.values().length) throw new IOException("Unknown message");
        return Kind.values()[kind];
    }

    void write(Message message) throws IOException {
        writing.lock();
        try {
            message.write(channel.output());
        } finally {
            writing.unlock();
        }
    }

    /// Tells the other end that its copy is here. The heartbeat's thread sends it, because the one
    /// that reads must never wait for a write: with both ends sending, neither would read.
    synchronized void confirm() {
        owed++;
        notifyAll();
    }

    void close() {
        pulse.interrupt();
        try {
            channel.close();
        } catch (IOException e) {
            // It was already gone.
        }
    }

    private synchronized int awaitTurn() throws InterruptedException {
        if (owed == 0) wait(interval);
        int due = owed;
        owed = 0;
        return due;
    }

    private void beat() {
        try {
            while (true) {
                int due = awaitTurn();
                write(output -> {
                    if (due == 0) output.writeByte(Kind.HEARTBEAT.ordinal());
                    for (int i = 0; i < due; i++) output.writeByte(Kind.RECEIVED.ordinal());
                    output.flush();
                });
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            close();
        }
    }
}
