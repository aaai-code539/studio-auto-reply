# STUDIO developer workspace UI

## Product framing
STUDIO opens directly into a developer workspace. There is no consumer/general-user mode and no provider-key setup screen. Local scripts are the primary product surface; AI is an optional capability to be invoked from automation when the managed backend is available.

## Visual direction
- Dark graphite/navy surfaces with violet primary actions and cyan runtime accents.
- High-contrast text, restrained status colors, rounded panels and consistent 8 dp spacing rhythm.
- Native Android views, no extra UI framework dependency.
- Primary actions are large touch targets (50 dp minimum).

## Home
1. Brand and build channel.
2. Developer-first hero with create/open script actions.
3. Runtime cards for JavaScript (Rhino) and Python (CPython 3.13).
4. Recent script summary.
5. Explicit notification-access permission status and settings shortcut.
6. AI optionality note; provider/model/API-key fields are not shown to end users.

## Script editor
- Compact workspace header with current filename and language.
- Dedicated monospaced code surface.
- Separate execution console with success/error status.
- Save and run actions in a persistent bottom action row.
- File picker and create-script dialog.
- JavaScript and Python are marked executable; other recognized file formats are clearly marked edit-only until their engines are integrated.

## Accessibility and behavior
- Buttons use at least 50 dp height and native focus/click behavior.
- Text and status colors are distinct from panel backgrounds.
- Notification access is optional for editing and local execution; the permission card explains this.
- The old direct-provider auto-reply path is disabled during migration so previously enabled settings cannot silently continue sending notification content.
- The editor supports keyboard resize behavior.

## Known limitations
- No syntax highlighting, autocomplete, breakpoint debugger, or multi-file project explorer yet.
- Event subscriptions, safe message/network capabilities, and managed AI backend are still under development.
- This is an implementation pass on the existing native UI, not yet a device-verified visual QA release.
