package org.unigine;

import org.unigine.ffi.EventArg;
import java.lang.foreign.MemorySegment;

/** An engine event with 4 argument(s). */
public final class Event4<A, B, C, D> extends EventBase {
    Event4(MemorySegment event, Object owner, EventArg... args) { super(event, owner, args); }

    public EventConnection connect(Listener4<? super A, ? super B, ? super C, ? super D> listener) { return add(listener); }
}
