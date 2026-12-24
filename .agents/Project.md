# Project

Copyfruit is a cross-platform shared clipboard that adds a Windows PC to Apple's Universal Clipboard. A copy made on an iPhone, a Mac or the PC can be pasted on any of the others, carrying text, rich text, images and files, in both directions, in under two seconds, without replacing or conflicting with Apple's own clipboard.

## How it is meant to work

- Apple already shares the clipboard between a user's iPhone and Macs. Copyfruit adds the PC to that circle.
- The PC joins as one of the user's own devices, registered once through a Mac. A Mac is needed only for that one-time setup; afterwards the PC takes part on its own, even when only the PC and iPhone are present.
- Everything Copyfruit places on an Apple device is marked so Apple's own sync never re-shares it, and every item carries a fingerprint so nothing is ever sent back where it came from. The newest copy wins.
- A user who has never owned a Mac cannot register with Apple, by Apple's rule, and falls back to an Apple Shortcuts path.

## Layout

Source lives under `app/`, in layer folders grouped by domain. Files are PascalCase with one suffix that says what they are.

- `app/Copyfruit.java` is the entry point: it picks the host clipboard and runs the hub (Windows) or the link (Mac).
- `app/models/clips/` holds the data, starting with `ClipModel`, one clipboard item and its fingerprint.
- `app/services/clipboards/` reads and writes each operating system's clipboard: `ClipboardService` is the contract, with a `MacClipboardService` and a `WindowsClipboardService`.
- `app/services/transport/` moves copies between devices: `HubService` on the PC, `LinkService` on a Mac.

## Order of work

1. Prove the hardest unknowns on real hardware before building: that the PC can join as a device, and that each direction lands in under two seconds.
2. Build text copying between the PC and a Mac.
3. Add rich text, images and files.
4. Add the Shortcuts fallback for people with no Mac.
5. Start by itself at sign-in and reconnect after sleep.

## Building

Gradle with a bundled wrapper; a Java 21 toolchain is all that is needed. `./gradlew build` compiles and checks, `./gradlew run` runs on the current machine. The transport is a stub today, so a run only reports which half it would start.

## Contributing

- Open an issue for a bug or an idea: what was expected, what happened, and the devices with their system versions.
- Report a security problem in an issue that says only that one is waiting, with no details, because a flaw here can expose clipboard contents.
- Fork, branch from `main`, keep the pull request to one change, and run `./gradlew build` before pushing.
- Refuse a change that fights Apple's own sync.
