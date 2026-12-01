# Local `:libadb` Override (from `MuntashirAkon/libadb-android` v3.1.1)

- **Upstream source:** `com.github.MuntashirAkon:libadb-android:3.1.1` (commit `c849886ebc6d48e7b46d967e78a6bb65c90c3b74`)
- **Licensing:** Dual-licensed under `GPL-3.0-or-later OR Apache-2.0` (with `BSD-3-Clause` for Cameron Gutman's original `AdbConnection`, `AdbProtocol`, and `AdbStream` files). Original `COPYING`, `LICENSES/`, and SPDX headers are preserved unmodified.
- **Why vendored locally:** `app/build.gradle.kts` previously depended on the upstream `3.1.1` AAR, which has confirmed defects on Android 11–16 Wireless Debugging (issue #34, PR #35).

## Applied Patches

1. **`AdbStream.java` (based on upstream PR #35 + synchronization hardening):**
   - Added `mClosedByPeer` and `mOpenAcknowledged`.
   - Synchronized `notifyClose(boolean)` on `mReadQueue` so `mPendingClose` / `mIsClosed` transitions cannot race with `read()`.
   - Updated `read()` wait condition to `!mIsClosed && !mPendingClose` so readers do not deadlock when `CLSE` arrives while data is still queued.
   - Treated peer-initiated `CLSE` (`mClosedByPeer`) as normal EOF (`-1`) after draining both `mReadBuffer` and `mReadQueue`, while preserving `IOException("Stream closed.")` for local closes / connection teardown.
   - Resizes `mReadBuffer` if an incoming packet exceeds initial buffer capacity and skips zero-length payloads safely.

2. **`AdbInputStream.java`:**
   - Removed premature `if (mAdbStream.isClosed()) return -1` shortcut that dropped remaining bytes in `mReadBuffer` and masked local close errors.
   - Fixed single-byte `read()` to mask `bytes[0] & 0xFF` so byte `0xFF` is not misinterpreted as EOF (`-1`).

3. **`AdbConnection.java`:**
   - Preserved underlying `IOException` / `ConnectException` / `SocketTimeoutException` instead of wrapping in `new IOException().initCause(th)` with a `null` message (`IOException: unknown error`).
   - Added 10s socket connect timeout via `InetSocketAddress`.
   - Fixed `open()` race where `OKAY`/`CLSE` could arrive before `stream.wait()`, and distinguished open rejection (`!isOpenAcknowledged()`) from fast commands that send `OKAY` + `WRTE` + `CLSE` before `open()` returns.
   - Closed underlying `mSocket` when the connection thread terminates and made `cleanupStreams()` notify streams without writing to a dead socket.
   - Propagated `mConnectionException` and TLS client-certificate rejection (`AdbPairingRequiredException`) cleanly in `waitForConnection()`.

4. **`AbsAdbConnectionManager.java`:**
   - Required `isConnectionEstablished()` in `openStream()` alongside `isConnected()`.
   - Cleaned up stale dead `AdbConnection` instances before reconnecting.

5. **`PairingConnectionCtx.java`:**
   - Added 10s socket connect timeout and null-safe `close()` so connection refusal during pairing does not trigger a secondary `NullPointerException`.
