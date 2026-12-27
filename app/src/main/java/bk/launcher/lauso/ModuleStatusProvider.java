package bk.launcher.lauso;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static bk.launcher.lauso.VerificationContract.EXTRA_ACCEPTED;
import static bk.launcher.lauso.VerificationContract.EXTRA_CONFIG_PROTOCOL;
import static bk.launcher.lauso.VerificationContract.EXTRA_CONFIG_JSON;
import static bk.launcher.lauso.VerificationContract.CONFIG_PROTOCOL;
import static bk.launcher.lauso.VerificationContract.METHOD_BEGIN;
import static bk.launcher.lauso.VerificationContract.METHOD_CONFIRM;
import static bk.launcher.lauso.VerificationContract.uri;

/**
 * Coordinates a short-lived, caller-verified handshake between the management app and Launcher.
 * A historical Hook heartbeat is deliberately insufficient: every app launch needs a new reply.
 */
public final class ModuleStatusProvider extends ContentProvider {
    public static final String AUTHORITY = VerificationContract.AUTHORITY;
    public static final String LAUNCHER_PACKAGE = VerificationContract.LAUNCHER_PACKAGE;
    public static final String ACTION_VERIFY_LAUNCHER =
            VerificationContract.ACTION_VERIFY_LAUNCHER;
    public static final String EXTRA_REQUEST_ID = VerificationContract.EXTRA_REQUEST_ID;
    public static final String PERMISSION_VERIFY_LAUNCHER =
            VerificationContract.PERMISSION_VERIFY_LAUNCHER;

    private static final long REQUEST_TTL_MS = 8_000L;
    private static final Object VERIFICATION_LOCK = new Object();
    private static PendingVerification pendingVerification;
    private static long verificationGeneration;

    private static final class PendingVerification {
        final LauncherVerificationRequest request;
        final CountDownLatch confirmed = new CountDownLatch(1);
        boolean accepted;

        PendingVerification(String requestId, long requestedAt, ModuleConfig expected) {
            this.request = new LauncherVerificationRequest(requestId, requestedAt, REQUEST_TTL_MS, expected);
        }
    }

    /** Starts a new verification round and invalidates every older Launcher response. */
    public static String beginLauncherVerification(Context context) {
        try {
            Bundle result = context.getContentResolver().call(uri(), METHOD_BEGIN, null, null);
            if (result == null || !result.getBoolean(EXTRA_ACCEPTED, false)) return null;
            return result.getString(EXTRA_REQUEST_ID);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Waits for this exact request without polling or persisting transient state. */
    public static boolean awaitLauncherVerification(String requestId, long timeoutMs) {
        if (requestId == null || requestId.isEmpty()) return false;
        PendingVerification pending;
        synchronized (VERIFICATION_LOCK) {
            pending = pendingVerification;
            if (pending == null || !requestId.equals(pending.request.requestId)) return false;
        }
        try {
            pending.confirmed.await(Math.max(0L, timeoutMs), TimeUnit.MILLISECONDS);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return false;
        }
        synchronized (VERIFICATION_LOCK) {
            return pendingVerification == pending
                    && pending.accepted
                    && pending.request.isFresh(SystemClock.elapsedRealtime());
        }
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Context context = getContext();
        if (context == null) return Bundle.EMPTY;
        if (METHOD_BEGIN.equals(method)) {
            return isOwnAppCaller() ? begin(context) : Bundle.EMPTY;
        }
        if (METHOD_CONFIRM.equals(method)) {
            if (!isLauncherCaller()) return Bundle.EMPTY;
            try {
                if (extras == null || extras.keySet().size() != 3
                        || extras.getInt(EXTRA_CONFIG_PROTOCOL, -1) != CONFIG_PROTOCOL) {
                    return verificationResult(false);
                }
                String requestId = extras.getString(EXTRA_REQUEST_ID);
                ModuleConfig consumed = ModuleConfigCodec.decode(extras.getString(EXTRA_CONFIG_JSON));
                ModuleConfig current = ConfigurationRepository.INSTANCE.read(context);
                return confirm(requestId, consumed, current);
            } catch (Exception unavailable) {
                return verificationResult(false);
            }
        }
        if (DebugControlContract.METHOD_CONFIGURE.equals(method)) {
            // Check the Binder UID before invoking any configuration or diagnostic IO.
            if (!DebugControlContract.isControllerUid(Binder.getCallingUid())) return Bundle.EMPTY;
            final Bundle normalized;
            try {
                if (arg == null || extras == null || extras.keySet().size() != 1
                        || !extras.containsKey(DebugControlContract.EXTRA_EXPECTED_REVISION)) {
                    return invalidConfigureArguments();
                }
                @SuppressWarnings("deprecation")
                Object expected = extras.get(DebugControlContract.EXTRA_EXPECTED_REVISION);
                if (!(expected instanceof Long)) return invalidConfigureArguments();
                // content --extra uses colon delimiters; the JSON document travels in --arg.
                normalized = new Bundle();
                normalized.putLong(DebugControlContract.EXTRA_EXPECTED_REVISION, (Long) expected);
                normalized.putString(DebugControlContract.EXTRA_CONFIG_JSON, arg);
            } catch (RuntimeException malformed) {
                return invalidConfigureArguments();
            }
            return DebugRuntime.handleCommand(context, method, normalized);
        }
        if ("debug_status".equals(method) || "debug_capture".equals(method)
                || "debug_stop".equals(method) || "debug_snapshot".equals(method)) {
            int caller = Binder.getCallingUid();
            if (caller != 0 && caller != 2000 && caller != Process.myUid()) return Bundle.EMPTY;
            return DebugRuntime.handleCommand(context, method, extras == null ? Bundle.EMPTY : extras);
        }
        return Bundle.EMPTY;
    }

    private static Bundle invalidConfigureArguments() {
        Bundle rejected = new Bundle();
        rejected.putBoolean(DebugControlContract.EXTRA_ACCEPTED, false);
        rejected.putString(DebugControlContract.EXTRA_REASON, "invalid_arguments");
        return rejected;
    }

    private Bundle begin(Context context) {
        final long generation;
        synchronized (VERIFICATION_LOCK) {
            generation = ++verificationGeneration;
            pendingVerification = null;
        }
        final ModuleConfig expected;
        try {
            expected = ConfigurationRepository.INSTANCE.read(context);
        } catch (Exception unavailable) {
            return verificationResult(false);
        }
        String requestId = UUID.randomUUID().toString();
        PendingVerification next = new PendingVerification(requestId, SystemClock.elapsedRealtime(), expected);
        synchronized (VERIFICATION_LOCK) {
            if (generation != verificationGeneration) return verificationResult(false);
            pendingVerification = next;
        }
        Bundle result = new Bundle();
        result.putBoolean(EXTRA_ACCEPTED, true);
        result.putString(EXTRA_REQUEST_ID, requestId);
        return result;
    }

    private Bundle confirm(String requestId, ModuleConfig consumed, ModuleConfig current) {
        boolean accepted = false;
        synchronized (VERIFICATION_LOCK) {
            PendingVerification pending = pendingVerification;
            if (pending != null
                    && pending.request.matches(requestId, CONFIG_PROTOCOL, consumed, current,
                            SystemClock.elapsedRealtime())) {
                pending.accepted = true;
                pending.confirmed.countDown();
                accepted = true;
            }
        }
        return verificationResult(accepted);
    }

    private static Bundle verificationResult(boolean accepted) {
        Bundle result = new Bundle();
        result.putBoolean(EXTRA_ACCEPTED, accepted);
        return result;
    }

    private boolean isOwnAppCaller() {
        return Binder.getCallingUid() == Process.myUid();
    }

    private boolean isLauncherCaller() {
        Context context = getContext();
        if (context == null) return false;
        String[] packages = context.getPackageManager().getPackagesForUid(Binder.getCallingUid());
        if (packages == null) return false;
        for (String packageName : packages) {
            if (LAUNCHER_PACKAGE.equals(packageName)) return true;
        }
        return false;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                   String[] selectionArgs, String sortOrder) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection,
                                String[] selectionArgs) { return 0; }
}
