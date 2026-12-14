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
utility window, without focus and skipped from the taskbar; it keeps the native empty input shape.
AWT marks it transient for the main window, and the compositor then stacks it with its owner. On
KDE Plasma it is a transient of a hidden hub in the main window's window group instead; see the
KDE taskbar section (#836). Plain X11 sessions keep the override-redirect overlay and explicit
restacking.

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

## KDE taskbar activation (#836)

With the overlay transient for the main window, clicking Naviamp's Plasma taskbar entry did nothing
once another window covered Naviamp; Alt-Tab still worked. Plasma's task manager
(`WaylandTasksModel::requestActivate`) activates the deepest transient of a task's window rather
than the window itself, and KWin does not activate a window that takes no input. The check list
above had no taskbar case with an overlapping window.

KWin exports only a direct transient's parent to the task manager, so on KDE Plasma the main window
must have no direct transient. Shared policy selects this attachment only when
`XDG_CURRENT_DESKTOP` names KDE: Mutter moves only direct transients between workspaces, so other
Wayland desktops keep the overlay as AWT's transient of the main window, unchanged from v2.13.2.

On Plasma the native restack keeps one transparent, input-less, undecorated 1 x 1 hub window per
main window, a utility-type transient of the main window's window group (NETWM 7.3), and makes each
overlay a direct transient of the hub. KWin keeps the hub above the main window and on its desktops,
and carries the overlays with the hub. Making the overlays group transients themselves is not
robust:

- KWin attaches each group transient to the group's earlier group transients rather than to the main
  window, and drops those attachments when one of them closes. An overlay that closes leaves the
  later ones detached.
- KWin reads `WM_HINTS` when it handles each change notification, so leaving the group and
  rejoining it at once can reach KWin as no change at all.
- Even with every rejoin a real change, repeated overlay re-creation left one overlay outside KWin's
  chain in the real application: it stayed behind on the old desktop.

With a single group transient there is no chain. The main window carries no group hint, so the hub
is created after the main window joins a group led by a never-mapped window. If AWT rewrites the
main window's hints, both move to a group led by a new window, a change KWin always observes, with
the hub after the main window. AWT names the main window as the overlay's parent again at every
ICCCM state change, including the first map, which it requests asynchronously after `show`, so a
write made once after show can be lost. A native keeper thread with its own libxcb connection
watches each overlay's `WM_TRANSIENT_FOR` and `WM_STATE` and names the hub again on every change,
waiting on libxcb's own event queue so an event read by another request's reply is not missed,
without depending on a later resize or content update. It writes a property only when its value
differs. No rendering or animation path
changed.

Verified in a Fedora 45 KDE Plasma 6.8.4 Wayland virtual machine (KWin with XWayland, 1280 x 800,
virtio-gpu) on v2.13.2 with only the shared UI library and the native library replaced. Window
state was read from KWin scripting and `xprop`:

- With Kate covering Naviamp, the taskbar entry raises Naviamp, a second click minimizes it and a
  third restores it with the overlays shown (owner's clicks). Stock v2.13.2 reproduced the bug.
- Stacking stays Kate < Naviamp < hub < overlays after activating Naviamp, and Naviamp < hub <
  overlays < Kate after activating Kate, so #802 stays fixed.
- Six rounds of pause, track change and five window resizes, which close and re-create the
  overlays, each followed by moving Naviamp to another desktop: every overlay followed every time.
  The overlays also follow Naviamp to all desktops and back, hide on minimize and return on restore.
  The hub is not visible.
- An X11 probe reproduced the review case with three overlays: after the first closes, moving the
  main window to another desktop left the survivors behind with group-transient overlays, whether
  they rejoined by leaving and returning or not at all, and carried them along with the hub, in three
  of three runs each. With the hub, the probe also closed a middle overlay and added a new one.
  Earlier, without the hub, the real application lost one overlay in five such rounds even with
  every rejoin a real group change.
- On minimize and restore, which re-create the overlays, a monitor saw AWT reset each new overlay's
  parent to the main window at its map and the keeper restore the hub within milliseconds, in three
  of three runs; every overlay ended as the hub's transient. With playback paused, Kate activated
  over Naviamp right after the restore and nothing redrawn, KWin listed each new overlay as the
  hub's transient in three of three rounds. In that state, with Kate activated over Naviamp by hand,
  the taskbar entry raised Naviamp (owner's click).
A virtual machine is not representative for animation cost; the stacking change adds no work per
frame. GNOME was checked by code path only: there the overlay is AWT's transient of the main window,
as in v2.13.2.

Plain X11 was checked in an Xubuntu 26.04 XFCE virtual machine (1280 x 800) on v2.13.2 with the
same two libraries replaced. The overlays stay override-redirect windows restacked directly, and no
hub is created. They animate, stay above Naviamp and below a terminal activated over it, follow a
window move, and hide on minimize and return on restore. Moving Naviamp to another workspace while
the current one stays shown leaves the overlays on the current workspace; stock v2.13.2 does the
same, so this predates #836: the window manager does not move override-redirect windows between
workspaces.

### v2.13.3 compared with the #836 change

No physical Plasma machine was available, so cost was compared between builds instead of against
a budget, in the same Fedora 45 Plasma 6.8.4 virtual machine (1280 x 800, virtio-gpu). Stock
v2.13.3 from the release RPM (SHA-256 checked) was compared with the same tree where only the UI
library and the native raster library were replaced by v2.13.3 plus this change. Naviamp was the
active window at 1200 x 738, with no other application open. Runs alternated stock and fix, six of
each; each sample is 60 seconds. CPU is percent of one core from `/proc`; frames are X11 Damage
notifications counted on the main window and on the three overlays. Two playing samples, one of
each build, fell on a track change, which repaints the main window (about 11-13% CPU, 2 main-window
frames per second) and were excluded.

| State | Measure | v2.13.3 (mean, range) | #836 change (mean, range) |
| --- | --- | --- | --- |
| Playing | Naviamp CPU | 2.5% (2.3-2.7) | 2.5% (2.3-2.8) |
| Playing | KWin CPU | 0.4% (0.3-0.4) | 0.4% (0.3-0.5) |
| Playing | Xwayland CPU | 0.0% | 0.0% |
| Playing | Main-window frames | 0.1/s | 0.1/s |
| Playing | Overlay frames, all three | 1.6/s (1.6-1.7) | 1.6/s (1.5-1.6) |
| Paused | Naviamp CPU | 0.2% (0.1-0.3) | 0.1% (0.1-0.2) |
| Paused | KWin and Xwayland CPU | 0.0% | 0.0% |
| Paused | Overlay frames, all three | 0.1/s | 0.1/s |
| Five minimize and restore cycles | Naviamp CPU time | 5.35 s (4.74-6.29) | 5.21 s (4.61-5.80) |
| Five minimize and restore cycles | KWin CPU time | 3.53 s (3.38-3.77) | 3.57 s (3.51-3.67) |
| Five minimize and restore cycles | Xwayland CPU time | 0.16 s (0.15-0.18) | 0.20 s (0.19-0.21) |
| Playing | Resident memory | 597 MB (567-636) | 624 MB (595-656) |

Steady playing and paused cost is unchanged, the main window is not repainted by the overlays in
either build, and every overlay survived every cycle in both. The minimize and restore cycles, which
re-create the overlays, cost the same in Naviamp and KWin; Xwayland spends about 0.04 s more over
five cycles, consistent with the extra property writes. Resident memory varies by about 70 MB
between runs of the same build; the change averaged 27 MB higher, within that spread, and was higher
in four of six pairs, so a small difference cannot be ruled out at this noise level. The keeper adds
one thread and one X connection.

The title in those runs fit its line, so the title marquee did not run; the overlay frames are the
elapsed time and progress bar alone. A second comparison measured each animation state separately
with a 63-character title that overflows at 1200 x 738. Two screenshots a second apart showed the
title at different scroll offsets. The title marquee was switched with the Now Playing "scroll
track title" setting while Naviamp was stopped; playing and paused were switched over MPRIS. Both
builds played the same track from the same position. The fix build is the current keeper, which
waits on libxcb's event queue. Runs alternated stock and fix, three of each per state, and each
sample is 60 seconds.

| State | Measure | v2.13.3 (mean, range) | #836 change (mean, range) |
| --- | --- | --- | --- |
| Static (paused, title still) | Naviamp CPU | 0.2% (0.2-0.3) | 0.2% (0.1-0.4) |
| Static (paused, title still) | KWin and Xwayland CPU | 0.0% | 0.0% |
| Static (paused, title still) | Overlay frames | 0.0/s | 0.0/s |
| Title scroll only (paused) | Naviamp CPU | 0.5% (0.4-0.6) | 0.5% (0.4-0.6) |
| Title scroll only (paused) | KWin CPU | 6.6% (6.4-6.8) | 6.6% (6.5-6.7) |
| Title scroll only (paused) | Xwayland CPU | 0.6% | 0.6% |
| Title scroll only (paused) | Overlay frames, all three | 37.8/s | 37.8/s |
| Progress only (playing, title still) | Naviamp CPU | 2.8% (2.7-2.9) | 2.8% (2.7-3.0) |
| Progress only (playing, title still) | KWin CPU | 0.6% (0.5-0.6) | 0.5% |
| Progress only (playing, title still) | Xwayland CPU | 0.0% | 0.0% |
| Progress only (playing, title still) | Overlay frames, both | 2.1/s | 2.1/s |
| Combined (playing, title scrolling) | Naviamp CPU | 3.1% (3.0-3.2) | 3.2% (3.1-3.3) |
| Combined (playing, title scrolling) | KWin CPU | 7.3% (7.2-7.3) | 7.5% (7.4-7.6) |
| Combined (playing, title scrolling) | Xwayland CPU | 0.7% | 0.7% |
| Combined (playing, title scrolling) | Overlay frames, all three | 39.9/s | 39.9/s (39.9-40.0) |
| All states | Main-window frames | 0.1/s | 0.1/s |
| All states | Resident memory | 583 MB (561-617) | 579 MB (535-625) |

Every state costs the same in both builds within run-to-run variation, and the main window is not
repainted by any animation. Most of the scrolling title's cost is KWin compositing the overlay at
about 38 frames per second in this virtual machine; that cost is the same
in v2.13.3 and is not changed by this fix. Resident memory was lower with the change this time,
which supports reading the earlier 27 MB difference as run-to-run variation.

## Open

- A packaged release build should repeat the visual checks before release.
- A physical Plasma session was not available; repeat the build comparison there when one is.
- Repeat a workspace move with the overlays shown on GNOME Wayland with the #836 change.
- On plain X11, the overlays stay on the old workspace when Naviamp moves to another one (predates
  #836).
