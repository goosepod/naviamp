# Naviamp Connect Protocol

Status: protocol version 1 implementation in active acceptance; shared protocol, session state
machines, Core pairing runtime and lifecycle controller, Android/Desktop J-PAKE,
authenticated-channel policy, AES-256-GCM, framed TCP,
durable identity proof, Android trust persistence, and Android pairing UI are implemented. Playback
state now has a Core-owned authoritative snapshot projection. Android pairing retains the encrypted
session and supports capability-gated transport, seeking, favorites, repeat, shuffle, and queue
commands with revisioned reconciliation. Connected targets render through the shared phone/Desktop
Now Playing controller surface. Same-source local-to-target queue handoff and controller-side
catalog/Internet Radio playback routing, assisted connection provisioning, and reverse
target-to-controller handoff, automatic trusted reconnect, output selection, and friendly-name,
local-alias, and revoke management are implemented. The Android/Desktop version-1 design completed
its internal protocol and threat-model review on 2026-09-04 after adding two-party freshness to
trusted resumption. Desktop discovery/advertising and secure-value effects are wired; Apple
networking, PAKE, and key lifecycle remain pending and are not covered by that approval.

## Purpose

Naviamp Connect lets one Naviamp device discover and control another Naviamp playback device on the
same local network. Phone and Desktop may advertise controller capability, playback-target
capability, or both. Android TV and tvOS advertise playback-target capability only. The target
remains the authoritative owner of playback, its provider session, queue, playback clock, and
reporting.

The first acceptance topology is a physical Android phone controlling the Android TV emulator. The
same protocol must support Android, iPhone, macOS, Windows, and Linux controllers and playback
targets without platform-specific product behavior. The complete experience checklist is in
[`naviamp-connect-product-plan.md`](naviamp-connect-product-plan.md).

## Version 1 contract

- Discovery advertises `_naviamp-connect._tcp` with only a random instance ID, display name,
  supported protocol range, capabilities, port, and target fingerprint. Provider and account data
  never appear in discovery metadata.
- Every wire message uses a versioned envelope with a session ID, monotonically increasing sequence
  number, and optional request/correlation IDs.
- Protocol negotiation selects the highest mutually supported version. Incompatible peers fail
  before pairing or command exchange.
- Capabilities are negotiated explicitly. A controller rejects unsupported commands locally and a
  target validates them again.
- The target publishes authoritative snapshots with monotonically increasing revisions. Controllers
  ignore stale snapshots and reconcile from the target after reconnect.
- Mutating requests carry their expected target revision. A conflict returns the current snapshot
  rather than applying a command against unknown state.
- Request IDs make completed requests deduplicatable. Reusing an ID for a different command is an
  error. Only absolute, idempotent commands may be retried automatically after reconnect.
- Queue entries use unique occurrence IDs in addition to provider media IDs, preserving duplicates,
  groups, Play Next priority, current selection, position, repeat, shuffle, and playback-profile
  intent.
- Queue handoff and catalog starts are accepted only for a compatible canonical source identity.
  Authenticated stream URLs are never transferred. Targets use their own authenticated provider
  session to create stream requests; compatible transferred metadata may establish the queue
  immediately while target-side enrichment or validation continues asynchronously.

## Version 1 security review — 2026-09-04

**Decision:** Approved for the Android TV preview on Android and JVM/Desktop. This is an internal
architecture and implementation review, not an independent cryptographic audit. Apple transports,
secure storage, and PAKE interoperability remain outside the approval until their adapters and test
vectors exist.

### Protected assets and trust boundary

November 2026 QR connect update (#715):

- **Link.** `naviamp://connect?v=1#n=<name>&h=<hosts>&p=<port>&f=<fingerprint>&o=<offer id>&s=<secret>`,
  with every value percent-encoded in the fragment. `s` is 16 CSPRNG bytes (base64url, no padding),
  `o` is the offer's pairing session ID, and `f` is the 64-hex identity fingerprint, which identifies the
  device (no separate device ID). `NaviampConnectLinkOffer` validates every field, refuses repeated
  fields, and redacts the secret. Symbols use byte mode at error-correction level M.
- **One offer.** The code and the QR secret are issued together. They share the offer's lifetime and
  session ID, and both are replaced when the offer is used, expires, or the panel closes. The QR is shown
  only next to the code.
- **Handshake.** `NaviampConnectHello.pairingOfferId` is additive. When it is present, the target uses the
  QR secret instead of the six digits as the J-PAKE password. The transcript binding, identity proofs and
  key confirmation are unchanged. The controller also requires `offer.identity.identityFingerprint == f`
  and `offer.pairingSessionId == o`. An earlier, used or closed offer gets a plaintext `PairingExpired`
  error before the target closes, so the scanner can say the QR was replaced. That rejection is not a
  failed attempt, and the code on screen keeps working. A wrong secret fails J-PAKE and counts as a
  failed attempt, like a wrong code. Only targets that show a QR receive the field, so older peers never
  see it.
- **Routes.** The scanner tries the addresses of a discovered target with the scanned fingerprint first,
  then the QR's hosts (from the listener's interfaces). If the QR has no hosts and the device has not been
  discovered yet, it searches briefly.
- **Platforms.** Encoding, decoding, validation, rendering and the scan flow are shared. Android supplies
  only the camera preview, its permission prompt and `naviamp://connect` intent delivery. Desktop shows
  the QR and has no scanner.

November 2026 presence update (#716):

- **Port.** A target listens on the fixed default port `NaviampConnectDefaultListenPort` (42430) so
  that a trusted controller can find it again after a restart. When that port is busy, the listener
  falls back to an OS-assigned port. The QR link and the "Can't connect?" help always show the port that
  is actually bound.
- **Resume purposes.** `resume_hello` carries an optional `purpose`: `presence`, `forget`, or absent
  (an ordinary control session). The purpose is bound into the resumption cipher context on both sides,
  so a tampered purpose fails key confirmation. Presence and forget never open a control session.
- **Messages.** A `presence` resume is answered with `presence_status`: a state (Idle, Playing or
  Paused) and an optional title and artist, each at most 200 characters. A `forget` resume is answered
  with `forget_complete` after the target has removed its trust for the controller and released that
  controller's sessions. A `resume_refused` reply is sent only when the target has no trust record for the controller. It
  carries the target's public identity and its signature over the controller's fresh nonce, the
  controller's full identity (device ID, fingerprint and public key, as sent in its resume hello) and
  that identity. An unreadable credential still closes the connection silently.
- **Capability gate.** Targets advertise the `presence` capability token. Controllers send the new
  purposes only to a target that advertises it, and targets only send the new messages in reply to those
  purposes, so older builds never receive them. Protocol version stays 1.
- **Presence monitor.** While the playback picker, Devices settings, or the Connect screen is visible, a
  controlling device runs discovery and queries each trusted device, refreshing every 15 seconds. A
  query times out after 3 seconds, and a device must be missing from discovery for a 2 second grace
  period before it is asked at its last known endpoint, asking up to four saved addresses per query and moving on to the next ones at each refresh. It shows
  Offline only after every saved address has failed since the device last answered;
  a device that cannot be asked at all (an older build, or one never seen to advertise `presence`)
  shows no status and can still be chosen. Statuses are Available, Playing, Paused, Offline, and
  Connect again. The monitor never opens a control session.
- **Manual endpoints.** Reconnecting at an address keeps the capabilities from the device's last
  authenticated advertisement, so a device reached only over a Tailnet is still asked for presence and
  told to forget at that address.
- **Target bound.** A target authenticates and answers a `presence` or `forget` resume within 3
  seconds, because it handles incoming connections one at a time.
- **Stored trust.** The trust store never writes the `Presence` capability value, which 2.12 and
  earlier cannot decode. It stores `answersPresence: true` on the endpoint instead (older builds
  ignore unknown keys) and restores the capability when loading.
- **Forget.** Either side may forget the other. The forgetting device removes its own trust and tells
  the other device with a `forget` resume when it can reach it. A verified `resume_refused` reply marks the row
  Connect again and stops automatic retries.
- **Last used.** The trust store keeps the last chosen playback device (`lastOutputDeviceId`) on this
  device only. It is shown as "Last used" and never causes a connection at launch.
- **Play on.** The picker offers Continue on a device, bounded to a 30 second request, and only while
  the local track is unchanged. The play state is read when the queue is handed over; buffering counts as playing, as for Cast. When the device is signed in to a different source, the picker shows
  "Sign in <device> first"; the retry waits up to 15 seconds for the device's source to match.
- **Advertising.** DNS-SD is advertised only while Naviamp is in use (foreground, playing, in a session,
  or showing a code) and either a trust record exists or a code is visible. The listener stays open in
  the background. On Android, Activity start and stop drive the foreground state, and a launch without an Activity (the
  playback service) starts in the background. Android and Desktop
  discovery `refresh()` re-resolves services that were already found, so a device that starts showing a
  code appears without reopening the screen. On Android a resolve that answers after its service was lost,
  or after the service was lost and found again under the same name, frees the native slot but is not published.
- **Verified refusals.** The controller accepts `resume_refused` only when the identity matches the
  saved trust and the signature verifies over its own nonce and its own full identity. A refusal
  about another controller key with the same device ID, a refusal from another device now at the
  same address, a replayed refusal, or one signed by another key counts as an unreachable address: the
  remaining addresses are tried and automatic retries continue. A verified refusal never deletes trust;
  the user can still reconnect manually.

November 2026 full sign-in update (#714):

- **Advertised additively.** A target sets `Welcome.accountTransferSupported` when it can receive and
  serve a full account transfer. Controllers send the new commands only to such a target; older
  targets keep the single-account `offer_connection_provisioning`. Protocol version stays 1, and no
  capability enum value was added (older peers reject unknown enum values).
- **Payload.** `NaviampConnectAccountTransfer` carries the shared `SettingsSyncDocument` (profiles and,
  when chosen, portable preferences; no secrets, no certificate paths) plus one
  `NaviampConnectAccountCredential` per profile: a password or an API key, secret header values, and
  the Aurral companion password. Session tokens (Subsonic token/salt, Navidrome native session,
  Jellyfin device-bound token) never travel. Accounts without a password or API key are listed as
  `NeedsPassword` (the sending device may supply one) and certificate-file accounts as
  `SetUpOnDevice`. Every credential type redacts itself in `toString`.
- **Send:** `offer_account_transfer` → `account_transfer_result` (per-account Added, Updated,
  NeedsPassword, SetUpOnDevice, Failed). **Pull:** `request_account_transfer` →
  `account_transfer_payload`. Both commands require `ConnectionProvisioning`, are non-idempotent, and
  are never retained for replay.
- **Receiver policy (Core).** Each account is validated and saved without switching the active
  account; the same provider + server + user updates the receiver's account (keeping its library
  choice and name) and nothing is deleted. Settings apply only when chosen, through the settings-sync
  normalization, keeping the receiver's device-local fields. The sender's active account is then
  activated; a receiver that had no account activates the first one saved. The receiver never
  prompts.

November 2026 one-flow update (#713) — supersedes the September 10 consent rules below:

- **Presence vs. code offer.** A target with any trust record keeps its listener and DNS-SD
  registration alive for trusted resumption without generating a code. A code exists only while the
  user keeps the *Let another device connect* panel open (or the TV first-run screen is shown); it
  regenerates on expiry and after each failed attempt, and five failures pause new codes for 30 s.
  Trusted resumption validates against the presence advertisement and never consumes the code.
- **Showing a code is the consent.** A pairing request can exist only while a code is shown, so it
  is approved automatically; there is no approval prompt. Every authenticated session therefore came
  from a displayed code or a trusted device, and the target applies its provisioning offers without
  approval (validation and rollback are unchanged). `NaviampConnectInitialSetupAuthorization` was
  removed.
- **Discovery TXT `code`.** `"1"` while the device is showing a code, `"0"` for presence only; a
  missing key (protocol-v1 targets) means it may be showing one. Controllers list `code=1` and
  missing-key devices as *Nearby*. When six digits are typed, a single `code=1` device is chosen
  automatically (waiting up to 5 s for one to appear); a missing-key device is never chosen without a
  tap, so a device that briefly drops off discovery never sends the code to another device.
- **Additive Welcome fields.** `initialSetupAllowed` is `true` only when the target supports
  provisioning and has no saved accounts, so a v1 controller still sets up an empty target but never
  replaces a configured one. `hasSavedAccounts` (nullable) tells the controller whether to preselect
  sign-in in its post-connect sheet. Controllers no longer provision automatically; the user chooses
  *Sign it in*, *Play on …*, or *Done*.
- The protocol version remains 1: these changes are additive and v1 peers keep pairing and resuming.

September 10 consent update (historical): explicitly choosing **Show pairing code** authorizes one live
code-authenticated peer to pair. On an empty target, that same action also authorizes initial
source and portable-settings provisioning in the resulting authenticated session. The UI explains
this before displaying the code. Background advertisements and trusted reconnects never create this
authorization. The primitive and durable identity proofs are unchanged; the consent policy is now
owned by `NaviampConnectInitialSetupAuthorization` in Core.

The grant is bound to the displayed offer and authenticated session, expires at the original code's
five-minute deadline, and is consumed by successful setup or revoked on session closure/cancellation.
The target must have no active source, saved connections, or connection attempt when the code is
shown, when pairing completes, and when automatic provisioning is accepted. A configured target,
a later source replacement, or an older peer's manual offer still requires explicit target approval.
Invalid provider credentials leave the source/settings unchanged and permit a corrected offer only
within the same live grant. After expiry or disconnection, show a new code and pair again for
automatic initial setup; trust resumption itself cannot refresh the grant.

- The pairing code, PAKE/session roots, resumption credentials, durable private identity keys,
  provider credentials, authenticated commands, authoritative queue/playback state, and transferred
  library metadata are protected assets.
- DNS-SD records, display names, instance IDs, protocol/capability ranges, listening ports, public
  identity keys/fingerprints, and non-secret trust records are public local-network metadata.
- Pairing establishes trust in one durable peer identity. After pairing, that trusted controller is
  authorized for every capability the target advertises. Initial provisioning additionally requires
  the live empty-target grant above; other provisioning requires a separate target approval.

September 10 validation: the shared grant tests cover offer/session identity, configured targets,
expiry, completion, cancellation, and resumption isolation. The Android TV emulator runs the actual
Core target and an emulator-restricted synthetic Core controller through password recovery,
automatic setup, failed-source rollback, trusted reconnect without export, and later manual-approval
rejection. Separate SQLite/Keystore instrumentation verifies credential persistence. All 1,480
app/domain/presentation JVM tests and Android/iOS compilation pass; see the
[TV follow-up evidence](ANDROID_TV_FOLLOW_UP.md#initial-connect-setup).

### Attacker model and required properties

Version 1 defends against a passive listener and an active unauthenticated attacker on the local
network who can discover, connect, drop, delay, reorder, replay, alter, and inject packets or spoof
DNS-SD metadata. It requires:

- the six-digit display code never to cross the wire and each approved PAKE attempt to consume it;
- explicit target consent by displaying a live code, or visible per-peer approval, before PAKE work begins;
- PAKE confirmation plus durable ECDSA proofs binding protocol version, session, ordered identities,
  public keys, fingerprints, and controller/target roles;
- independent directional AES-256-GCM keys and nonce prefixes, contiguous sequence enforcement,
  bounded frames, and fail-closed authentication/session/payload handling;
- a fresh controller challenge and fresh target nonce for every trusted resumption, both
  length-delimited into the resumed session ID and therefore the AEAD derivation context;
- exact trust pinning to the peer device ID, public key, and fingerprint, with mutable names and
  capabilities excluded from cryptographic identity; and
- capability checks, target-revision conflicts, occurrence IDs, source-identity validation,
  request de-duplication, and idempotence-limited retry after authentication.

During this review, the original resumption flow was found to rely only on a target-generated
session ID. A recorded target offer could therefore be replayed to a controller and induce reuse of
an earlier resumption key/nonce schedule. Version 1 was still unreleased, so its resume hello/offer
contract was corrected in place: the controller now sends a CSPRNG-backed challenge, the target
echoes it, both peers contribute fresh values to the session/AEAD context, and a mismatched or
recorded offer is rejected before channel construction. A regression test exercises that replay.

### Key and credential lifecycle

- Android identity private keys and the credential-wrapping key are non-exportable Android Keystore
  keys. Desktop identity and resumption material use the existing OS-backed credential protector.
- The PAKE root retained for resumption is stored separately from the public trust record, copied
  defensively at the Core boundary, and cleared from mutable buffers after use where the runtime
  permits. Revocation removes the corresponding resumption credential.
- Every initial pairing uses fresh J-PAKE ephemeral values. Every resumed channel uses fresh
  controller and target contributions; direction, protocol version, and the resulting session ID
  are bound into key derivation and authenticated data.
- Loss or replacement of a device identity fails pinned resumption and requires explicit re-pairing.
  Version 1 does not silently migrate or accept a changed public key.

### Accepted limitations and non-goals

- Availability is not guaranteed. A local attacker may flood discovery/listeners, suppress traffic,
  or repeatedly cause failed connections. Bounded frames, deadlines, single-use approval, and
  rate-limited invalid attempts limit resource use but do not prevent denial of service.
- Discovery reveals a device name and stable public fingerprint while pairing/target advertising is
  active, and encrypted traffic still reveals timing and frame sizes.
- A compromised trusted controller may issue every negotiated command and view the state exposed to
  controllers. A compromised target receives any provisioning secret the user explicitly approves.
  Revocation is the recovery mechanism; per-command authorization is not a version-1 goal.
- Resumption credentials are long-lived bearer secrets and do not provide forward secrecy if an OS
  secure store is later compromised. Re-pairing rotates them; automatic ratcheting is deferred.
- Rooted devices, process-memory compromise, malicious provider servers, and weaknesses in the OS
  Keystore/Keychain/credential service or reviewed cryptographic libraries are outside the protocol
  boundary. Apple support requires its own implementation review before general availability.

## Pairing and transport security

The short code shown on the TV must bootstrap a reviewed password-authenticated key exchange. The
code is consumed by the pairing operation and is never sent as an ordinary password, serialized in
protocol messages, logged, or retained in controller state. Pairing additionally requires:

- explicit TV consent to display a live code, or visible per-peer approval;
- expiring codes and rate-limited attempts;
- mutual device authentication and explicit key confirmation;
- channel binding between pairing and the encrypted session;
- authenticated encryption and replay protection for every session;
- durable private keys and session credentials stored through Keystore, Keychain, or the Desktop
  secure-value adapter; and
- revocable, non-secret trust records that may be listed and renamed in Settings.

Android and Desktop use one Kotlin adapter over Bouncy Castle's Java J-PAKE implementation, based
on [RFC 8236](https://www.rfc-editor.org/rfc/rfc8236.html), with the NIST 3072-bit group. Its third
round performs mutual explicit key confirmation before Core releases any session secret. Naviamp
then derives a distinct 256-bit session root with HKDF-SHA-256, binding the protocol version,
pairing-session ID, ordered device identities, roles, and all six canonical round payloads. The
short-code input is cleared after Bouncy Castle takes ownership; transcript buffers and the derived
secret have explicit destruction paths. Malformed, reordered, cross-session, wrong-code, and
tampered exchanges fail closed.

This is the approved Android/Desktop primitive, not a cross-platform completion: Java cannot serve
Kotlin/Native Apple targets, so an interoperable reviewed Apple implementation and test vectors are
still required. The previously evaluated RustCrypto SPAKE2 package is not being used.

Naviamp will not implement a PAKE or other cryptographic primitive itself. Android playback commands
now remain on the retained authenticated session and run through shared executors and authorization
policy. Connection provisioning is capability-gated, encrypted inside that retained session, and
requires either the session-bound initial-setup grant or explicit target approval. Core excludes
local certificate paths and device-only settings,
validates the offered connection through the normal provider owner before saving or applying
portable settings, and preserves the existing source if validation fails. Completed provisioning
requests deliberately cannot be replayed or retained in the request-deduplication cache. The target
returns an encrypted provisioning result so the controller reports validation success, failure, or
rejection instead of remaining on the approval prompt.

The additive `welcome.initialSetupAllowed` flag defaults to false for older peers. A new controller
only automatically offers setup after code pairing with this flag and the provisioning capability;
resumption does not initiate provisioning. Offers carry `initialSetup` (default false) and a random
`setupId`; results echo `setupId`. The controller accepts results only for its current pending setup
on that authenticated session, with an uncorrelated-result fallback only for legacy manual setup.
There is one outstanding setup per side. Writes are bounded to ten seconds, target validation to
45 seconds, and controller completion waiting to 60 seconds. Disconnect cancels outstanding work;
late results cannot update a replacement session. Provisioning is never replayed on reconnect.

Controllers reuse a provider's dedicated reusable-credential export. If the password is absent,
the shared masked prompt explains its purpose, validates it against the current saved source, and
lets the provider's existing protected store retain it after successful authentication. Failed or
cancelled validation restores connection status and leaves playback/cache intact. The password is
not placed in settings, saved UI state, or diagnostic status. A stale password can be re-entered
after target validation fails; transport/provider failures also retain the explicit setup retry.

After J-PAKE confirmation, Android and Desktop derive independent controller-to-target and
target-to-controller AES-256-GCM keys and nonce prefixes from the session root. Core binds protocol
version, pairing-session ID, sequence, and direction as authenticated data, requires contiguous
directional sequence numbers, and closes the channel on authentication, replay, gap, session, or
payload failure. The JVM/Android socket effect uses a bounded four-byte big-endian frame length and
contains no pairing or command policy.

Successful initial pairing also retains the confirmed PAKE root behind Core's secure-value
boundary, separate from the non-secret trust record. While the TV explicitly advertises pairing
mode, a remembered controller may use that credential to open a fresh session without another code
or another trust record. The resume exchange binds both durable identities, the advertised target
fingerprint, fresh controller and target contributions, and encrypted mutual confirmations into the
new session; a replayed offer, missing/mismatched credential, or changed identity fails closed.
Android encrypts this credential with an AES-GCM key held in Android Keystore before persisting it.

Each peer then signs one canonical proof binding the negotiated protocol, pairing-session ID,
ordered controller and target device IDs, fingerprints, and public keys. Core verifies that each
fingerprint is actually the SHA-256 digest of its supplied public key, validates the ECDSA proof,
and requires a final encrypted acknowledgement from both sides before creating trust. A target
removes the display code from retained state when approval begins; a failed handshake requires a
fresh pairing attempt rather than retaining the code.

## Platform boundaries

Shared Core owns advertisements as data, discovery state, pairing and trust state, compatibility,
commands, authoritative snapshots, retries, reconciliation, handoff validation, and all user-facing
status policy.

Hosts provide only the native effects that cannot live in common Kotlin:

- Android: DNS-SD/mDNS through `android.net.nsd.NsdManager`, local-network permission behavior,
  sockets, and Android Keystore operations.
- Apple: Bonjour/Network framework discovery, local-network privacy declarations, sockets, and
  Keychain operations. Local-network privacy must be verified on physical Apple hardware because
  the simulator does not model it completely.
- Desktop: the selected OS/JVM DNS-SD, socket, and secure-value implementations.

Discovery does not imply trust. A target advertises `code=1` only while its code is shown and
otherwise only presence for already-trusted peers; discovery alone never enables commands or
connection provisioning.

## Delivery sequence

1. Shared versioned protocol, pairing/session state machines, validation, and deterministic fake
   transport tests. **Implemented.**
2. Shared discovery/advertising coordinators and narrow native DNS-SD adapters, with no command
   policy in the host. **Shared coordinators plus Android browsing/registration and Desktop JmDNS
   browsing/registration are implemented. Android DNS-SD lifecycle is verified on the physical
   Pixel and TV emulator, while multicast across the emulator boundary is environment-dependent;
   Desktop-to-TV-emulator live interoperability is complete and Apple remains pending.**
3. Reviewed PAKE, identity, secure-storage, and encrypted-session adapters. **Android/Desktop
   J-PAKE, AES-256-GCM, bounded framed TCP, Core pairing orchestration, and Android Keystore identity
   implemented; Android durable trust persistence is implemented; Apple adapters remain pending.**
4. TV pairing UI and phone/Desktop playback-target selection, permission, expiry, revoke, and
   recovery flows.
   **Android TV pairing/approval and Android phone discovery/code entry are wired to the shared Core
   lifecycle. Shared output selection, self-name/local-alias editing, revoke, and automatic trusted
   reconnect are implemented. Desktop-to-TV-emulator live acceptance is complete. Stronger
   diagnostics/recovery presentation and Apple host wiring remain.**
5. Shared playback projection, target command executor, and shared remote Now Playing controller
   surface wired to the existing shared playback owner. **Implemented for transport, seeking,
   favorites, repeat, shuffle, queue selection, Play Next, reorder, removal, catalog playback, and
   Internet Radio.**
6. Assisted connection provisioning and same-source atomic queue handoff. **Implemented in shared
   Core, including session-bound initial setup consent, explicit approval for later replacement,
   portable-settings filtering, failure rollback, and
   controller-to-target plus target-to-controller transfer.**
7. Physical Pixel controller to Android TV emulator acceptance, followed by the capability-based
   phone/Desktop controller-and-target matrix and Apple targets.

## Current test coverage

The common tests cover protocol negotiation, serialization, source matching, snapshot validation,
code lifetime and rate limiting, explicit TV consent, capability rejection, request deduplication,
revision conflicts, stale-snapshot rejection, local target mutations, reconnect retry rules, and
same-source queue/catalog rejection, atomic queue replacement, source-identity projection, and
catalog action routing. JVM tests additionally complete matching-code J-PAKE exchanges,
compare derived secrets, verify caller-code and secret destruction, and reject wrong codes, altered
confirmations, malformed payloads, out-of-order rounds, and cross-session messages. Android
instrumentation additionally covers DNS-SD translation,
registration and browse lifecycle on both Android devices, and a durable Keystore EC
identity whose signatures verify against its exported public key. The complete matching-code
J-PAKE exchange also passes on the physical Pixel 10a, including confirmation and equal 32-byte
session roots for both roles. JVM coverage additionally verifies bidirectional authenticated
envelopes, directional key separation, session binding, replay/gap rejection, tamper rejection,
secret destruction, bounded TCP framing, clean peer closure, and oversized-frame rejection. The
bounded framed-TCP effect also round-trips in both directions on the physical Pixel 10a. The
complete Android pairing path also passes from the physical Pixel controller to the Android TV
emulator target with separate Keystore identities and encrypted Play, queue handoff, provisioning,
Internet Radio, and album commands. The emulator's private NAT address required a temporary
test-only host TCP relay and explicit-host test route because multicast and direct TCP do not
reliably cross that boundary; both protocol endpoints remained on the actual devices. The shared
settings surfaces compile for
Android, Desktop/JVM, and iOS Simulator ARM64. Android now injects the real effects: the TV
Controllers page starts a bound listener, advertises its actual port and identity, displays the
short code, and now uses explicit code-display consent for initial setup (the earlier September 4
smoke used separate approval); the standard Android settings page discovers targets
and accepts the code. A production smoke run verified both screens on the TV emulator and physical
Pixel 10a. The emulator's NAT topology prevents a physical phone from directly reaching its private
target address. A test-build endpoint override now bridges only that route, allowing the ordinary
phone/TV product UI to exercise pairing, remembered reconnect, output switching, and remote
playback while leaving production discovery, trust, protocol, and playback behavior unchanged.
The retained-session acceptance now sends encrypted Play, a same-source queue handoff, a same-source
album start, an Internet Radio station start, and a provisioning offer, verifying acknowledgements
and authoritative updated snapshots on the physical Pixel 10a. Common tests cover remote
Now Playing projection and translation of shared UI actions into absolute Connect commands; Android,
Desktop, and iOS Simulator builds compile the same controller surface.

On 2026-09-02, the physical Pixel 10a and Android TV emulator retained their existing trust across
app updates, reconnected without pairing, switched from TV output back to the phone without stopping
the TV, and selected the remembered TV again from Now Playing. The controller menu correctly marked
the active output, kept **Stop controlling** first, and both crash buffers remained empty. A separate
first-Play run began with different phone and TV queues, atomically installed the phone's 38-item
queue on the TV, started the selected track through the TV's native BASS engine, and then accepted
phone Pause and Resume commands.

Presence (#716) is covered by `NaviampCoreConnectPresenceTest` and `NaviampCoreConnectContinueTest`
(presence monitor, forget on both sides, Continue on and the sign-in retry), additions to
`NaviampCoreConnectControllerTest` and the shared peer harness, `NaviampConnectProtocolTest` and
`NaviampConnectDiscoveryMetadataTest` (purposes, messages, capability token),
`NaviampConnectResumptionRuntimeTest` (real-crypto purpose binding), `NaviampConnectDiscoveryControllerTest`
and `NaviampConnectTrustRepositoryTest` (refresh, last output), `NaviampConnectDevicesSettingsTest` and
`NaviampPlaybackOutputPickerDialogTest` (device rows and the picker), and
`DesktopNaviampConnectEffectsTest`.
