package services.clipboards;

import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/// The clipboard of a Wayland desktop that opens it to clipboard managers, as KDE Plasma, Sway and
/// Hyprland do. The current protocol and the one it grew from differ only in their names.
final class WaylandSelectionService implements SelectionService {
    private static final String CURRENT = "ext_data_control_manager_v1";
    private static final String OLDER = "zwlr_data_control_manager_v1";
    private static final String SEAT = "wl_seat";
    /// Only desktops built on GNOME's window manager have this, and they open their clipboard to
    /// background programs through Xwayland instead.
    private static final String GNOME = "gtk_shell1";
    /// Marks what is offered here, so it is not taken for a new copy.
    private static final String OWN = "application/x-copyfruit";
    private static final int DISPLAY = 1;
    private static final int PATIENCE = 5_000;
    private final LinuxAPIService linux = new LinuxAPIService();
    private final WaylandConnectionService desktop;
    /// The names of the desktop's services, by what they do.
    private final Map<String, Integer> services = new HashMap<>();
    private final Map<Integer, Set<String>> offers = new HashMap<>();
    private int manager;
    private int device;
    private int current;
    private long revision;
    private boolean isEnded;

    /// The desktop has a clipboard for background programs, but behind Xwayland.
    static final class BehindXwaylandException extends IOException {
    }

    WaylandSelectionService(String path) throws IOException {
        desktop = new WaylandConnectionService(linux, path);
        desktop.start(this::end);
        try {
            int registry;
            synchronized (desktop) {
                registry = desktop.create(this::noteService);
                desktop.send(DISPLAY, 1, registry);
            }
            settle();
            String protocol = services.containsKey(CURRENT) ? CURRENT : OLDER;
            if (!services.containsKey(protocol) || !services.containsKey(SEAT)) {
                if (services.containsKey(GNOME)) throw new BehindXwaylandException();
                throw new ClosedDesktopException(this);
            }
            synchronized (desktop) {
                int seat = desktop.create(null);
                desktop.send(registry, 0, services.get(SEAT), SEAT, 1, seat);
                manager = desktop.create(null);
                desktop.send(registry, 0, services.get(protocol), protocol, 1, manager);
                device = desktop.create(this::noteDevice);
                desktop.send(manager, 1, device, seat);
            }
            settle();
        } catch (ClosedDesktopException e) {
            // Left open, so that the program can tell when the desktop ends.
            throw e;
        } catch (IOException | RuntimeException e) {
            desktop.close();
            throw e instanceof IOException problem ? problem : new IOException(e);
        }
    }

    /// Waits until the desktop has answered everything sent so far.
    private void settle() throws IOException {
        CountDownLatch done = new CountDownLatch(1);
        synchronized (desktop) {
            int answer = desktop.create((event, arguments) -> done.countDown());
            desktop.send(DISPLAY, 0, answer);
        }
        try {
            if (!done.await(PATIENCE, TimeUnit.MILLISECONDS)) throw new IOException("The desktop did not answer");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
    }

    private void noteService(int event, WaylandConnectionService.Arguments arguments) {
        if (event != 0) return;
        int name = arguments.number();
        services.putIfAbsent(arguments.text(), name);
    }

    private synchronized void noteDevice(int event, WaylandConnectionService.Arguments arguments) {
        switch (event) {
            case 0 -> {
                int offer = arguments.number();
                Set<String> types = new LinkedHashSet<>();
                offers.put(offer, types);
                desktop.listen(offer, (kind, type) -> addType(types, kind, type));
            }
            case 1 -> {
                drop(current);
                current = arguments.number();
                if (offers.getOrDefault(current, Set.of()).contains(OWN)) return;
                revision++;
                notifyAll();
            }
            // The text selected with the mouse, which is not a copy.
            case 3 -> drop(arguments.number());
            default -> throw new IllegalStateException("The desktop closed its clipboard");
        }
    }

    private synchronized void addType(Set<String> types, int event, WaylandConnectionService.Arguments arguments) {
        if (event == 0) types.add(arguments.text());
    }

    private void drop(int offer) {
        if (offers.remove(offer) == null) return;
        desktop.forget(offer);
        desktop.send(offer, 1);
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
    public synchronized Set<String> types() {
        return new LinkedHashSet<>(offers.getOrDefault(current, Set.of()));
    }

    @Override
    public byte[] read(String type) {
        int[] ends;
        try {
            ends = linux.pipe();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        try {
            try {
                synchronized (this) {
                    if (!offers.getOrDefault(current, Set.of()).contains(type)) return null;
                    desktop.sendWithFile(ends[1], current, 0, type);
                }
            } finally {
                // The other program holds its own copy of this end, and closing it there ends the read.
                linux.close(ends[1]);
            }
            return linux.readAll(ends[0], PATIENCE);
        } finally {
            linux.close(ends[0]);
        }
    }

    @Override
    public void offer(Map<String, byte[]> forms) {
        Map<String, byte[]> offered = new LinkedHashMap<>(forms);
        offered.put(OWN, new byte[0]);
        synchronized (desktop) {
            int[] source = new int[1];
            source[0] = desktop.create((event, arguments) -> {
                if (event == 0) {
                    byte[] data = offered.get(arguments.text());
                    hand(arguments.file(), data == null ? new byte[0] : data);
                } else {
                    // Another copy has taken its place.
                    desktop.forget(source[0]);
                    desktop.send(source[0], 1);
                }
            });
            desktop.send(manager, 0, source[0]);
            for (String type : offered.keySet()) desktop.send(source[0], 0, type);
            desktop.send(device, 0, source[0]);
        }
    }

    /// Writes on a thread of its own, because a program may be slow to read.
    private void hand(int file, byte[] data) {
        Thread writer = new Thread(() -> {
            linux.writeAll(file, data, PATIENCE);
            linux.close(file);
        }, "paste");
        writer.setDaemon(true);
        writer.start();
    }
}
