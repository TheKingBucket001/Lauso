package bk.launcher.lauso;

/** Immutable verification target; an old cache or a same-revision different document cannot pass. */
final class LauncherVerificationRequest {
    final String requestId;
    final long requestedAt;
    final ModuleConfig expected;
    private final long lifetimeMs;

    LauncherVerificationRequest(String requestId, long requestedAt, long lifetimeMs, ModuleConfig expected) {
        if (requestId == null || requestId.isEmpty() || requestedAt < 0L
                || lifetimeMs <= 0L || expected == null) {
            throw new IllegalArgumentException("Invalid verification target");
        }
        this.requestId = requestId;
        this.requestedAt = requestedAt;
        this.lifetimeMs = lifetimeMs;
        this.expected = expected;
    }

    boolean isFresh(long now) {
        return now >= requestedAt && now - requestedAt <= lifetimeMs;
    }

    boolean matches(String id, int protocol, ModuleConfig consumed, ModuleConfig current, long now) {
        return requestId.equals(id) && protocol == VerificationContract.CONFIG_PROTOCOL
                && isFresh(now) && expected.equals(consumed) && expected.equals(current);
    }
}
