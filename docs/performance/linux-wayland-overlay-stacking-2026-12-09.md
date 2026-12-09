# Linux Wayland overlay stacking (#802)

## Problem

On Wayland desktops (GNOME and KDE Plasma), the Flatpak build runs through XWayland. The Linux raster
presenter drew the waveform scrubber, elapsed-time label and player text in override-redirect ARGB
X11 windows and restacked them directly above the owner's frame. Wayland compositors composite
override-redirect windows above every application window and ignore that restacking, so these
regions stayed visible over other applications.

## Fix

Shared desktop policy (`naviampDesktopRasterBackend`) detects a Wayland session from
`WAYLAND_DISPLAY` or `XDG_SESSION_TYPE`. A Flatpak granted only the X11 socket hides
`WAYLAND_DISPLAY` but keeps `XDG_SESSION_TYPE=wayland`, which was confirmed inside the sandbox.

On Wayland sessions the Linux presenter maps the overlay as an undecorated, window-manager-managed
utility window. AWT marks it transient for the main window, without focus and skipped from the
taskbar; it keeps the native empty input shape. The compositor then stacks it with its owner. Plain
X11 sessions keep the override-redirect overlay and explicit restacking.

When native presentation is unavailable, the shared in-window fallback now repaints only when a
reveal edge reaches the next whole pixel, matching the native Linux overlay's rounding, instead of
on every display frame. Translations such as a scrolling title still move every frame.

## Environment

Physical machine, Ubuntu 26.04.1 LTS, GNOME Shell 50.1 Wayland session (also used through GNOME
Remote Desktop), AMD Radeon Vega (Cezanne) with Mesa radeonsi, on battery. The Naviamp 2.13.0
Flatpak ran with only its shared UI library replaced by v2.13.0 plus this change, inside the same
sandbox. Window 1188 x 781 at scale 1. CPU is a percentage of one core, sampled from `/proc` over
30 to 60 seconds after warm-up; frame counts come from Skiko's FPS counter.

## Results

Visual checks with the managed overlay, by the owner: no Naviamp pixels over other windows; waveform,
time label and text unchanged; seeking by click works; overlays follow the window while it is
dragged, with slight jitter; minimize and restore correct; one Alt-Tab entry and focus unchanged;
menus open above the player. In the Activities overview the overlays are not drawn on the window
thumbnail.

In-window fallback, Naviamp process while playing:

| Variant | Playing | Paused | Parent frames/s |
| --- | ---: | ---: | ---: |
| Stock 2.13.0 overlay, same session as below | 0.6% | 0.3% | 0 |
| Fallback, every display frame | 37.5% | 0.4% | display rate |
| Fallback, quarter-pixel steps | 8.9% | 0.7% | 7 |
| Fallback, whole-pixel steps | 4.8% | 0.3% | 2.6 |

Back-to-back comparisons of the managed overlay against stock 2.13.0, each with the same display
state:

| Run | Stock playing | Managed playing | Stock paused | Managed paused | Parent frames/s |
| --- | ---: | ---: | ---: | ---: | ---: |
| Display awake, warmed 90 s | 5.3% | 5.0% | 0.4% | 0.4% | ~0 both |
| Owner viewing the session | 0.5% | 0.3% | 0.6% | 0.2% | 0 both |

Absolute values depend on the display and remote-desktop state, which differed between runs; within
each run the managed overlay matched stock. Measurements taken while the screen was blanked or
locked showed no rendering and were discarded.

## Open

- KDE Plasma Wayland was reported affected but has not been tested with this change.
- A packaged release build should repeat the visual checks before release.
