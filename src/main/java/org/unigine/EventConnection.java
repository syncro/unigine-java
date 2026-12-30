package org.unigine;

import org.unigine.ffi.NativeCallback;

import java.lang.foreign.MemorySegment;

/** A connected listener. It stays connected until {@link #disconnect()} or until the event's owner is destroyed. */
public final class EventConnection implements AutoCloseable {
    private final EventBase event;
    private final MemorySegment callback;
    private final long id;

    EventConnection(EventBase event, MemorySegment callback) {
        this.event = event;
        this.callback = callback;
        this.id = NativeCallback.id(callback);
    }

    public boolean isConnected() { return !NativeObject.engineGone() && NativeCallback.isLive(id); }

    /** Does nothing when already disconnected. */
    public synchronized void disconnect() { if (isConnected()) event.remove(callback); }

    @Override public void close() { disconnect(); }
}
