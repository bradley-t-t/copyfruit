package services.clipboards;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static services.clipboards.X11ConnectionService.request;

/// The clipboard of an X11 desktop. GNOME on Wayland shares its clipboard this way too, through
/// Xwayland, and it is the only one that lets a program in the background use it.
final class X11SelectionService implements SelectionService {
    private static final int PROPERTY_NOTIFY = 28;
    private static final int SELECTION_CLEAR = 29;
    private static final int SELECTION_REQUEST = 30;
    private static final int SELECTION_NOTIFY = 31;
    private static final int PROPERTY_CHANGES = 0x400000;
    private static final int ATOM = 4;
    private static final int INTEGER = 19;
    private static final int INPUT_ONLY = 2;
    /// A larger form goes in parts, since the server limits the size of one request.
    private static final int PART = 128 * 1024;
    private static final int STEP_TIME = 5;
    /// Each read uses the next of these, so a late answer to one is not taken for the next.
    private static final int SLOTS = 16;
    private final X11ConnectionService server;
    private final int window;
    private final int clipboard;
    private final int targets;
    private final int timestamp;
    private final int incremental;
    private final int[] slots = new int[SLOTS];
    private final int ownerChange;
    private final BlockingQueue<ByteBuffer> answers = new LinkedBlockingQueue<>();
    /// Large forms on their way out, by the window and property they go to.
    private final Map<Long, Outgoing> outgoing = new LinkedHashMap<>();
    private int slot;
    private long revision;
    private boolean isEnded;
    private int offeredAt;
    private Map<Integer, byte[]> offered = Map.of();

    private static final class Outgoing {
        private final int type;
        private final byte[] data;
        private int sent;

        private Outgoing(int type, byte[] data) {
            this.type = type;
            this.data = data;
        }
    }

    X11SelectionService(String display) throws IOException {
        server = new X11ConnectionService(display);
        window = server.firstId();
        server.start(this::handle, this::end);
        try {
            server.send(request(1, 0, 36).putInt(window).putInt(server.root()).putInt(0).putShort((short) 1).putShort((short) 1)
                    .putShort((short) 0).putShort((short) INPUT_ONLY).putInt(0).putInt(0x800).putInt(PROPERTY_CHANGES));
            clipboard = server.atom("CLIPBOARD");
            targets = server.atom("TARGETS");
            timestamp = server.atom("TIMESTAMP");
            incremental = server.atom("INCR");
            for (int i = 0; i < SLOTS; i++) slots[i] = server.atom("COPYFRUIT_" + i);
            byte[] name = "XFIXES".getBytes(StandardCharsets.US_ASCII);
            ByteBuffer extension = server.ask(request(98, 0, 8 + name.length).putShort((short) name.length).putShort((short) 0).put(name));
            if (extension.get(8) == 0) throw new IOException("The X server does not announce copies");
            int fixes = Byte.toUnsignedInt(extension.get(9));
            ownerChange = Byte.toUnsignedInt(extension.get(10));
            server.ask(request(fixes, 0, 12).putInt(5).putInt(0));
            server.send(request(fixes, 2, 16).putInt(window).putInt(clipboard).putInt(7));
        } catch (IOException | RuntimeException e) {
            server.close();
            throw e instanceof IOException problem ? problem : new IOException(e);
        }
    }

    @Override
    public synchronized long revision() {
        if (isEnded) throw new IllegalStateException("The desktop has gone away");
        return revision;
    }

    @Override
    public synchronized void awaitChange(long known) throws InterruptedException {
        while (revision == known || isEnded) wait();
    }

    @Override
    public synchronized void awaitEnd() throws InterruptedException {
        while (!isEnded) wait();
    }

    private synchronized void end() {
        isEnded = true;
        notifyAll();
    }

    @Override
    public Set<String> types() {
        byte[] list = read("TARGETS");
        Set<String> names = new LinkedHashSet<>();
        if (list == null) return names;
        ByteBuffer atoms = ByteBuffer.wrap(list).order(ByteOrder.LITTLE_ENDIAN);
        while (atoms.remaining() >= 4) {
            int atom = atoms.getInt();
            if (atom != 0) names.add(server.name(atom));
        }
        return names;
    }

    @Override
    public byte[] read(String type) {
        int target = server.atom(type);
        synchronized (answers) {
            slot = (slot + 1) % SLOTS;
            int property = slots[slot];
            answers.clear();
            server.send(request(24, 0, 24).putInt(window).putInt(clipboard).putInt(target).putInt(property).putInt(0));
            ByteBuffer answer = await(SELECTION_NOTIFY, property, target);
            if (answer == null || answer.getInt(20) == 0) return null;
            ByteBuffer first = take(property);
            if (first.getInt(8) != incremental) return value(first);
            ByteArrayOutputStream whole = new ByteArrayOutputStream();
            while (await(PROPERTY_NOTIFY, property, target) != null) {
                byte[] part = value(take(property));
                if (part.length == 0) return whole.toByteArray();
                whole.writeBytes(part);
            }
            return null;
        }
    }

    /// Waits for the answer to a read, or for the next part of one. Returns null when the program
    /// that holds the copy does not give it in time.
    private ByteBuffer await(int kind, int property, int target) {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(STEP_TIME);
        try {
            while (true) {
                ByteBuffer event = answers.poll(end - System.nanoTime(), TimeUnit.NANOSECONDS);
                if (event == null) return null;
                if ((event.get(0) & 0x7F) != kind) continue;
                if (kind == PROPERTY_NOTIFY && event.getInt(8) == property) return event;
                int answered = event.getInt(20);
                if (kind == SELECTION_NOTIFY && event.getInt(16) == target && (answered == property || answered == 0)) return event;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    /// Reads a property whole and deletes it, which asks for the next part of a large form.
    private ByteBuffer take(int property) {
        return server.ask(request(20, 1, 24).putInt(window).putInt(property).putInt(0).putInt(0).putInt(0x1FFFFFFF));
    }

    private static byte[] value(ByteBuffer property) {
        byte[] value = new byte[property.getInt(16) * (property.get(1) & 0xFF) / 8];
        property.get(32, value);
        return value;
    }

    @Override
    public void offer(Map<String, byte[]> forms) {
        Map<Integer, byte[]> known = new LinkedHashMap<>();
        forms.forEach((type, data) -> known.put(server.atom(type), data));
        synchronized (this) {
            offered = known;
        }
        server.send(request(22, 0, 16).putInt(window).putInt(clipboard).putInt(0));
        int owner = server.ask(request(23, 0, 8).putInt(clipboard)).getInt(8);
        if (owner != window) throw new IllegalStateException("The desktop refused the copy");
    }

    /// Runs on the connection's own thread, so it must never ask the server for a reply.
    private void handle(ByteBuffer event) {
        int kind = event.get(0) & 0x7F;
        try {
            if (kind == ownerChange) noteOwner(event.getInt(8), event.getInt(16));
            else if (kind == SELECTION_NOTIFY) answers.add(event);
            else if (kind == SELECTION_REQUEST) serve(event);
            else if (kind == SELECTION_CLEAR) forget();
            else if (kind == PROPERTY_NOTIFY) {
                boolean isDeleted = event.get(16) == 1;
                if (event.getInt(4) != window && isDeleted) sendPart(event.getInt(4), event.getInt(8));
                else if (event.getInt(4) == window && !isDeleted) answers.add(event);
            }
        } catch (IllegalStateException e) {
            // The connection dropped, which the reading side reports.
        }
    }

    private synchronized void noteOwner(int owner, int time) {
        if (owner == window) {
            offeredAt = time;
            return;
        }
        revision++;
        notifyAll();
    }

    private synchronized void forget() {
        offered = Map.of();
    }

    private synchronized void serve(ByteBuffer event) {
        int requestor = event.getInt(12);
        int target = event.getInt(20);
        // Old programs leave the property out and expect the target's name to be used.
        int property = event.getInt(24) == 0 ? target : event.getInt(24);
        byte[] data = offered.get(target);
        if (offered.isEmpty()) {
            property = 0;
        } else if (target == targets) {
            ByteBuffer list = ByteBuffer.allocate(4 * (offered.size() + 2)).order(ByteOrder.LITTLE_ENDIAN).putInt(targets).putInt(timestamp);
            offered.keySet().forEach(list::putInt);
            put(requestor, property, ATOM, 32, list.array());
        } else if (target == timestamp) {
            put(requestor, property, INTEGER, 32, number(offeredAt));
        } else if (data == null) {
            property = 0;
        } else if (data.length <= PART) {
            put(requestor, property, target, 8, data);
        } else {
            server.send(request(2, 0, 16).putInt(requestor).putInt(0x800).putInt(PROPERTY_CHANGES));
            outgoing.put(key(requestor, property), new Outgoing(target, data));
            put(requestor, property, incremental, 32, number(data.length));
        }
        server.send(request(25, 0, 44).putInt(requestor).putInt(0)
                .put((byte) SELECTION_NOTIFY).put((byte) 0).putShort((short) 0).putInt(event.getInt(4))
                .putInt(requestor).putInt(event.getInt(16)).putInt(target).putInt(property));
    }

    /// The other program deletes each part when it has read it. An empty part ends the form.
    private synchronized void sendPart(int requestor, int property) {
        Outgoing form = outgoing.get(key(requestor, property));
        if (form == null) return;
        int size = Math.min(PART, form.data.length - form.sent);
        byte[] part = new byte[size];
        System.arraycopy(form.data, form.sent, part, 0, size);
        put(requestor, property, form.type, 8, part);
        form.sent += size;
        if (size == 0) outgoing.remove(key(requestor, property));
    }

    private void put(int target, int property, int type, int bits, byte[] data) {
        server.send(request(18, 0, 24 + data.length).putInt(target).putInt(property).putInt(type)
                .put((byte) bits).put(new byte[3]).putInt(data.length * 8 / bits).put(data));
    }

    private static byte[] number(int value) {
        return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array();
    }

    private static long key(int requestor, int property) {
        return (long) requestor << 32 | Integer.toUnsignedLong(property);
    }
}
