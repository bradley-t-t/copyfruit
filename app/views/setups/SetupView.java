package views.setups;

import constants.setups.SetupConstants;
import models.platforms.Platform;
import services.pairings.PairingGuestService.PairingException;
import services.setups.SetupService;
import services.startup.LaunchService;
import services.status.StatusService.State;
import services.updates.UpdateService;
import utils.pairings.PasscodeUtility;
import views.setups.parts.LogoIcon;
import views.setups.parts.PageBuilder;
import views.setups.parts.PushButton;
import views.setups.parts.RoundField;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import javax.swing.plaf.FontUIResource;
import java.awt.BorderLayout;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

/// The setup window. It pairs this computer with other devices, then says whether they are connected and what to
/// do when they are not.
public final class SetupView {
    private enum Page { OFFER, CLOSED, JOIN, SEARCHING, BLOCKED, CONNECTED, FILES, OUTDATED, UNSUPPORTED, STARTING }

    /// Work that can fail and takes too long for the thread that draws the window.
    private interface Work {
        void run() throws Exception;
    }

    static {
        // Java spaces the letters of macOS's own font too widely, so a Mac gets the one before it.
        String system = System.getProperty("os.name");
        String name = system.startsWith("Mac") ? "Helvetica Neue" : system.startsWith("Windows") ? "Segoe UI" : "Inter";
        FontUIResource font = new FontUIResource(name, Font.PLAIN, 13);
        for (String piece : List.of("Label.font", "Button.font", "TextField.font")) UIManager.put(piece, font);
    }

    private final SetupService setup;
    private final JFrame frame = new JFrame("Copyfruit");
    private final JPanel body = new JPanel(new BorderLayout());
    private final JLabel status = new JLabel();
    private final JPanel footer = new JPanel(new BorderLayout());
    private final JTextField code = new RoundField(SetupConstants.PAPER, SetupConstants.QUIET, 10, 12);
    private final JTextField address = new RoundField(SetupConstants.PAPER, SetupConstants.QUIET, 10, 12);
    private Page page;
    private String offered = "";
    private String problem = "";
    private boolean isAddressShown;
    private boolean isBusy;
    /// Set by a button that leads away from the page the connection would choose, otherwise null.
    private Page asked;

    public SetupView(SetupService setup) {
        this.setup = setup;
    }

    public void open() {
        SwingUtilities.invokeLater(() -> {
            draw();
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
            new Timer(SetupConstants.REFRESH, event -> refresh()).start();
        });
        work(setup::start);
    }

    /// Draws the page the connection calls for and returns what the window holds, before it is on the
    /// screen.
    public JComponent draw() {
        build();
        refresh();
        Thread.ofVirtual().start(this::checkForUpdate);
        return (JComponent) frame.getContentPane();
    }

    private void build() {
        JPanel content = new JPanel(new BorderLayout(0, 24));
        content.setBackground(SetupConstants.PAPER);
        content.setBorder(BorderFactory.createEmptyBorder(26, SetupConstants.MARGIN, 18, SetupConstants.MARGIN));
        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        JLabel name = new JLabel("Copyfruit", new LogoIcon(30), JLabel.LEFT);
        name.setIconTextGap(10);
        name.setFont(name.getFont().deriveFont(Font.BOLD, 16f));
        name.setForeground(SetupConstants.INK);
        status.setFont(status.getFont().deriveFont(Font.BOLD, 13f));
        header.add(name, BorderLayout.WEST);
        header.add(status, BorderLayout.EAST);
        body.setOpaque(false);
        footer.setOpaque(false);
        footer.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, SetupConstants.LINE), BorderFactory.createEmptyBorder(10, 0, 0, 0)));
        showFooter(Optional.empty());
        content.add(header, BorderLayout.NORTH);
        content.add(body, BorderLayout.CENTER);
        content.add(footer, BorderLayout.SOUTH);
        content.setFocusable(true);
        frame.setContentPane(content);
        frame.setIconImages(IntStream.of(16, 32, 48, 256).mapToObj(size -> new LogoIcon(size).image()).toList());
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setResizable(false);
        code.addActionListener(event -> join());
        address.addActionListener(event -> join());
    }

    private Page wanted() {
        Page wanted = connectionPage();
        try {
            return wanted == Page.OFFER && setup.isClosed() ? Page.CLOSED : wanted;
        } catch (IOException e) {
            return wanted;
        }
    }

    private Page connectionPage() {
        if (setup.areFilesRefused()) return Page.FILES;
        State state = setup.state();
        if (state == State.NO_CLIPBOARD) return Page.UNSUPPORTED;
        if (asked != null) return asked;
        try {
            if (!setup.isPaired()) return setup.isGuest() ? Page.JOIN : Page.STARTING;
            return switch (state) {
                case CONNECTED -> Page.CONNECTED;
                case NO_NETWORK -> Page.BLOCKED;
                case OUTDATED -> Page.OUTDATED;
                case NO_CLIPBOARD -> Page.UNSUPPORTED;
                case WAITING -> setup.isHub() ? Page.OFFER : Page.SEARCHING;
                case STARTING -> Page.STARTING;
            };
        } catch (IOException e) {
            return Page.JOIN;
        }
    }

    private void refresh() {
        Page wanted = wanted();
        showStatus(wanted);
        if (wanted == page) return;
        if (page == Page.OFFER) work(setup::stopPairing);
        page = wanted;
        problem = "";
        if (page == Page.OFFER) {
            offered = "";
            work(() -> setup.offerPairing(this::showCode, device -> SwingUtilities.invokeLater(() -> asked = null)));
        }
        drawPage();
    }

    private void showCode(String fresh) {
        SwingUtilities.invokeLater(() -> {
            offered = PasscodeUtility.spaced(fresh);
            if (page == Page.OFFER) drawPage();
        });
    }

    private void drawPage() {
        PageBuilder builder = new PageBuilder();
        switch (page) {
            case OFFER -> offer(builder);
            case CLOSED -> builder.title("Allow other devices")
                    .text("Windows keeps other devices from connecting to this PC until an administrator allows it. Without one, show the code on another computer instead.")
                    .buttons(button("Allow", true, () -> work(() -> {
                        setup.allowDevices();
                        showOffer();
                    })), setup.state() == State.CONNECTED
                            ? button("Back", false, () -> asked = null)
                            : button("Type a Code Instead", false, () -> asked = Page.JOIN));
            case JOIN -> join(builder);
            case SEARCHING -> builder.title("Looking for your devices")
                    .text("Check that the computer this one was connected to is on and signed in, and that both are online.")
                    .buttons(button("Type a New Code", false, () -> asked = Page.JOIN));
            case BLOCKED -> blocked(builder);
            case OUTDATED -> builder.title("Update Copyfruit")
                    .text("Your devices have different versions of Copyfruit. Open it on each one and update it.")
                    .buttons(button("Type a New Code", false, () -> asked = Page.JOIN));
            case UNSUPPORTED -> builder.title("This desktop is not supported")
                    .text("It keeps its clipboard from programs in the background. GNOME, KDE Plasma, Sway and Hyprland work, and so does any desktop in an X11 session.");
            case FILES -> builder.title("Allow files from your iPhone")
                    .text("To paste files from your iPhone or another Mac, Copyfruit needs a permission called Full Disk Access. Turn on Copyfruit in System Settings, choose Done here, then copy the file again.")
                    .buttons(button("Open System Settings", true, () -> browse(SetupConstants.FILE_SETTINGS)),
                            button("Done", false, () -> work(setup::retryFiles)));
            case CONNECTED -> builder.title("Your clipboard is shared")
                    .text("Copy text, an image or a file on one device, then paste it on another. You can close this window.")
                    .buttons(button("Connect Another Device", false, () -> asked = Page.OFFER));
            case STARTING -> builder.title("Starting Copyfruit").text("This takes a few seconds.");
        }
        if (!problem.isEmpty()) builder.problem(problem);
        body.removeAll();
        body.add(builder.page(), BorderLayout.NORTH);
        frame.pack();
        frame.setSize(new Dimension(SetupConstants.WIDTH, frame.getHeight()));
        frame.revalidate();
        frame.repaint();
        // Without this the last link in the window takes the focus and looks selected.
        frame.getContentPane().requestFocusInWindow();
        if (page == Page.JOIN && !isBusy) (isAddressShown && address.getText().isBlank() ? address : code).requestFocusInWindow();
    }

    private void blocked(PageBuilder builder) {
        builder.title("No network access");
        if (setup.platform() == Platform.MAC) {
            builder.text("Check that this Mac is on your network. Then open Local Network in System Settings and turn on Copyfruit.")
                    .buttons(button("Open System Settings", true, () -> browse(SetupConstants.NETWORK_SETTINGS)));
        } else {
            builder.text("Check that this computer is on your network.");
        }
    }

    private void offer(PageBuilder builder) {
        builder.title("Connect a device")
                .text("Open Copyfruit on the other device and type this code.")
                .code(offered.isEmpty() ? " " : offered);
        try {
            builder.note("If it asks for this computer's address, it is " + setup.address() + ".");
        } catch (IOException e) {
            builder.problem("This computer is not on a network.");
        }
        builder.buttons(setup.state() == State.CONNECTED
                        ? button("Back", false, () -> asked = null)
                        : button("Get Copyfruit", false, () -> browse(SetupConstants.GUIDE)),
                button("Type a Code Instead", false, () -> asked = Page.JOIN));
    }

    private void join(PageBuilder builder) {
        builder.title("Connect this computer")
                .text("Open Copyfruit on the other device and type the code it shows.")
                .field(code, "Code", 22f);
        if (isAddressShown) builder.field(address, "Address", 15f);
        code.setEditable(!isBusy);
        address.setEditable(!isBusy);
        builder.buttons(button(isBusy ? "Connecting..." : "Connect", true, this::join),
                button("Show a Code Instead", false, this::host));
    }

    private void host() {
        if (isBusy) return;
        work(() -> {
            if (setup.isClosed()) {
                SwingUtilities.invokeLater(() -> {
                    asked = Page.OFFER;
                    refresh();
                });
                return;
            }
            setup.becomeHost();
            showOffer();
        });
    }

    private void showOffer() {
        SwingUtilities.invokeLater(() -> {
            asked = setup.state() == State.CONNECTED ? Page.OFFER : null;
            refresh();
        });
    }

    private void join() {
        if (isBusy) return;
        String digits = PasscodeUtility.parse(code.getText());
        if (digits == null) {
            problem = "Type every digit of the code.";
            drawPage();
            return;
        }
        String typed = address.getText();
        isBusy = true;
        problem = "";
        drawPage();
        Thread.ofVirtual().start(() -> {
            String found = "";
            try {
                setup.join(digits, typed);
            } catch (PairingException e) {
                found = explain(e);
            } catch (Exception e) {
                found = e.getMessage();
            }
            String result = found;
            SwingUtilities.invokeLater(() -> {
                isBusy = false;
                if (result.isEmpty()) {
                    asked = null;
                    code.setText("");
                }
                refresh();
                problem = result;
                drawPage();
            });
        });
    }

    private String explain(PairingException e) {
        return switch (e.problem()) {
            case WRONG_CODE -> "That code does not match. Type the one the other device shows now.";
            case NO_DEVICE -> {
                isAddressShown = true;
                yield "No device answered. Check that Copyfruit shows a code on the other device and that both are online. On the same network, you can also type the address it shows.";
            }
            case UNREACHABLE -> {
                isAddressShown = true;
                yield "The other device did not answer. Check the address, and that Copyfruit is open there and shows a code.";
            }
            case OUTDATED -> "The other device has a different version of Copyfruit. Update both, then try again.";
            case NO_NETWORK -> setup.platform() != Platform.MAC ? "Copyfruit cannot reach your network. Check that this computer is on it, then try again."
                    : "Copyfruit cannot reach your network. If macOS asks, choose Allow. Otherwise turn on Copyfruit in System Settings > Privacy & Security > Local Network, then try again.";
        };
    }

    private void showStatus(Page page) {
        boolean isConnected = page == Page.CONNECTED || setup.state() == State.CONNECTED;
        boolean isBad = page == Page.BLOCKED || page == Page.FILES || page == Page.OUTDATED || page == Page.UNSUPPORTED;
        status.setText(page == Page.FILES ? "Needs a permission" : isConnected ? "Connected" : "Not connected");
        status.setForeground(isBad ? SetupConstants.BAD : isConnected ? SetupConstants.GOOD : SetupConstants.QUIET);
    }

    private void checkForUpdate() {
        try {
            Optional<String> newer = setup.newer();
            if (newer.isPresent()) SwingUtilities.invokeLater(() -> showFooter(newer));
        } catch (IOException e) {
            // Offline, or GitHub is busy. The next time the window opens asks again.
        }
    }

    private void showFooter(Optional<String> newer) {
        footer.removeAll();
        JLabel version = new JLabel(newer.map(found -> "Version " + found + " is out").orElse(UpdateService.current().isEmpty() ? "" : "Version " + UpdateService.current()));
        version.setFont(version.getFont().deriveFont(newer.isPresent() ? Font.BOLD : Font.PLAIN, 12f));
        version.setForeground(newer.isPresent() ? SetupConstants.INK : SetupConstants.QUIET);
        JPanel links = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        links.setOpaque(false);
        newer.ifPresent(found -> links.add(link("Update", () -> {
            version.setText("Updating to " + found + "...");
            work(() -> UpdateService.install(found, setup.platform()));
        })));
        links.add(link("Setup Guide", () -> browse(SetupConstants.GUIDE)));
        footer.add(version, BorderLayout.WEST);
        footer.add(links, BorderLayout.EAST);
        footer.revalidate();
        footer.repaint();
    }

    private JButton button(String label, boolean isMain, Runnable action) {
        return new PushButton(label, isMain, () -> {
            action.run();
            refresh();
        });
    }

    private static JButton link(String label, Runnable action) {
        JButton link = new JButton(label);
        link.setFont(link.getFont().deriveFont(Font.BOLD, 12f));
        link.setForeground(SetupConstants.ACTION);
        link.setBorder(BorderFactory.createEmptyBorder(4, 14, 4, 2));
        link.setContentAreaFilled(false);
        link.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        link.addActionListener(event -> action.run());
        return link;
    }

    private void browse(String target) {
        work(() -> {
            switch (setup.platform()) {
                case WINDOWS -> Desktop.getDesktop().browse(URI.create(target));
                case MAC -> new ProcessBuilder("/usr/bin/open", target).start();
                default -> LaunchService.start(List.of("xdg-open", target));
            }
        });
    }

    private void work(Work work) {
        Thread.ofVirtual().start(() -> {
            try {
                work.run();
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> {
                    problem = e.getMessage() == null ? e.toString() : e.getMessage();
                    drawPage();
                });
            }
        });
    }
}
