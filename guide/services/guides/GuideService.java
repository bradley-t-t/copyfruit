package services.guides;

import constants.transport.RelayConstants;
import constants.transport.TransportConstants;
import models.platforms.Platform;
import services.pairings.PairingGuestService.Problem;
import services.pairings.PairingHostService;
import services.setups.SampleSetupService;
import services.setups.SampleSetupService.Situation;
import services.status.StatusService.State;
import services.updates.UpdateService;
import utils.pairings.PasscodeUtility;
import views.setups.SetupView;

import javax.imageio.ImageIO;
import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/// Fills docs/index.html with pictures of the real window and values from the code, and refuses a
/// guide that names a button, a message or a download the program does not have.
public final class GuideService {
    private static final Situation OFFER = new Situation("A computer shows a code", Platform.WINDOWS, true, true, false, State.WAITING, false, false, null);
    private static final Situation JOIN = new Situation("A computer asks for a code", Platform.MAC, false, false, false, State.WAITING, false, false, null);
    private static final List<Situation> SITUATIONS = Stream.of(Stream.of(OFFER, JOIN,
            new Situation("A Windows PC keeps other devices out", Platform.WINDOWS, true, true, true, State.WAITING, false, false, null),
            new Situation("The clipboard is shared", Platform.WINDOWS, true, true, false, State.CONNECTED, false, false, null),
            new Situation("Copyfruit is starting", Platform.WINDOWS, true, true, false, State.STARTING, false, false, null),
            new Situation("A computer looks for the first one", Platform.LINUX, true, false, false, State.WAITING, false, false, null),
            new Situation("The other device has another version", Platform.LINUX, true, false, false, State.OUTDATED, false, false, null),
            new Situation("The Mac has no network access", Platform.MAC, true, false, false, State.NO_NETWORK, false, false, null),
            new Situation("Another computer has no network access", Platform.LINUX, true, false, false, State.NO_NETWORK, false, false, null),
            new Situation("The Mac may not open a file", Platform.MAC, true, false, false, State.CONNECTED, true, false, null),
            new Situation("The Linux desktop keeps its clipboard closed", Platform.LINUX, true, true, false, State.NO_CLIPBOARD, false, false, null),
            new Situation("A newer version is out", Platform.MAC, true, false, false, State.CONNECTED, false, true, null)),
            Stream.of(Problem.values()).map(problem ->
                    new Situation("Connecting fails: " + problem, Platform.MAC, false, false, false, State.WAITING, false, false, problem)),
            Stream.of(new Situation("Connecting fails on Windows or Linux: " + Problem.NO_NETWORK, Platform.LINUX, true, true, false, State.WAITING, false, false, Problem.NO_NETWORK)))
            .flatMap(situations -> situations).toList();
    private static final Pattern NAMED = Pattern.compile("<samp>([^<]+)</samp>");
    private static final Pattern PHONE_WORDS = Pattern.compile("<string name=[^>]*>([^<]+)</string>");
    private static final Pattern DOWNLOAD = Pattern.compile("/releases/latest/download/([\\w.-]+)");
    private static final Pattern BLANK = Pattern.compile("\\{\\{([\\w-]+)}}");
    private static final int SCALE = 2;
    private static final long GIGABYTE = 1024L * 1024 * 1024;
    private static final long PATIENCE = 10_000_000_000L;
    private final Path project;

    /// Says what to correct before the guide can go out.
    public static final class GuideException extends Exception {
        private GuideException(String message) {
            super(message);
        }
    }

    public GuideService(Path project) {
        this.project = project;
    }

    public void build(Path target) throws Exception {
        Map<String, List<String>> shown = new LinkedHashMap<>();
        Map<String, String> values = new LinkedHashMap<>();
        Files.createDirectories(target);
        for (Situation situation : SITUATIONS) {
            JComponent window = open(situation);
            if (situation == OFFER) values.put("offer-size", picture(window, target.resolve("offer.png")));
            if (situation == JOIN) values.put("join-size", picture(window, target.resolve("join.png")));
            shown.put(situation.name(), words(window));
        }
        shown.put("The phone app", phoneWords());
        values.put("version", UpdateService.current());
        values.put("macos", find("scripts/install.sh", "-ge (\\d+) \\]"));
        // Android 13 is number 33 to a program, and each version after it has the next number.
        values.put("android", Integer.toString(Integer.parseInt(find("android/build.gradle.kts", "minSdk = (\\d+)")) - 20));
        values.put("copy-limit", TransportConstants.MAX_FILE_BYTES / GIGABYTE + " GB");
        values.put("relay", URI.create(RelayConstants.ADDRESS).getHost());
        values.put("port", Integer.toString(TransportConstants.DEFAULT_PORT));
        values.put("pairing-port", Integer.toString(TransportConstants.PAIRING_PORT));
        values.put("code-tries", Integer.toString(PairingHostService.TRIES));

        String page = fill(read("docs/index.html"), values);
        checkNames(page, shown);
        checkDownloads(page);
        checkRecord(shown, values);
        Files.writeString(target.resolve("index.html"), page);
        Files.copy(project.resolve("docs/icon.svg"), target.resolve("icon.svg"), StandardCopyOption.REPLACE_EXISTING);
    }

    /// Opens the window as this situation leaves it, without putting it on the screen.
    private static JComponent open(Situation situation) throws Exception {
        AtomicReference<JComponent> window = new AtomicReference<>();
        SetupView view = new SetupView(new SampleSetupService(situation));
        SwingUtilities.invokeAndWait(() -> window.set(view.draw()));
        if (situation == OFFER) await(window.get(), words -> words.contains(PasscodeUtility.spaced(SampleSetupService.CODE)));
        if (situation.isOutdated()) await(window.get(), words -> words.contains("Update"));
        if (situation.problem() != null) {
            press(window.get(), "Type a Code Instead");
            int before = words(window.get()).size();
            SwingUtilities.invokeAndWait(() -> {
                pieces(window.get()).filter(piece -> piece instanceof JTextComponent field && field.isEditable())
                        .forEach(piece -> ((JTextComponent) piece).setText(SampleSetupService.CODE));
            });
            press(window.get(), "Connect");
            await(window.get(), words -> words.contains("Connect") && words.size() > before);
        }
        return window.get();
    }

    /// Does nothing when the window does not show that button.
    private static void press(JComponent window, String label) throws Exception {
        SwingUtilities.invokeAndWait(() -> pieces(window).filter(piece -> piece instanceof AbstractButton button && button.getText().equals(label))
                .toList().forEach(piece -> ((AbstractButton) piece).doClick()));
    }

    private static void await(JComponent window, Predicate<List<String>> isReady) throws Exception {
        long end = System.nanoTime() + PATIENCE;
        while (!isReady.test(words(window))) {
            if (System.nanoTime() > end) throw new IllegalStateException("The window never got past: " + words(window));
            Thread.sleep(10);
        }
    }

    private static String picture(JComponent window, Path file) throws Exception {
        AtomicReference<BufferedImage> image = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            SwingUtilities.getWindowAncestor(window).validate();
            BufferedImage drawn = new BufferedImage(window.getWidth() * SCALE, window.getHeight() * SCALE, BufferedImage.TYPE_INT_RGB);
            Graphics2D pen = drawn.createGraphics();
            pen.scale(SCALE, SCALE);
            pen.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            // A Mac measures a label without this, so drawing with it cuts the label short.
            if (Platform.current() != Platform.MAC) pen.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            window.printAll(pen);
            pen.dispose();
            image.set(drawn);
        });
        ImageIO.write(image.get(), "png", file.toFile());
        return "width=\"" + image.get().getWidth() + "\" height=\"" + image.get().getHeight() + "\"";
    }

    private static List<String> words(JComponent window) throws Exception {
        List<String> words = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> pieces(window).forEach(piece -> {
            String text = switch (piece) {
                case JLabel label -> label.getText();
                case AbstractButton button -> button.getText();
                case JTextArea area -> area.getText();
                case JTextComponent field when !field.isEditable() -> field.getText();
                default -> "";
            };
            if (text != null && !text.isBlank()) words.add(text);
        }));
        return words;
    }

    private List<String> phoneWords() throws IOException {
        return PHONE_WORDS.matcher(read("android/res/values/strings.xml")).results()
                .map(word -> word.group(1).replace("\\'", "'").replace("%1$s", "VERSION").replace("&amp;", "&")).toList();
    }

    private static Stream<Component> pieces(Component piece) {
        return Stream.concat(Stream.of(piece),
                piece instanceof Container container ? Stream.of(container.getComponents()).flatMap(GuideService::pieces) : Stream.empty());
    }

    private static String fill(String page, Map<String, String> values) throws GuideException {
        for (Map.Entry<String, String> value : values.entrySet()) page = page.replace("{{" + value.getKey() + "}}", value.getValue());
        Matcher blank = BLANK.matcher(page);
        if (blank.find()) throw new GuideException("docs/index.html asks for {{" + blank.group(1) + "}}, which GuideService does not fill.");
        return page;
    }

    private static void checkNames(String page, Map<String, List<String>> shown) throws GuideException {
        List<String> gone = NAMED.matcher(page).results().map(name -> name.group(1)).distinct()
                .filter(name -> shown.values().stream().noneMatch(words -> words.contains(name))).toList();
        if (!gone.isEmpty()) throw new GuideException("docs/index.html names what the window no longer shows: " + String.join(", ", gone));
    }

    private void checkDownloads(String page) throws IOException, GuideException {
        String release = read(".github/workflows/release.yml");
        // The install line is broken into pieces so a phone can wrap it.
        String text = page + page.replaceAll("<[^>]*>", "");
        List<String> gone = DOWNLOAD.matcher(text).results().map(name -> name.group(1)).distinct()
                .filter(name -> !release.contains(name)).toList();
        if (!gone.isEmpty()) throw new GuideException("docs/index.html links to what a release does not carry: " + String.join(", ", gone));
    }

    /// Keeps what the program tells a user in docs/app.txt, so a change to it stops here once and
    /// shows in the pull request beside the guide.
    private void checkRecord(Map<String, List<String>> shown, Map<String, String> values) throws IOException, GuideException {
        StringBuilder record = new StringBuilder("What the guide has to agree with. ./gradlew guide writes this file.\n\nLimits\n");
        record.append("  macOS ").append(values.get("macos")).append(" or later\n");
        record.append("  Android ").append(values.get("android")).append(" or later\n");
        record.append("  Windows ").append(find("scripts/windows-setup.iss", "MinVersion=([\\d.]+)")).append(" or later\n");
        record.append("  ").append(values.get("copy-limit")).append(" in a copy\n");
        record.append("  ").append(values.get("code-tries")).append(" tries for a code\n");
        shown.forEach((name, words) -> {
            record.append('\n').append(name).append('\n');
            words.forEach(word -> record.append("  ").append(word.replace(values.get("version"), "VERSION")).append('\n'));
        });
        Path file = project.resolve("docs/app.txt");
        if (Files.exists(file) && read("docs/app.txt").contentEquals(record)) return;
        Files.writeString(file, record);
        throw new GuideException("""
                What the program tells a user has changed, and docs/app.txt now holds the new words.
                Read docs/index.html against that change, correct every step and answer it touches, then run ./gradlew guide again.""");
    }

    private String find(String file, String pattern) throws IOException {
        Matcher found = Pattern.compile(pattern).matcher(read(file));
        if (!found.find()) throw new IllegalStateException(file + " no longer holds " + pattern);
        return found.group(1);
    }

    private String read(String file) throws IOException {
        return Files.readString(project.resolve(file)).replace("\r\n", "\n");
    }
}
