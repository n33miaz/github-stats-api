package com.n33miaz.stats.limit;

/** The requester is over its per-minute limit of responses that need an upstream call. */
public class UsageLimitExceededException extends RuntimeException {

    private final long retryAfterSeconds;

    public UsageLimitExceededException(long retryAfterSeconds) {
        super("Too many uncached requests; retry after " + retryAfterSeconds + " s");
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
