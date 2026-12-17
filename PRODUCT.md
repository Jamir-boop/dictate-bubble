# Product

<!-- impeccable:product-schema 1 -->

## Platform

android

## Users

The owner, on one phone (REDMI Note 15, HyperOS, Android 16), typing with SwiftKey. They dictate into any app many times a day: chats, notes, search fields, forms. The app screen is opened rarely, to check that dictation works, to get back a dictation that failed or went to the clipboard, or to change the server settings. The repository is public, so other people can install it, but the owner is the user the design serves first.

## Product Purpose

Dictate Bubble puts a mic bubble over any Android keyboard. Tap, speak, tap: the audio goes to the owner's speech-to-text router and the text is inserted in the focused field. Success is that dictation works every time without thought, and that no dictation is ever lost: a failed one can be retried, and one that recovers later lands on the clipboard with a notification.

## Positioning

It is not a keyboard. It works on top of the keyboard the user already likes. It sends audio only to servers the user configures (an OpenAI-compatible endpoint, here the owner's own router on the home LAN or over ZeroTier). It is very small: no runtime dependencies, about 110 KB.

## Operating Context

- Used one-handed, in the middle of other apps, often outdoors or walking. The bubble is the product; the app screen is a control room that is visited for a few seconds.
- HyperOS kills background apps. Autostart, battery "No restrictions", the accessibility service and an optional adb-granted self-heal permission keep the bubble alive. The phone's ZeroTier VPN can die; the app then fails over between router addresses and retries when the network returns.
- The phone may use a monospace system font and dark mode.

## Capabilities and Constraints

- Bubble states: idle, recording (elapsed seconds), busy, error, done. Tap to start and stop, touch and hold to cancel, drag to move.
- Insertion: input connection, then ACTION_SET_TEXT, then clipboard.
- History: each dictation with time, length, status, text, error, note; copy and retry. Network failures retry automatically for 24 h, up to three times.
- Settings: transcription base URLs (tried in order), model, API key, language; optional LLM cleanup with its own base URL, model, key and prompt.
- Health: accessibility service state, microphone, notifications, battery mode, Autostart (cannot be read, only opened), self-heal permission; crash and watchdog log (last 20 entries).
- Technical: platform Views only, minSdk 33, no AndroidX, no Compose, no runtime dependencies. Performance must be excellent: fast start, no jank, no extra background work. Do not over-engineer.

## Brand Commitments

- Name: Dictate Bubble. Credit to Dictate Keyboard (Apache-2.0), no affiliation.
- Voice: plain, short, human. Say what happened and what to do next.

## Evidence on Hand

- Real history and logs exist on the phone, but they are private. Design evidence uses synthetic dictations, synthetic hosts and synthetic errors only. No real addresses, keys or transcript text.

## Product Principles

1. The bubble is the product. The app screen supports it and stays out of the way.
2. Never lose a dictation. Failed and recovered text must be easy to find and copy.
3. Show health as one answer ("Ready" or what is wrong and the one action that fixes it), not as a list of raw checks.
4. Technical detail (URLs, models, raw errors) is available, but never the first thing a person reads.
5. Small and fast beats clever.

## Accessibility & Inclusion

- 48 dp touch targets, TalkBack labels on the bubble and every control, text that follows the system font size, state never shown by color alone.
