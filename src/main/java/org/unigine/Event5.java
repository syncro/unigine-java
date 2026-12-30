package org.unigine;

import org.unigine.ffi.EventArg;
import java.lang.foreign.MemorySegment;

/** An engine event with 5 argument(s). */
public final class Event5<A, B, C, D, E> extends EventBase {
    Event5(MemorySegment event, Object owner, EventArg... args) { super(event, owner, args); }

    public EventConnection connect(Listener5<? super A, ? super B, ? super C, ? super D, ? super E> listener) { return add(listener); }
}
