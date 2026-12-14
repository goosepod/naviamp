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

The four-state comparison below ran on the physical display (HDMI-1, 2560 x 1440 at 59.95 Hz,
scale 1) in the owner's local session, with no remote-desktop client connected, the screen kept
awake and update notices turned off. Each build was launched fresh and warmed for 60 seconds while
playing; each state then settled for 20 seconds and was measured for 45 seconds. gnome-shell and
Xwayland CPU come from `/proc`, GPU busy is the mean of `gpu_busy_percent` sampled every 0.2
seconds, and parent frames come from Skiko's FPS counter on the main window. Static and waveform
use a track whose title fits; title and combined use a track whose title scrolls, confirmed with
raster diagnostics showing a moving text layer on the native overlay.

## Results

Four animation states on the physical display, stock 2.13.0 against this change (managed overlay):

| State | Build | Naviamp | gnome-shell | Xwayland | GPU busy | Parent frames/s |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Static (paused, title fits) | stock | 0.7% | 8.6% | 0.0% | 0.0% | 0 |
| Static (paused, title fits) | managed | 0.6% | 8.6% | 0.0% | 0.0% | 0 |
| Waveform only | stock | 5.0% | 8.2% | 0.3% | 0.0% | 0 |
| Waveform only | managed | 4.9% | 8.1% | 0.2% | 0.0% | 0 |
| Scrolling title only (paused) | stock | 0.4% | 8.6% | 0.0% | 0.0% | 0 |
| Scrolling title only (paused) | managed | 0.4% | 8.6% | 0.0% | 0.0% | 0 |
| Combined (playing, title scrolls) | stock | 5.0% | 8.1% | 0.2% | 0.0% | 0 |
| Combined (playing, title scrolls) | managed | 4.9% | 8.2% | 0.2% | 0.0% | 0 |
| Naviamp closed | — | — | 8.7% | — | 0% | — |

In every state the managed overlay matches stock within 0.1 percentage point, and compositor and GPU
cost equal the session's baseline with Naviamp closed. The main window never repaints. The short
track ended during the managed waveform-only measurement, so its last seconds include the scrolling
title; the managed combined row shows that this does not change the result. An earlier run on the
same display repeated the title-only and combined rows: Naviamp within 0.4 percentage point,
gnome-shell 7.8% to 8.4% and GPU 0% for both builds.

Runs through GNOME Remote Desktop are not used for compositor cost. With a client connected, the
stream itself held gnome-shell near 15% and the GPU near 11% with Naviamp closed, and the managed
overlay added nothing measurable above that; with no client connected and no local session, GNOME
did not composite and every state read 0% GPU.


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

## KDE Plasma

Same machine, display and method, in a Plasma 6.6.7 Wayland session (KWin with XWayland) added
from Ubuntu's packages. The Flatpak saw `XDG_SESSION_TYPE=wayland` and chose the managed overlay;
its three overlay windows were not override-redirect, were transient for the main window, carried
`_NET_WM_WINDOW_TYPE_DIALOG` and `_NET_WM_STATE_SKIP_TASKBAR`, and sat at their positions inside the
player bar. The owner's visual checks all passed: no Naviamp pixels over other windows, no decoration
on the overlays, seeking, dragging, minimize and restore, a single task-switcher entry, and menus
above the player. The screen was held awake with `kde-inhibit --power --screenSaver`, because the
KDE screen locker ignores a logind idle inhibitor; a first run that locked partway was discarded.

| State | Build | Naviamp | kwin_wayland | Xwayland | GPU busy | Parent frames/s |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Static (paused, title fits) | stock | 0.7% | 0.0% | 0.0% | 0.0% | 0 |
| Static (paused, title fits) | managed | 0.8% | 0.0% | 0.0% | 0.0% | 0 |
| Waveform only | stock | 5.2% | 0.2% | 0.3% | 0.0% | 0 |
| Waveform only | managed | 5.3% | 0.2% | 0.2% | 0.0% | 0 |
| Scrolling title only (paused) | stock | 0.7% | 0.0% | 0.0% | 0.0% | 0 |
| Scrolling title only (paused) | managed | 0.7% | 0.0% | 0.0% | 0.0% | 0 |
| Combined (playing, title scrolls) | stock | 5.2% | 0.2% | 0.2% | 0.0% | 0 |
| Combined (playing, title scrolls) | managed | 5.3% | 0.2% | 0.2% | 0.0% | 0 |
| Naviamp closed | — | — | 0% | — | 0% | — |

On KWin too, the managed overlay matches stock within 0.1 percentage point in every state, the
compositor stays at or below 0.2%, and the main window never repaints.

## Open

- A packaged release build should repeat the visual checks before release.
