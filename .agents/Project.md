# Project

Copyfruit is a shared clipboard that adds a Windows PC to Apple's Universal Clipboard. A copy made on an iPhone, a Mac or the PC can be pasted on any of the others, carrying text, formatted text, images and files, in under two seconds for anything the network can move that fast.

## How it works

- One Mac that stays on is linked to the PC over an encrypted connection. Apple's Universal Clipboard carries copies between that Mac, the iPhone and the user's other Macs.
- The PC does not join Universal Clipboard itself. That needs keys lifted from a Mac with its system protection off, and a radio link Windows cannot make.
- Apple offers a Mac's copies to other devices only while someone is using that Mac. `MacClipboardService` declares user activity for two minutes after each copy from the PC; without it the iPhone gets nothing from an idle Mac.
- Never mark what is written on the Mac as current-host-only. That stops Apple passing it on.
- One Mac carries every copy. A second linked Mac sends only the files copied on it, and takes over when the first stays away for ten seconds.
- Two copies made at the same moment cross on the way. The PC settles it: a copy that starts to arrive from the carrying Mac while the PC is sending, or within two seconds after, is placed and returned to that Mac once, so both hold the Mac's. The hub role decides, never a clock, and only the hub returns a copy, so it cannot go back and forth.
- Apple drops some copies made within about two seconds of each other. Leave five seconds between copies when measuring.
- macOS opens a file copied on another Apple device only to an app with Full Disk Access. Link each Mac whose files should reach the PC, so no Mac has to open another's. Text and images need no permission.
- Copies a password manager marks private are skipped on both systems. Never log clipboard contents.

## Layout

- `app/Copyfruit.java` is the entry point and the command line.
- `app/services/clipboards/` reads and writes each system's clipboard through Java's foreign function API. `ClipSyncService` watches for copies, sends them on a thread of its own and stops echoes.
- `app/services/transport/` is the connection: `HubService` listens on the PC, `LinkService` joins from the Mac, `ChannelService` encrypts, `ClipTransferService` is the wire format. A change to the wire format changes the name `ChannelService` opens with.
- `app/services/startup/` installs the program and starts it at sign-in.
- The log and pairing are in `~/Library/Application Support/Copyfruit` on a Mac and `%LOCALAPPDATA%\Copyfruit` on the PC.

## Building and running

- `./gradlew build` compiles and checks. Gradle fetches Java 25 when it is missing.
- `./gradlew packageApp` builds a self-contained app in `build/app`. On a Mac, pass `-Psign=<identity>` so Full Disk Access survives an update.
- In what follows `copyfruit` is the packaged program. On the PC, `copyfruit install` starts it and prints a pairing code. On the Mac, `copyfruit pair <code>`, then `copyfruit install`. Give the PC's name after the code when its address changes, and a SOCKS proxy after that when the PC is only reachable through one.
- On the PC, start it from the signed-in desktop. A remote shell has a clipboard of its own.

## Releasing

- Raise `version` in `build.gradle.kts` to release. `release.yml` builds each version that has no release yet for both kinds of Mac and for Windows, and publishes it from `main`.
- The Mac downloads are signed for no team and not notarized. Each update to one needs Full Disk Access turned on again.
- On Windows the packaged `Copyfruit.exe` has no console. Run commands with `copyfruit-cli.exe` beside it.

## Contributing

- Open an issue for a bug or an idea: what was expected, what happened, and the devices with their system versions.
- Report a security problem in an issue that says only that one is waiting, with no details, because a flaw here can expose clipboard contents.
- Fork, branch from `main`, keep the pull request to one change, and run `./gradlew build` before pushing.
- Refuse a change that fights Apple's own sync.
