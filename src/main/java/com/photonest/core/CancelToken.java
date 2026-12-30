package com.photonest.core;

import java.util.concurrent.CancellationException;

/**
 * Thread-safe cooperative cancellation token checked by background algorithms.
 */
public final class CancelToken {

    private static final CancelToken NONE = new CancelToken(false);

    private final boolean cancellable;
    private volatile boolean cancelled;

    public CancelToken() {
        this(true);
    }

    private CancelToken(boolean cancellable) {
        this.cancellable = cancellable;
    }

    /** Returns an un-cancellable token for callers that do not cancel work. */
    public static CancelToken none() {
        return NONE;
    }

    public void cancel() {
        if (cancellable) {
            cancelled = true;
        }
    }

    public boolean isCancelled() {
        return cancelled;
    }

    public void throwIfCancelled() {
        if (cancelled) {
            throw new CancellationException("Operation cancelled");
        }
    }
}
