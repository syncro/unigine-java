package org.unigine;

import org.unigine.ffi.EventArg;
import java.lang.foreign.MemorySegment;

/** An engine event with 3 argument(s). */
public final class Event3<A, B, C> extends EventBase {
    Event3(MemorySegment event, Object owner, EventArg... args) { super(event, owner, args); }

    public EventConnection connect(Listener3<? super A, ? super B, ? super C> listener) { return add(listener); }
}
