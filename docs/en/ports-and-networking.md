# Ports and networking maintenance

> **SPIG Harness (this fork):** build 359 / DSH `0.2.2-rc.5` / `dsh.android.client.sig` (debug; parallel `.sig.debug`), with no in-app auto-update (new versions are published in [GitHub Releases](https://github.com/spigknot/SPIG-Harness/releases)). The DSHA versions, package, certificate, Release and CI references below are upstream baseline; the current fork build and identity follow the README / spig-rc5.

> Build191/1640 merge revision: the device bridge prefers3090 and, only on address-in-use, tries3091–3099. This installation's `.bridge_port`/environment discovery selects its current port while token and generation/port fences remain required. Web dynamic ports, LAN3081 and the independent recovery broker are separate services. The [current checks and unverified scope](releases/v0.2.1-rc.2-build191-sunset-merge-20261023.md) supersedes build190's fixed-bridge description below, without transferring old device evidence.

> Fail-closed discovery: every guest bridge client (`bridge-port.cjs` and its plugin copies, `adb-shell.py`, `dns-compat.cjs`) accepts only this installation's published `/root/.dsh/.bridge_port` or an explicit `DSHA_BRIDGE_PORT`. When neither is readable (bridge stopped, bind failed or not yet published) it reports `BRIDGE_PORT_UNAVAILABLE` and sends no request or token; it never falls back to 3090. Any port in 3090–3099 may belong to another DSHA installation on the same device, so guessing would hand this installation's credential to another app.

Verified: 2026-10-21. This page translates the build190 source review associated with the F10 documentation baseline. It explains how to use, diagnose, and maintain port handling. Current delivery identity and subsequent changes belong to the [release introduction](release-introduction.md).

The application runs DSH 0.2.2-rc.5. See [runtime engines](runtime-engines.md) and [DNS configuration](dns-configuration.md) for those separate concerns. A port, authentication credentials, and a Web generation are three distinct fields; none proves either of the others.

## Identify the endpoint first

| Purpose | Current address or source | Owner |
|---|---|---|
| DSH Web backend | Fixed `127.0.0.1:3080` by default (`fixed`; explicit `auto` may still be dynamic) | Fixed-3080/automatic Web port in Configuration |
| DeepSeek OAuth callback | `/oauth/callback` at the origin recorded when login starts; a temporary route on the current DSH WebServer, forwarded through the proxy for LAN access | Official account login state machine |
| Android capability bridge | Prefer`127.0.0.1:3090`, then3091–3099 on address-in-use; additionally try`::1` at the same port. Guest discovery uses this installation's state | `HttpShellService` |
| LAN Web proxy | Same number 3080, one socket per address (e.g. `192.168.1.5:3080`), never `0.0.0.0:3080`; legacy app keeps 3081, historic 3082 reserved but unbound | LAN access switch in Configuration |
| Wireless ADB pairing | Temporary port shown by Android's pairing dialog | Device capability authorization / ADB pairing page |
| Wireless ADB connection | Android's wireless debugging page and discovery results | ADB connection management |
| ADB server on another computer | Local TCP 5037 by default; part of the computer's ADB connection | Outside the DSH Web service |

3081, 3082 and 3090–3099 are reserved and cannot be selected as manual Web ports. `5555` is a historical ADB connection fallback, not a fixed port for modern Android wireless debugging. The computer's ADB server and the phone's adbd pairing/connection services are separate endpoints. See the [Android ADB architecture](https://developer.android.com/tools/adb#howadbworks) for the role of 5037.

DSHA device scripts use the `adb_shell_wifi` TLS client; they do not pass the Web port to ADB. Changing a Web port neither completes ADB pairing nor turns a pairing port into a Web address. In [Constants.java](../../app/src/main/java/com/deepseekharness/app/util/Constants.java), `DSH_WEB_PORT=3080` is the current default fixed listener (`127.0.0.1:3080`); the LAN proxy shares the number on per-address sockets. The on-phone WebView authenticates through the internal BrowserAuth exchange without a copied token; LAN needs the password bootstrap plus its `dsha_lan` cookie (per-device, see [LAN](lan.md)). A busy fixed 3080 fails visibly (`WEB_PORT_IN_USE` / `EADDRINUSE 127.0.0.1:3080`) without killing the occupant or silently switching ports.

OAuth does not open a separate temporary listening port. The locked `@deepseek-ai/dsh-deepseek-account-platform` registers its callback through the current `webServer.register()` and places the origin recorded at login start into that attempt's `redirect_uri`. Stopping, restarting or changing the actual origin during login can invalidate the old callback address. Start a new login from the current page; do not rewrite the old callback port, replay its code or bypass state/PKCE. See the [dependency lock](../../tools/dsh-runtime/package-lock.json) and [real dynamic-port callback test](../../tools/test-deepseek-native-oauth.mjs). Plugin-list blocking and an invalid old callback are separate conditions; a connection-timeout screenshot alone cannot identify which occurred.

## Selection in automatic mode

Web port configuration supports `auto` and `fixed`. Automatic mode passes request value `0` to the selector:

1. Try the previously successful actual port remembered locally for this request, if it is valid, unreserved, and locally bindable.
2. Otherwise pass `--port 0` to DSH.
3. DSH lets the operating system allocate a port when it actually listens.
4. Record the actual port only after a valid official authentication startup line from this process is read.

Automatic mode promises neither a different nor an identical port on each run. It does not choose a random number, close a probing socket, and assume continued ownership. Probing a remembered port is also not proof that the later listener will succeed: another process can win the race. The selector only attempts a local bind; it does not identify the occupying process or send credentials to it.

Implementation:

- [WebPortSettings.java](../../app/src/main/java/com/deepseekharness/app/util/WebPortSettings.java): policy and migration.
- [WebPortPolicy.java](../../app/src/main/java/com/deepseekharness/app/util/WebPortPolicy.java): availability and authenticated-port checks.
- [WebLifecycleController.java](../../app/src/main/java/com/deepseekharness/app/core/WebLifecycleController.java): selection, launch, and publication of this run's result.

## Fixed 3080, manual ports, and fallback memory

Fixed 3080 (default): `--host 127.0.0.1 --port 3080`. An occupied port fails visibly (`WEB_PORT_IN_USE` / `EADDRINUSE 127.0.0.1:3080`) without killing the occupant, silently switching ports, or replaying the launch (`WebPortPolicy.chooseFixed`).

Manual mode accepts 1–65535 except 3081, 3082 and 3090–3099 (3080 is the fixed default itself). It stores a preference, not a guarantee that the port can listen. If the preferred port is occupied before launch, selection first tries the locally remembered successful fallback associated with that preference. If that is unavailable too, the selector returns `0` for dynamic listening. Success on a fallback does not overwrite the user's preferred value.

Old configuration without an explicit `web_port_mode` is interpreted as follows:

- Legacy 3080 or a missing/invalid value becomes fixed 3080 (new default).
- A legacy reserved port (3081/3082/3090–3099) becomes automatic mode (it can never be a fixed Web listener).
- Any other valid legacy port remains manual.
- A valid explicit `auto` or `fixed` is respected.

Save, stop Web normally, and start it again to apply the policy to a new listener. Editing the field does not move an already running page.

## Bind authentication to this run's actual port

The production launch command includes `--host 127.0.0.1 --port <selected value>`. `0` requests allocation; it is not a browsable port. The actual address comes from this process's complete official `dsh web: ...` startup line. It must parse as exactly `http://127.0.0.1:<port>/?token=...`. With a fixed launch value, the returned port must also match that value.

Reserved ports, forged URLs in plugin output, partial token lines, or conflicting official lines cannot become a ready address. Do not send an old token to a sequence of unknown ports looking for a service that resembles DSH. An open port, HTTP 200, or a still-visible old page does not prove that a new Web process is ready. Waiting for authentication is not itself failure, and slow startup does not authorize replaying business work. Main distinguishes authenticated backend readiness from actual page readiness.

Related implementation:

- [WebLaunchCommand.java](../../app/src/main/java/com/deepseekharness/app/util/WebLaunchCommand.java).
- [DshAuthUrl.java](../../app/src/main/java/com/deepseekharness/app/util/DshAuthUrl.java).
- [WebOutputSession.java](../../app/src/main/java/com/deepseekharness/app/core/WebOutputSession.java).
- [LanAuthBridge.java](../../app/src/main/java/com/deepseekharness/app/core/LanAuthBridge.java).

## Bind races and the recorded retry boundary

Pre-launch fallback selection and dispatching another process after a bind failure are different operations. In the reviewed F10 source, `WebPortPolicy.retryBindRace` defines these conditions:

- The current listen request is greater than zero and has not already been retried.
- Authentication has not completed, and the conflict refers exactly to this requested port.
- This run's guest has been confirmed to have exited.
- `onlyBindConflict` additionally requires a single explicit official bind conflict without a plugin failure.

**The F10 production Java reviewed for the original page did not call these two retry predicates.** Unit tests for the predicates therefore did not establish an automatic production retry. That baseline had `choose` pre-launch probing and fallback/dynamic selection. Preserve an actual `EADDRINUSE` diagnostic and follow recovery and normal stopping before a user starts again. The current delivery's automatic-port changes must be read with the [release introduction](release-introduction.md) once their final scope is frozen.

Any integration of retry must include the lifecycle call, exit proof, and actual regression coverage. A timeout, unknown exit, or plugin error never authorizes replaying a launch or committed business work. Never kill an occupant by port, process name, or bare PID.

## F12 plugin-delay investigation and automatic ports

The native plugin helper executes guest commands; it does not use Web HTTP or WebRPC's current Connection. Web Plugin Manager uses the current Connection. In the controlled actual Host, enabling and disabling the official voice plugin retained the same HTTP object and port. Existing evidence identifies expensive synchronous content hashing blocking Node's event loop. It does not explain every phone symptom or prove that automatic ports caused the plugin freeze.

Automatic `--port 0` and reuse of a still-available local successful port remain. This symptom does not justify removing automatic mode. An actual port change creates a different browser origin; draft/image recovery, the temporary OAuth callback route, the LAN proxy, and the current generation retain their own identity rules. A plugin toggle alone does not establish a changed port or new permission. See [plugin runtime and permissions](plugin-runtime-and-permissions.md) for asynchronous content proof and independent native refresh, and the [F12 record](releases/v0.2.1-rc.2-build190-fix12-20261021.md) for the batch. Host timings do not establish phone performance.

## Local memory and backup scope

`ConfigStore` stores a successful fallback in `web_fallback_for` + `web_fallback_port`, and records `web_origin_ports` for explicit old-origin draft recovery. These values are saved only after valid authentication is published when automatic mode or a fallback was used. They are not a complete audit of historical listening ports.

Portable `port` / `portMode` configuration can express a preference. Local fallback memory, old-origin lists, the current generation, and credentials do not thereby gain authority on another device. Restoring “manual 45678” means a preference, not availability or authentication. Recheck LAN, the capability bridge, and ADB under their own local rules. Do not put token-bearing URLs in public reports, command arguments, or synchronized configuration.

## LAN shares number 3080 per address and forwards to the actual backend

After LAN is enabled, its proxy starts only with valid BrowserAuth for the current generation. The current app shares number 3080 with the backend: one socket per usable address (Wi-Fi, VPN/mesh, Ethernet, cellular/hotspot and usable IPv6 simultaneously), never the conflicting `0.0.0.0:3080` wildcard and never loopback — `127.0.0.1:3080` belongs exclusively to the local backend, before it starts and across its restarts; holding only loopback never counts as a bound listener. The legacy app keeps 3081 and historic 3082 stays reserved but unbound. A busy address is skipped visibly without falling back to another port or killing the occupant; no bindable address is a visible failure. Address selection is global usable unicast (no longer restricted to RFC1918/CGNAT, no interface-name filtering, no DNS). Serving is global-plus-exceptions: a global policy (`password`, default, or `open on all interfaces` with explicit confirmation) plus per-interface inherit/password/open/off; new interfaces inherit the global automatically; the policy is enforced on the accepting socket's local address. The backend is this run's authenticated `127.0.0.1:<actual Web port>` (fixed 3080; explicitly `auto` backends stay dynamic internally while the user address stays 3080); an unknown backend without this generation's BrowserAuth never starts and never receives credentials. A listener captures the backend port and generation together; late callbacks cannot mix snapshots. An enabled switch is not proof of successful binding. Network changes, OS local-network permission, and routing isolation may still prevent access; appearing interfaces are rebound automatically while kept ones retain their sessions.

LAN uses its own token/cookie and does not expose the DSH startup token or backend BrowserAuth to remote clients. The proxy authenticates internally using this run's in-memory BrowserAuth; stopping or changing generation invalidates old snapshots. Browser Host, Origin, Cookie, and related fields are rewritten for backend loopback semantics. Host checking stays a strict numeric match against the accepting socket (`192.168.1.5:3080`, IPv6 bracketed as `[2001:db8::2]:3080`): `127.0.0.1:3080` or `localhost:3080` on a LAN socket is 403, and hostnames are rejected by default because no DNS is consulted; use numeric IP URLs instead. The operator may explicitly allowlist hostnames per interface (e.g. a Tailscale MagicDNS name): an allowlisted interface then accepts `name:3080` (case-insensitive, one optional trailing dot) with the port still required to match. Comparison is normalized-string equality only — never resolved, never learned from requests; unlisted names, wildcards and non-ASCII stay 403. A hostname only changes how the URL is written, never the authentication: password interfaces still require password/pairing, and sessions minted under a password never cross into another tier because open interfaces mint no credential at all. Any policy, exception, password or hostname change restarts the listener and revokes all sessions. The master switch needs one explicit versioned consent (revocable, never backed up or imported) before it takes effect; a legacy enabled switch stays closed until that consent is newly given.

Remembered device pairing is explicit opt-in (Configuration → password dialog, default off): off issues a browser-session cookie; on issues `HttpOnly; SameSite=Strict; Max-Age=43200` (12h) plus a `dsha_pair` pairing cookie (`Max-Age=7776000`, 90 days) that survives dsh restarts by minting fresh session cookies without a new password prompt. Each device gets its own random secret of which only a salted SHA-256 hash is persisted (never the secret), verified in constant time, expiring in 90 days, capped at 16 devices, never backed up, revoked wholesale by password change or opt-out, and never reused from the backend token. Upstream BrowserAuth is per-generation and loopback-only, so it is unsuitable as a LAN persistent credential and the proxy mechanism is kept.

This is an HTTP proxy without TLS termination. Its use must match the network's trust boundary: trusted networks only, preferably over a reliable encrypted tunnel (e.g. a Tailscale/WireGuard VPN — the proxy's CGNAT/Tailscale address support exists for exactly this: the tunnel provides encryption and identity while the proxy adds application-layer authentication). Never expose it directly. Both HTTP and WebSocket pass authentication and current-generation checks. Only a verified 101 WebSocket handshake can open a bidirectional tunnel. Zero-length bodies, chunks/trailers, redirects, and long streams require their own framing; connection closure is not a universal boundary. Connection registration, short requests, long streams, and reverse pumps have separate limits; stopping closes this run's sockets. LAN Web access does not expose this installation's current Android capability bridge port.

The F11 changes retain unknown backend port `0` as not ready, without a hidden 3080 fallback. New authentication for a different actual port in the same generation replaces the old proxy target. A business 401/403 affects that request without automatically destroying the whole BrowserAuth session. Interface/address changes retire old connections while retaining the current token and listener; a fast network replacement with the same interface/address may be unobservable. See [LAN](lan.md) for operation, address candidates, and the limits of host verification.

When strict recovery adopts the same active Web process, F12 reuses that recovery's verified cookie after the second kernel identity check and adoption. Publication again binds the current generation, exact URL, and actual port, without another exchange or the ordinary new-start `afterAuthenticated`. Disabling LAN starts no listener, and a bind failure does not revoke successful local adoption. See [strict LAN recovery](lan.md).

Maintenance code: [LanProxyService.java](../../app/src/main/java/com/deepseekharness/app/LanProxyService.java), [LanAuth.java](../../app/src/main/java/com/deepseekharness/app/LanAuth.java), and [HttpProtocol.java](../../app/src/main/java/com/deepseekharness/app/util/HttpProtocol.java).

## Old-origin data and Web generations

A browser origin includes scheme, host, and port. A changed port may leave drafts in the old origin without deleting backend conversations or attachments. Configuration's “Recover drafts from an old port” first requires current DSH readiness, then selects a locally recorded old port and browser engine.

Recovery closes the existing preview and waits for its resources to release, avoiding concurrent page/recovery writes. An occupied old port is not taken over: source drafts and candidates remain. Only supported, validated draft/image records are recovered; this is not an arbitrary localStorage transfer. Conflicting destination content is retained. Publication uses an allowed blank destination and verifies readback. Cookies, authentication tokens, and another page's image leases are excluded; the source is not deleted.

See [BrowserOriginRestore.java](../../app/src/main/java/com/deepseekharness/app/ui/BrowserOriginRestore.java) and [browser-origin-state.js](../../app/src/main/assets/app-integration/browser-origin-state.js). A later process may reuse the same port: generation and page identity still require separate validation. WebView and Gecko storage cannot be substituted merely because their port matches.

## Troubleshooting order

1. Read Main's current launch stage, actual port, and error; do not use an old bookmarked authentication URL.
2. While waiting for authentication, inspect this run's output before calling the wait a port conflict.
3. If fixed 3080 is occupied, close the occupant and retry; this build never switches ports or ends other processes automatically. If a manual port is occupied, check whether a fallback succeeded; the preference remains saved.
4. If local Web works but LAN fails, inspect its switch, password/remember option, local-network permission, actual per-address bind, and current URL; a `127.0.0.1:3080` Host on a LAN socket is 403 by design.
5. For ADB failure, use current wireless-debugging pairing/connection information instead of changing the Web port.
6. For missing drafts, distinguish backend data from old-origin data and use explicit recovery.
7. For lookup failures, read [DNS configuration](dns-configuration.md); changing a port does not repair external DNS.

## Maintenance and regression map

Port selection changes require configuration migration, actual authentication, LAN capture, and backup projection checks. Cover a busy fixed 3080 (visible failure), an unavailable remembered port, manual conflicts, reserved ports, and forged startup lines. Fixed-3080 work additionally needs same-number multi-address coexistence, no silent fallback, no occupant kill, Host-spoof 403s, and no credential forwarding to unknown backends. Proxy changes require body framing, WebSocket handshake, old generations, and sockets after stop. Origin recovery changes require conflict retention, preview closure, credential exclusion, and failed readback.

Existing entry points, listed here without rerunning them during translation:

- `WebPortSettingsTest`, `WebPortPolicyTest` (with `chooseFixed`), `DshAuthUrlTest`, `WebOutputSessionTest`.
- `LanAuthBridgeTest`, `LanAuthTest`, `LanTokenStateTest`, `LanPortPolicyTest` (same-number multi-bind), `LanRequestOriginTest` (3080 spoof), `LanCookieHeaderTest`, `HttpProtocolTest`, `SocketDispatchTest`.
- `tools/test-lan-settings-host.mjs`.
- `tools/test-browser-origin-restore.mjs`, `tools/test-browser-origin-server.py`, and `tools/fixtures/browser-origin/BrowserOriginRestoreServerTest.java`.

Test classes live in their corresponding packages below `app/src/test/java/com/deepseekharness/app/`. See also `tools/test-build190-command-environment.py` for launch environment and shell inheritance. Software tests do not replace actual release-APK port, LAN-permission, or device-network verification.
