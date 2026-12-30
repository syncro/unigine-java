package org.unigine;

import org.unigine.ffi.EventArg;
import java.lang.foreign.MemorySegment;

/** An engine event with 2 argument(s). */
public final class Event2<A, B> extends EventBase {
    Event2(MemorySegment event, Object owner, EventArg... args) { super(event, owner, args); }

    public EventConnection connect(Listener2<? super A, ? super B> listener) { return add(listener); }
}
