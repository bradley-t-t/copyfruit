package services.firewall;

import services.registry.RegistryService;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/// Asks Windows Firewall whether other devices may connect to this program, and an administrator to
/// let them. Connecting from here to another computer needs neither.
public final class FirewallService {
    private static final String SETTINGS = "SYSTEM\\CurrentControlSet\\Services\\SharedAccess\\Parameters\\FirewallPolicy";
    /// What a company sets for all its computers, which wins over the computer's own settings.
    private static final String COMPANY = "SOFTWARE\\Policies\\Microsoft\\WindowsFirewall";
    private static final List<String> NETWORKS = List.of("DomainProfile", "StandardProfile", "PublicProfile");
    private static final Pattern VARIABLE = Pattern.compile("%([^%]+)%");
    private static final int HIDDEN = 0;
    /// ShellExecute returns a number above this when the program started.
    private static final int LAST_ERROR = 32;
    private static final int ATTEMPTS = 50;
    private static final int DELAY = 200;
    private final RegistryService registry = new RegistryService();
    private final Path program;

    public FirewallService(Path program) {
        this.program = program;
    }

    /// Whether other devices on the network can connect to this program. A rule that blocks wins over
    /// one that allows, and Windows makes one when its own question is dismissed.
    public boolean isOpen() {
        if (NETWORKS.stream().noneMatch(this::isGuarded)) return true;
        return isAllowed() && !hasRule("Block");
    }

    /// Asks for an administrator's approval, then waits until the rule is there.
    public void open() throws IOException, InterruptedException {
        if (isOpen()) return;
        runAsAdministrator(removal() + " & " + netsh() + " add rule name=\"Copyfruit\" dir=in action=allow program=\"" + program + "\" profile=any remoteip=localsubnet");
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            if (isOpen()) return;
            Thread.sleep(DELAY);
        }
        throw new IOException("Windows Firewall still keeps other devices out.");
    }

    /// Takes the rule away again, before the program is removed.
    public void close() throws IOException {
        if (isAllowed()) runAsAdministrator(removal());
    }

    private boolean isAllowed() {
        return hasRule("Allow");
    }

    private boolean isGuarded(String network) {
        return registry.number(RegistryService.COMPUTER, COMPANY + "\\" + network, "EnableFirewall")
                .orElseGet(() -> registry.number(RegistryService.COMPUTER, SETTINGS + "\\" + network, "EnableFirewall").orElse(1)) != 0;
    }

    /// A rule is one text, such as v2.33|Action=Allow|Active=TRUE|Dir=In|App=C:\...\Copyfruit.exe|Name=Copyfruit|.
    private boolean hasRule(String action) {
        return Stream.of(SETTINGS, COMPANY).flatMap(place -> registry.texts(RegistryService.COMPUTER, place + "\\FirewallRules").stream())
                .map(rule -> Arrays.asList(rule.split("\\|")))
                .filter(rule -> rule.containsAll(List.of("Action=" + action, "Active=TRUE", "Dir=In")))
                .anyMatch(rule -> rule.stream().anyMatch(part -> part.startsWith("App=") && expand(part.substring(4)).equalsIgnoreCase(program.toString())));
    }

    private static String expand(String path) {
        return VARIABLE.matcher(path).replaceAll(name -> {
            String value = System.getenv(name.group(1));
            return Matcher.quoteReplacement(value == null ? name.group() : value);
        });
    }

    private static String system(String tool) {
        return Path.of(System.getenv("SystemRoot"), "System32", tool).toString();
    }

    private static String netsh() {
        return system("netsh.exe") + " advfirewall firewall";
    }

    private String removal() {
        return netsh() + " delete rule name=all program=\"" + program + "\"";
    }

    /// Returns once the question is answered, while the commands may still run.
    private static void runAsAdministrator(String commands) throws IOException {
        try (Arena arena = Arena.ofConfined()) {
            MethodHandle execute = Linker.nativeLinker().downcallHandle(SymbolLookup.libraryLookup("shell32", arena).findOrThrow("ShellExecuteW"),
                    FunctionDescriptor.of(JAVA_LONG, JAVA_LONG, ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_INT));
            long result = (long) execute.invokeExact(0L, wide(arena, "runas"), wide(arena, system("cmd.exe")),
                    wide(arena, "/s /c \"" + commands + "\""), MemorySegment.NULL, HIDDEN);
            if (result <= LAST_ERROR) throw new IOException("An administrator did not allow it.");
        } catch (IOException e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    private static MemorySegment wide(Arena arena, String text) {
        return arena.allocateFrom(text, StandardCharsets.UTF_16LE);
    }
}
