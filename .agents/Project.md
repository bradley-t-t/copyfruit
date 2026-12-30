# Project

Copyfruit is a shared clipboard for Windows, Linux and Mac computers and Android phones in any mix. A copy made on one can be pasted on any of the others, and with a Mac among them it joins Apple's Universal Clipboard, which reaches the iPhone. It carries text, formatted text, images and files, in under two seconds for anything the network can move that fast.

## How it works

- One computer is the hub: the first one that shows a code. It can run any of the three systems and has to stay on. Every other device keeps one encrypted connection to it, and the hub passes each copy on to all the others.
- Any device in the group can show a code. What it hands over is the hub's address and the shared secret, so the new device connects to the hub.
- Devices on different networks meet at the relay in `relay/`, a Cloudflare Worker. Every hub waits there in a room named by a hash of the group's secret. A device tries the hub's last address, then a search of its network, then the relay, and leaves the relay when the hub answers on its own network again.
- The relay passes on what `ChannelService` has already encrypted. Nothing that would let it read or join a group may go to it: no secret, and of a code only the four room digits.
- `RelaySocketService` limits what is on its way to 4 MiB, because the relay holds whatever a slow device has not read and is stopped at 128 MB.
- Over the relay signs of life are a minute apart and pings keep the connection open. The free plan counts every message but no ping.
- Universal Clipboard carries copies between a linked Mac, the iPhone and the user's other Macs. No other computer can join it itself: that needs keys lifted from a Mac with its system protection off, and a radio link Windows cannot make.
- Apple offers a Mac's copies to other devices only while someone is using that Mac. `MacClipboardService` declares user activity for two minutes after each copy it receives; without it the iPhone gets nothing from an idle Mac.
- Never mark what is written on the Mac as current-host-only. That stops Apple passing it on.
- Macs share a clipboard already, so one linked Mac carries every copy for all of them. Any other sends only the files copied on it, and one takes over when the first stays away for ten seconds. A hub that is a Mac does the carrying itself.
- Two copies made at the same moment cross on the way. The hub settles it and returns the winner to the device whose copy lost. The hub role decides, never a clock, and only the hub returns a copy, so it cannot go back and forth.
- Each copy is acknowledged. After a dropped connection, one that was not and is under two minutes old goes out again.
- Apple drops some copies made within about two seconds of each other. Leave five seconds between copies when measuring.
- macOS opens a file copied on another Apple device only to an app with Full Disk Access. Link each Mac whose files should reach the other computers, so no Mac has to open another's. Text and images need no permission.
- On Linux, `LinuxClipboardService` picks the way in by what the desktop offers. KDE, Sway and others with a data-control protocol are read over Wayland. GNOME has none, but hands its clipboard to X11 programs without a focused window, so there it goes through Xwayland, as an X11 session does. On a desktop with neither, the window says so.
- Linux does not end a program at sign-out. The background program ends when its desktop does, and starts again when only the display server restarted.
- On Windows it installs into the user's own folder and needs no administrator. Only a firewall rule does, and only a PC that other devices connect to needs one. `FirewallService` reads whether the rule is there and asks for the approval. Without the rule a PC starts by asking for a code and never listens, because listening makes Windows ask, and dismissing that question leaves a rule that blocks.
- `RegistryService` calls Windows directly instead of running `reg`, which a company may have turned off.
- A packaged program that starts itself has to drop `_JPACKAGE_LAUNCHER` and `LD_LIBRARY_PATH` first, or the new one ends without a word. `LaunchService` does.
- Android lets a background app write the clipboard but not read it. Copies arrive on a phone by themselves, and each one it sends is handed over by the user: from the text menu, the share menu, the notification or Quick Settings. `SendView` takes the screen for a moment, because only then may it read.
- A phone only joins, never hosts. It asks for the longest silence and tries to connect only while its screen is on or a copy waits, to spare the battery.
- Copies a password manager marks private are skipped on every system. Never log clipboard contents.

## Layout

- `app/Copyfruit.java` is the entry point and the command line.
- `app/services/clipboards/` reads and writes each system's clipboard through Java's foreign function API. `ClipSyncService` watches for copies, sends them on a thread of its own and stops echoes.
- `relay/` is the relay, and `app/services/relays/` is its other end: `MessageService` speaks WebSocket and `RelaySocketService` makes a plain socket of it. `TLSService` gets there through a proxy named in the system's settings.
- `app/services/transport/` is the connection: `HubService` listens, `LinkService` joins, `SessionService` carries copies over either, `ChannelService` encrypts, `ClipTransferService` is the wire format. A change to the wire format changes the name `ChannelService` opens with, and devices with different names tell the user to update.
- `app/services/startup/` installs the program and starts it at sign-in.
- `app/views/setups/SetupView.java` is the window that opens when the program runs with no command. It is a process of its own. `StatusService` files tell it how the background program is doing, and `SetupService` does what its buttons ask.
- `app/services/pairings/PairingHostService.java` listens only while the window shows a code. A code is four room digits, which say where to meet at the relay, and eight secret ones. `PasscodeUtility` makes eight digits safe: one connection tests one guess, five tries replace the code, and fifteen through the relay close its room. Keep those limits.
- `app/services/network/DiscoveryService.java` finds a computer by broadcast, during setup and again when the hub's address changes.
- `android/` is the phone app, with a Gradle build of its own. It compiles the connection straight from `app/`: `sharedFiles` in its `build.gradle.kts` lists what. Those files may use only what Android 13 has, and `lintRelease` fails on anything newer.
- `docs/index.html` is the setup guide. `./gradlew guide` builds it into `dist` with `guide/services/guides/GuideService.java`, which draws the window pictures from the real window and fills every `{{value}}` from the code. On Linux it needs a display, as in `xvfb-run`, and the Inter font.
- Put a word the window shows in `<samp>` in the guide. The build fails when the window no longer shows it.
- `docs/app.txt` is written by the same command and holds everything the window says. When it changes, read the whole guide against the change before committing it. A new page of the window needs a new `Situation` in `GuideService`.
- `scripts/` holds the Mac and Linux install line's script and the Windows installer.
- The log and pairing are in `~/Library/Application Support/Copyfruit` on a Mac, `%LOCALAPPDATA%\Copyfruit` on Windows and `~/.local/share/copyfruit` on Linux.

## Building and running

- `./gradlew build` compiles and checks. Gradle fetches Java 25 when it is missing.
- `./gradlew packageApp` builds a self-contained app in `build/app`. On a Mac, pass `-Psign=<identity>` so Full Disk Access survives an update of a copy signed the same way.
- `./gradlew -p android assembleRelease lintRelease` builds and checks the phone app. It needs the Android SDK, with `ANDROID_HOME` set.
- In what follows `copyfruit` is the packaged program. With no command it opens the setup window. Without the window: on the first computer, `copyfruit install` starts it and prints a long pairing code. On any other, `copyfruit pair <code>`, then `copyfruit install`. Give the first computer's name after the code when its address changes, and a SOCKS proxy after that when it is only reachable through one.
- On Windows, start it from the signed-in desktop. A remote shell has a clipboard of its own.

## Releasing

- Raise `version` in `build.gradle.kts` to release. `release.yml` builds each version that has no release yet for both kinds of Mac, for Windows, for Linux on Intel and ARM and for Android, and publishes it from `main`.
- `guide.yml` publishes the guide on every landing, and for a new version only once its downloads are out. A pull request that changes `docs/app.txt` has to raise the version.
- Every Mac release is signed with one self-signed certificate, in the secrets `MAC_CERTIFICATE` and `MAC_CERTIFICATE_PASSWORD`. macOS ties Full Disk Access to it, so replacing it makes every user turn that on again.
- Every Android release is signed with one key, in the secrets `ANDROID_CERTIFICATE` and `ANDROID_CERTIFICATE_PASSWORD`. Android refuses an update with another, so replacing it makes every user uninstall first.
- Keep the Android app's `targetSdk` at 36 while Android allows it. From 37 a phone asks one more question, for the local network.
- The Mac downloads are not notarized, so macOS blocks one that a browser saved. The install line downloads with `curl`, which macOS does not block. Never point a Mac user at the zip.
- macOS asks for the Local Network permission in the app's name only because the launch agent names the bundle. Keep `AssociatedBundleIdentifiers` in its definition.
- Up to 0.6.0 the Windows installer put Copyfruit in Program Files for the whole computer. The installer removes that copy first, which takes one approval.
- On Windows the packaged `Copyfruit.exe` has no console. Run commands with `copyfruit-cli.exe` beside it.

- Put the relay online with `npx wrangler deploy --config relay/wrangler.jsonc`, before a release that needs it. Every installed copy has its address, from `RelayConstants`, so never change the address or a path in it. A new version of the paths goes beside `/v1`.
- Try a change to the relay on one computer with `npx wrangler dev --config relay/wrangler.jsonc` and `-Dcopyfruit.relay=http://127.0.0.1:8787` for both copies of the program.

## Contributing

- Open an issue for a bug or an idea: what was expected, what happened, and the devices with their system versions.
- Report a security problem in an issue that says only that one is waiting, with no details, because a flaw here can expose clipboard contents.
- Fork, branch from `main`, keep the pull request to one change, and run `./gradlew build` before pushing.
- Refuse a change that fights Apple's own sync.
